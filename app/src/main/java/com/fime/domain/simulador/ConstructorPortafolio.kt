package com.fime.domain.simulador

import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.AmortizationEngine
import com.fime.domain.CalculadoraSaldo
import kotlin.math.ceil

/**
 * Todo lo que se debe, listo para proyectar.
 *
 * Los dos escenarios salen del **mismo** motor, así que no pueden discrepar:
 * [base] es pagar lo que el banco vaya exigiendo (una cifra que baja sola cuando
 * las compras se acaban) y [sosteniendo] es comprometerse a girar siempre lo del
 * primer mes.
 */
data class Portafolio(
    val snapshot: Snapshot,
    val desglose: DesglosePago,
    /** Deuda viva de todos los productos, derivada del extracto más lo posterior. */
    val deudaTotal: Double,
    /** Lo que aún falta por pagar del corte vigente, ya descontados los abonos. */
    val faltaDeEsteCorte: Double,
    /** Intereses que ya se pagaron según los extractos importados. */
    val interesesPagados: Double = 0.0,
    /** Productos cuyo saldo no se pudo repartir en cuotas creíbles. */
    val avisos: List<String> = emptyList(),
) {
    val hayDeudas: Boolean
        get() = snapshot.obligaciones.isNotEmpty() || snapshot.creditos.isNotEmpty()

    /** Pagando cada mes lo que exijan, que es cada vez menos. */
    val base: Proyeccion by lazy { MotorProyeccion.proyectar(snapshot) }

    /** Lo que el banco cobra en el próximo corte. Es el monto que se sostiene. */
    val pagoDelProximoMes: Double get() = base.pagoDelPrimerMes

    /** Sosteniendo esa misma cifra todos los meses, sin dejarla bajar. */
    val sosteniendo: Proyeccion by lazy {
        MotorProyeccion.proyectar(snapshot, presupuestoMensual = pagoDelProximoMes)
    }

    val mesesPagandoLoExigido: Int get() = base.mesesLibreDeDeuda
    val mesesSosteniendo: Int get() = sosteniendo.mesesLibreDeDeuda

    val mesesGanados: Int
        get() = (mesesPagandoLoExigido - mesesSosteniendo).coerceAtLeast(0)

    val interesAhorrado: Double
        get() = (base.interesTotalRemanente - sosteniendo.interesTotalRemanente)
            .coerceAtLeast(0.0)

    val totalPagandoLoExigido: Double get() = base.totalAPagar
    val totalSosteniendo: Double get() = sosteniendo.totalAPagar

    companion object {
        val VACIO = Portafolio(Snapshot(), DesglosePago.VACIO, 0.0, 0.0)
    }
}

/**
 * Arma el portafolio a partir de los productos, sus movimientos y sus extractos.
 *
 * **La unidad de deuda es la compra, no la tarjeta.** Una tarjeta es un
 * contenedor de N obligaciones, cada una con su plazo y su tasa pactada; las de
 * una sola cuota van al 0 %. Modelarla como una deuda única con tasa promedio
 * daba un interés 52 % más alto que el que cobra el banco y un plazo que no
 * respetaba el calendario de ninguna compra.
 *
 * Vive en el dominio porque lo usan el panel principal y el simulador, y las dos
 * pantallas tienen que dar el mismo número.
 */
object ConstructorPortafolio {

    /** Tope al reconstruir un plan desde el mínimo: 30 años. */
    private const val MAX_CUOTAS_INFERIDAS = 360

    fun construir(
        productos: List<Instrumento>,
        movimientos: List<Movimiento>,
        extractos: List<Statement>,
        interesesPagados: Map<Long, Double> = emptyMap(),
        ingreso: Double? = null,
        hoy: Long = System.currentTimeMillis(),
    ): Portafolio {
        val porInstrumento = movimientos.groupBy { it.instrumentoId }
        val extractoDe = extractos.associateBy { it.instrumentoId }

        val tarjetas = productos.filter { it.tipo == TipoInstrumento.TARJETA_CREDITO }
        val obligaciones = mutableListOf<Obligacion>()
        val lineas = mutableListOf<LineaDePago>()
        val avisos = mutableListOf<String>()
        var deudaTotal = 0.0
        var falta = 0.0

        tarjetas.forEach { tarjeta ->
            val movs = porInstrumento[tarjeta.id].orEmpty()
            val extracto = extractoDe[tarjeta.id]
            val tasa = tarjeta.tasaMensual ?: 0.0

            val deuda = saldoVivo(tarjeta, extracto, movs, hoy)
            if (deuda <= 0.005) return@forEach
            deudaTotal += deuda

            val propias = deTarjeta(tarjeta, extracto, movs, tasa, deuda, avisos)
            obligaciones += propias

            val cargos = extracto?.otrosCargos ?: 0.0
            lineas += LineaDePago(
                instrumentoId = tarjeta.id,
                nombre = tarjeta.alias,
                clase = ClaseProducto.TARJETA,
                capital = Obligaciones.capitalDelMes(propias),
                interes = Obligaciones.interesDelMes(propias),
                cargosFijos = cargos,
                saldo = deuda,
                deudasVivas = propias.size,
            )

            falta += pendienteDelCorte(extracto, movs)
        }

        val creditos = productos
            .filter { it.tipo == TipoInstrumento.CREDITO }
            .mapNotNull { producto ->
                val extracto = extractoDe[producto.id] ?: return@mapNotNull null
                val movs = porInstrumento[producto.id].orEmpty()

                val capital = extracto.saldoCapital
                    ?: extracto.saldoTotal
                    ?: return@mapNotNull null
                val tasa = producto.tasaMensual
                    ?: producto.tasaEfectivaAnual
                        ?.let { AmortizationEngine.mensualDesdeEfectivaAnual(it) }
                    ?: return@mapNotNull null

                deudaTotal += capital
                falta += pendienteDelCorte(extracto, movs)

                CreditoFrances(
                    id = producto.id,
                    descripcion = producto.alias,
                    saldoCapital = capital,
                    tasaMensual = tasa,
                    // El mínimo del crédito llega en 0 cuando el corte ya se pagó:
                    // ahí lo exigible sigue siendo la cuota fija.
                    cuotaTotal = extracto.pagoMinimo.takeIf { it > 0.0 } ?: extracto.pagoTotal,
                    // El seguro y otros conceptos no atacan la deuda.
                    seguro = extracto.otrosCargos,
                )
            }

        creditos.forEach { c ->
            if (!c.esFactible) {
                avisos += "La cuota de ${c.descripcion} no cubre ni sus intereses: " +
                    "así la deuda nunca baja"
            }
            lineas += LineaDePago(
                instrumentoId = c.id,
                nombre = c.descripcion,
                clase = ClaseProducto.CREDITO,
                capital = minOf(
                    (c.disponible - c.interesDelMes).coerceAtLeast(0.0),
                    c.saldoCapital,
                ),
                interes = c.interesDelMes,
                cargosFijos = c.seguro + c.otrosConceptos,
                saldo = c.saldoCapital,
                deudasVivas = 1,
            )
        }

        return Portafolio(
            snapshot = Snapshot(
                obligaciones = obligaciones,
                creditos = creditos,
                cuotaManejo = tarjetas.mapNotNull { extractoDe[it.id]?.otrosCargos }.sum(),
                cupoTotal = tarjetas.mapNotNull { it.cupoTotal }.sum().takeIf { it > 0 },
                ingresoBase = ingreso,
            ),
            desglose = DesglosePago(lineas),
            deudaTotal = deudaTotal,
            faltaDeEsteCorte = falta,
            interesesPagados = interesesPagados.values.sum(),
            avisos = avisos,
        )
    }

    /**
     * Las obligaciones de una tarjeta.
     *
     * Con el detalle de cuotas ("5/36") cada compra es una deuda propia. Sin él
     * hay que reconstruir el plan desde el pago mínimo, que es lo único que el
     * extracto garantiza.
     */
    private fun deTarjeta(
        tarjeta: Instrumento,
        extracto: Statement?,
        movs: List<Movimiento>,
        tasa: Double,
        deuda: Double,
        avisos: MutableList<String>,
    ): List<Obligacion> {
        val diferidas = Obligaciones.activas(movs, tasa)
        val cubierto = diferidas.sumOf { it.saldoPendiente }
        val sinDiferir = (deuda - cubierto).coerceAtLeast(0.0)

        if (diferidas.isNotEmpty()) {
            // Lo que no está diferido son compras a una cuota y cargos ya
            // causados: el banco los cobra completos en el próximo corte, al 0 %.
            // Nada del saldo se pierde: lo que las compras conocidas no explican
            // se cobra al próximo corte. Así, si faltan movimientos por importar,
            // el plan sale *más* exigente y nunca más corto de lo real, que es el
            // error peligroso.
            return if (sinDiferir > 0.005) {
                diferidas + sinDiferirComoObligacion(tarjeta, sinDiferir)
            } else {
                diferidas
            }
        }

        return listOf(inferidaDelMinimo(tarjeta, extracto, deuda, tasa, avisos))
    }

    private fun sinDiferirComoObligacion(tarjeta: Instrumento, monto: Double) = Obligacion(
        // Negativo para no chocar con los ids de movimiento, que son positivos.
        id = -tarjeta.id - 1,
        descripcion = "Compras a una cuota",
        valorOriginal = monto,
        instrumentoId = tarjeta.id,
        cuotaCapital = monto,
        cuotasRestantes = 1,
        tasaMensual = 0.0,
    )

    /**
     * Reconstruye el plan de una tarjeta sin detalle de compras.
     *
     * Se parte del pago mínimo: si el banco pide menos que el saldo, está
     * financiando el resto, y el capital que exige es
     * `mínimo − intereses − cuota de manejo`. Suponer que todo se cobra en el
     * próximo corte diría "quedas libre en 1 mes", que es falso.
     *
     * La tasa se calibra contra el interés que el extracto **ya cobró**, no
     * contra la nominal del producto: en la tarjeta solo la parte diferida causa
     * intereses, y aplicar la tasa al saldo completo lo sobreestima un 52 %.
     */
    private fun inferidaDelMinimo(
        tarjeta: Instrumento,
        extracto: Statement?,
        deuda: Double,
        tasaNominal: Double,
        avisos: MutableList<String>,
    ): Obligacion {
        val tasaEfectiva = extracto
            ?.takeIf { it.interesesCorrientes > 0 && deuda > 0 }
            ?.let { (it.interesesCorrientes / deuda).coerceAtMost(tasaNominal) }
            ?: tasaNominal

        val minimo = extracto?.pagoMinimo ?: 0.0
        val capitalExigido = minimo - deuda * tasaEfectiva - (extracto?.otrosCargos ?: 0.0)

        // Sin mínimo creíble no se puede inferir un plan: se asume exigible ya,
        // que es lo conservador, y se avisa en vez de inventar un plazo.
        if (minimo <= 0.0 || capitalExigido <= 0.0) {
            if (minimo > 0.0) {
                avisos += "El mínimo de ${tarjeta.alias} no alcanza a bajar el capital"
            } else {
                avisos += "Falta el detalle de cuotas de ${tarjeta.alias}: " +
                    "su saldo se cuenta como exigible en el próximo corte"
            }
            return Obligacion(
                id = -tarjeta.id - 1,
                descripcion = tarjeta.alias,
                valorOriginal = deuda,
                instrumentoId = tarjeta.id,
                cuotaCapital = deuda,
                cuotasRestantes = 1,
                tasaMensual = tasaEfectiva,
            )
        }

        val cuotas = ceil(deuda / capitalExigido).toInt().coerceIn(1, MAX_CUOTAS_INFERIDAS)
        return Obligacion(
            id = -tarjeta.id - 1,
            descripcion = tarjeta.alias,
            valorOriginal = deuda,
            instrumentoId = tarjeta.id,
            // Se reparte la deuda entre las cuotas, no al revés: el modelo deriva
            // el saldo como `cuota × cuotas`, así que dejar el capital exigido tal
            // cual haría que el redondeo hacia arriba inventara deuda —y con ella
            // intereses— que el extracto no reporta.
            cuotaCapital = deuda / cuotas,
            cuotasRestantes = cuotas,
            tasaMensual = tasaEfectiva,
        )
    }

    /** El saldo vivo del producto, con la misma derivación que el panel principal. */
    private fun saldoVivo(
        producto: Instrumento,
        extracto: Statement?,
        movs: List<Movimiento>,
        hoy: Long,
    ): Double {
        val derivado = CalculadoraSaldo.calcular(producto.tipo, extracto, movs, hoy)
        if (derivado.hayAncla) return derivado.valor
        return movs.sumOf { it.tipo.signo * it.valor }.coerceAtLeast(0.0)
    }

    /**
     * Lo que falta por pagar del corte vigente.
     *
     * El saldo ya descuenta los abonos posteriores al corte, así que la cuota
     * tenía que hacerlo también: mostrar el mínimo íntegro en una tarjeta que ya
     * se pagó decía que se debía dinero que no se debe.
     */
    private fun pendienteDelCorte(extracto: Statement?, movs: List<Movimiento>): Double {
        val corte = extracto ?: return 0.0
        val abonado = movs
            .filter { it.tipo == TipoMovimiento.ABONO && it.fechaHora > corte.periodoFin }
            .sumOf { it.valor }

        val exigido = corte.pagoMinimo.takeIf { it > 0.0 } ?: corte.pagoTotal
        return (exigido - abonado).coerceAtLeast(0.0)
    }
}
