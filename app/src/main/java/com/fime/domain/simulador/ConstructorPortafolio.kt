package com.fime.domain.simulador

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.AmortizationEngine
import com.fime.domain.CalculadoraSaldo
import com.fime.domain.categorias.Categorizador
import java.time.Instant
import java.time.ZoneId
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
    /**
     * Los productos que participan del plan, con sus cargos fijos y su
     * categoría. Hace falta para poder abrir cualquier mes por producto, no solo
     * el próximo: [desglose] describe el mes 1 y nada más.
     */
    val productos: List<ProductoEnPlan> = emptyList(),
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

    /**
     * Lo que se debe en una sola clase de producto: cuánto va en tarjetas y
     * cuánto en créditos. El total mezclado no deja ver lo de las tarjetas, que
     * son unos pocos millones al lado de un crédito de veinte.
     */
    fun deudaEn(clase: ClaseProducto): Double =
        desglose.lineas.filter { it.clase == clase }.sumOf { it.saldo }

    /**
     * El mismo portafolio, contando solo los productos de [ids].
     *
     * Sirve para preguntar "¿en cuánto salgo de las tarjetas?" sin que el plazo
     * del crédito —diez años— tape todo lo demás. Se filtra la foto y se vuelve
     * a proyectar con el mismo motor, así que cada producto aporta exactamente lo
     * mismo que en el total.
     *
     * Con todos elegidos devuelve el mismo objeto: la cuota de manejo de una
     * tarjeta sin deuda sigue cobrándose y solo el total la conoce.
     */
    fun soloDe(ids: Set<Long>): Portafolio {
        if (productos.all { it.instrumentoId in ids }) return this

        val elegidos = productos.filter { it.instrumentoId in ids }
        return copy(
            snapshot = snapshot.copy(
                obligaciones = snapshot.obligaciones.filter { it.instrumentoId in ids },
                creditos = snapshot.creditos.filter { it.id in ids },
                cuotaManejo = elegidos
                    .filter { it.clase == ClaseProducto.TARJETA }
                    .sumOf { it.cargosFijos },
            ),
            desglose = DesglosePago(desglose.lineas.filter { it.instrumentoId in ids }),
            deudaTotal = desglose.lineas.filter { it.instrumentoId in ids }.sumOf { it.saldo },
            faltaDeEsteCorte = elegidos.sumOf { it.faltaDelCorte },
            // Los avisos nombran el producto: solo quedan los de los elegidos.
            avisos = avisos.filter { aviso -> elegidos.any { aviso.contains(it.nombre) } },
            productos = elegidos,
        )
    }

    companion object {
        val VACIO = Portafolio(Snapshot(), DesglosePago.VACIO, 0.0, 0.0)
    }
}

/**
 * Un producto tal como participa del plan de pagos.
 *
 * Es lo estable del producto a lo largo de todos los meses —su nombre, sus
 * cargos fijos, su categoría—, separado de lo que cambia mes a mes, que son las
 * cuotas. Así el calendario puede componer cualquier mes sin volver a mirar la
 * base de datos.
 */
data class ProductoEnPlan(
    val instrumentoId: Long,
    val nombre: String,
    val clase: ClaseProducto,
    /** Cuota de manejo en la tarjeta, seguro y otros conceptos en el crédito. */
    val cargosFijos: Double,
    /**
     * Dónde cae la deuda del producto cuando no hay comercio del que deducirla:
     * la cuota de un crédito y los cargos fijos de cualquiera. En la tarjeta,
     * cada compra lleva la suya y esta solo cubre los cargos.
     */
    val categoriaId: Long = Categoria.VARIOS,
    /**
     * Fecha de **corte** del último extracto importado. Null sin extracto.
     *
     * Con [cortePagado] fija a qué mes corresponde la primera cuota del modelo.
     *
     * Se ancla al corte y no a la fecha límite del banco a propósito: el ciclo
     * que vive el usuario es "cierra el 15, pago el 30 del mismo mes", mientras
     * que el banco fecha el vencimiento el 3 del mes siguiente. Anclando por el
     * vencimiento, el corte del 15 de julio —que se pagó el 31 de julio— caía en
     * agosto, y agosto dejaba de responder la pregunta que se le hace: cuánto
     * hay que pagar a fin de este mes.
     */
    val ultimoCorte: Long? = null,
    val cortePagado: Boolean = false,
    /** Lo que falta por pagar del corte vigente de este producto. */
    val faltaDelCorte: Double = 0.0,
)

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
        categorizador: Categorizador = Categorizador(),
    ): Portafolio {
        val porInstrumento = movimientos.groupBy { it.instrumentoId }
        val extractoDe = extractos.associateBy { it.instrumentoId }

        val tarjetas = productos.filter { it.tipo == TipoInstrumento.TARJETA_CREDITO }
        val obligaciones = mutableListOf<Obligacion>()
        val lineas = mutableListOf<LineaDePago>()
        val enPlan = mutableListOf<ProductoEnPlan>()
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

            // El corte saldado ya no se debe, aunque el extracto siga
            // mostrándolo pendiente: su cuota está pagada y el plan arranca en
            // la siguiente.
            val cortePagado = extracto != null && yaSePagoElCorte(extracto, movs)

            val propias = deTarjeta(
                tarjeta = tarjeta,
                extracto = extracto,
                movs = movs,
                tasa = tasa,
                deuda = deuda,
                avisos = avisos,
                categorizador = categorizador,
                cuotasYaPagadas = if (cortePagado) 1 else 0,
            )
            obligaciones += propias

            val cargos = extracto?.otrosCargos ?: 0.0
            val faltaDelCorte = pendienteDelCorte(extracto, movs)
            enPlan += ProductoEnPlan(
                instrumentoId = tarjeta.id,
                nombre = tarjeta.alias,
                clase = ClaseProducto.TARJETA,
                cargosFijos = cargos,
                ultimoCorte = extracto?.periodoFin,
                cortePagado = cortePagado,
                faltaDelCorte = faltaDelCorte,
            )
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

            falta += faltaDelCorte
        }

        val creditos = productos
            .filter { it.tipo == TipoInstrumento.CREDITO }
            .mapNotNull { producto ->
                val extracto = extractoDe[producto.id] ?: return@mapNotNull null
                val movs = porInstrumento[producto.id].orEmpty()

                // Por la MISMA derivación que el panel principal. Cuando cada
                // uno elegía su campo, el mismo crédito mostraba una deuda en su
                // tarjeta y sumaba otra distinta al total del portafolio.
                if (extracto.saldoCapital == null && extracto.saldoTotal == null) {
                    return@mapNotNull null
                }
                val capital = saldoVivo(producto, extracto, movs, hoy)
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
                    categoriaId = categorizador.de(producto),
                    cuotaActual = extracto.cuotaNumero,
                )
            }

        creditos.forEach { c ->
            if (!c.esFactible) {
                avisos += "La cuota de ${c.descripcion} no cubre ni sus intereses: " +
                    "así la deuda nunca baja"
            }
            val extracto = extractoDe[c.id]
            enPlan += ProductoEnPlan(
                instrumentoId = c.id,
                nombre = c.descripcion,
                clase = ClaseProducto.CREDITO,
                cargosFijos = c.seguro + c.otrosConceptos,
                categoriaId = c.categoriaId,
                ultimoCorte = extracto?.periodoFin,
                cortePagado = extracto != null &&
                    yaSePagoElCorte(extracto, porInstrumento[c.id].orEmpty()),
                faltaDelCorte = pendienteDelCorte(extracto, porInstrumento[c.id].orEmpty()),
            )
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
            productos = enPlan,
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
        categorizador: Categorizador,
        cuotasYaPagadas: Int,
    ): List<Obligacion> {
        val sinTopar = Obligaciones.activas(
            movs.filter { sigueListadaEnElExtracto(it, extracto) },
            tasa,
            categorizador,
            cuotasYaPagadas,
        )

        // Las cuotas no pueden sumar más capital que la deuda del producto. Si
        // pasa, el detalle está desfasado respecto del saldo —un extracto nuevo
        // sin importar, o compras ya terminadas— y cobrar ese exceso mandaría al
        // plan una cuota por una deuda que no existe. Se recorta a prorrata y se
        // avisa, en vez de dejar que el plan pida más de lo que se debe.
        val cubiertoSinTopar = sinTopar.sumOf { it.saldoPendiente }
        val diferidas = if (cubiertoSinTopar > deuda + 0.5) {
            // Un desfase de centavos o de un saldo a favor aplicado no merece aviso.
            if (cubiertoSinTopar - deuda > maxOf(5_000.0, deuda * 0.02)) {
                avisos += "El detalle de cuotas de ${tarjeta.alias} suma " +
                    "${"%,.0f".format(cubiertoSinTopar)} y su deuda es ${"%,.0f".format(deuda)}: " +
                    "importa su último extracto para ajustarlo"
            }
            val factor = deuda / cubiertoSinTopar
            sinTopar.map { it.copy(cuotaCapital = it.cuotaCapital * factor) }
        } else {
            sinTopar
        }
        val cubierto = diferidas.sumOf { it.saldoPendiente }
        val sinDiferir = (deuda - cubierto).coerceAtLeast(0.0)

        // Lo comprado DESPUÉS del próximo corte no cabe en ese corte: el banco lo
        // factura en el siguiente. Se aparta con un mes de gracia en vez de
        // cobrarse ya, que era lo que metía una compra del 17 de agosto dentro
        // del mínimo del corte del 15, cerrado dos días antes.
        val posteriores = comprasPosterioresAlCorte(extracto, movs)
        val montoPosterior = posteriores.sumOf { it.valor }.coerceAtMost(sinDiferir)
        val delCorte = sinDiferir - montoPosterior

        avisarDeLoCapturadoPorSms(tarjeta, movs, avisos)

        if (diferidas.isNotEmpty()) {
            // Lo que no está diferido son compras a una cuota y cargos ya
            // causados: el banco los cobra completos en el próximo corte, al 0 %.
            // Nada del saldo se pierde: lo que las compras conocidas no explican
            // se cobra al próximo corte. Así, si faltan movimientos por importar,
            // el plan sale *más* exigente y nunca más corto de lo real, que es el
            // error peligroso.
            return diferidas +
                (
                    if (delCorte > 0.005) {
                        sinDiferirPorCategoria(tarjeta, extracto, movs, delCorte, categorizador)
                    } else {
                        emptyList()
                    }
                    ) +
                aunNoFacturadas(tarjeta, posteriores, montoPosterior, categorizador)
        }

        return listOf(inferidaDelMinimo(tarjeta, extracto, deuda, tasa, avisos))
    }

    /**
     * ¿El último extracto todavía lista esta compra?
     *
     * El banco imprime en cada corte **todas** las compras diferidas vivas
     * ("movimientos antes del periodo"), así que una que quedó atada a un
     * extracto anterior y no fue refrescada por el último ya terminó de pagarse.
     * Sin este filtro, tres compras de MercadoPago de la Blue —cuyas terceras
     * cuotas el corte de septiembre ya cobró— seguían proyectando $284.287 de
     * capital contra una deuda real de $186.666.
     *
     * Las compras sin extracto (SMS, export) no se pueden juzgar así y se conservan.
     */
    private fun sigueListadaEnElExtracto(m: Movimiento, extracto: Statement?): Boolean {
        val ultimo = extracto?.id?.takeIf { it != 0L } ?: return true
        val suyo = m.statementId ?: return true
        return suyo == ultimo
    }

    /**
     * Reparte lo no diferido entre las categorías de las compras a una cuota.
     *
     * Un solo bloque "compras a una cuota" en `Varios` respondería mal la
     * pregunta que hace la pantalla de reparto: si el mercado del mes entró sin
     * diferir, Alimentación tiene que verlo. Se reparte **en proporción a las
     * compras a una cuota conocidas**, y lo que ninguna explica —cargos,
     * intereses ya causados, compras que no se importaron— queda en `Varios`,
     * que es exactamente lo que no se sabe de dónde viene.
     */
    private fun sinDiferirPorCategoria(
        tarjeta: Instrumento,
        extracto: Statement?,
        movs: List<Movimiento>,
        monto: Double,
        categorizador: Categorizador,
    ): List<Obligacion> {
        // Solo las del ciclo que se está cobrando. Repartir el residuo de este
        // corte usando compras de hace seis meses mandaba plata a categorías que
        // este mes no compraron nada, y llenaba el listado de compras viejas que
        // el usuario ya no reconoce.
        val delCiclo = movs.filter { m ->
            m.tipo.signo > 0 &&
                (m.cuotaTotal ?: 1) <= 1 &&
                (extracto == null || m.fechaHora > extracto.periodoInicio)
        }

        val aUnaCuota = delCiclo
            .groupBy { categorizador.de(it) }
            .filterValues { compras -> compras.sumOf { it.valor } > 0.005 }

        val explicado = delCiclo.sumOf { it.valor }
        // No se estira lo conocido para cubrir el hueco: si las compras suman
        // menos que el saldo, la diferencia es justamente lo que no se sabe.
        val factor = if (explicado > monto) monto / explicado else 1.0

        val porCategoria = aUnaCuota.map { (categoriaId, compras) ->
            obligacionSinDiferir(
                tarjeta = tarjeta,
                categoriaId = categoriaId,
                monto = compras.sumOf { it.valor } * factor,
                componentes = compras.map { it.id },
            )
        }

        val resto = monto - porCategoria.sumOf { it.valorOriginal }
        return if (resto > 0.005) {
            porCategoria + obligacionSinDiferir(tarjeta, Categoria.VARIOS, resto)
        } else {
            porCategoria
        }
    }

    /**
     * Las compras a una cuota que el próximo corte todavía no puede facturar.
     *
     * El corte del 15 de agosto cobra lo comprado hasta el 15 de agosto; lo del
     * 16 en adelante va al corte de septiembre. Se compara contra el corte
     * siguiente al del extracto, que es el primero que el modelo proyecta.
     */
    private fun comprasPosterioresAlCorte(
        extracto: Statement?,
        movs: List<Movimiento>,
    ): List<Movimiento> {
        val proximoCorte = extracto?.periodoFin?.let { unMesDespues(it) } ?: return emptyList()

        return movs.filter {
            !it.conciliado &&
                it.tipo.signo > 0 &&
                (it.cuotaTotal ?: 1) <= 1 &&
                it.fechaHora > proximoCorte
        }
    }

    /** El mismo día del mes siguiente, respetando meses cortos. */
    private fun unMesDespues(epochMillis: Long): Long =
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .plusMonths(1)
            .toInstant()
            .toEpochMilli()

    /**
     * Lo comprado después del corte, apartado para el corte siguiente.
     *
     * Se debe desde ya —cuenta en el saldo— pero no se cobra en este mínimo, y
     * eso es justo lo que expresa [Obligacion.mesesDeGracia].
     */
    private fun aunNoFacturadas(
        tarjeta: Instrumento,
        compras: List<Movimiento>,
        monto: Double,
        categorizador: Categorizador,
    ): List<Obligacion> {
        if (monto <= 0.005 || compras.isEmpty()) return emptyList()

        // El monto puede venir recortado por el saldo: se reparte a prorrata para
        // no inventar deuda que el extracto no respalda.
        val total = compras.sumOf { it.valor }
        val factor = if (total > 0.005) monto / total else 0.0

        return compras
            .groupBy { categorizador.de(it) }
            .map { (categoriaId, delGrupo) ->
                obligacionSinDiferir(
                    tarjeta = tarjeta,
                    categoriaId = categoriaId,
                    monto = delGrupo.sumOf { it.valor } * factor,
                    componentes = delGrupo.map { it.id },
                    mesesDeGracia = 1,
                )
            }
            .filter { it.valorOriginal > 0.005 }
    }

    /**
     * Avisa de lo que entró por SMS sin plan de cuotas conocido.
     *
     * El mensaje del banco nunca dice a cuántas cuotas se difirió una compra, así
     * que el modelo la trata como de una sola cuota y la cobra completa en el
     * próximo corte. Es el supuesto prudente —nunca acorta el plan— pero puede
     * inflar el mínimo del mes, y el usuario tiene que poder ver por qué.
     */
    private fun avisarDeLoCapturadoPorSms(
        tarjeta: Instrumento,
        movs: List<Movimiento>,
        avisos: MutableList<String>,
    ) {
        val porSms = movs.filter {
            !it.conciliado && it.tipo.signo > 0 && it.fuente == FuenteMovimiento.SMS
        }
        if (porSms.isEmpty()) return

        val monto = porSms.sumOf { it.valor }
        avisos += "De ${tarjeta.alias}, ${"%,.0f".format(monto)} viene de " +
            "${porSms.size} compras capturadas por SMS: el mensaje del banco no dice " +
            "a cuántas cuotas se difirieron, así que se cobran completas en el " +
            "próximo corte. Importa el extracto para repartirlas."
    }

    /**
     * Una compra a una cuota vive un solo corte y no causa intereses.
     *
     * El id es sintético y **negativo** para no chocar con los de movimiento,
     * que son positivos, y lleva dentro la categoría para que dos bloques de la
     * misma tarjeta no compartan clave en la lista de pantalla.
     */
    private fun obligacionSinDiferir(
        tarjeta: Instrumento,
        categoriaId: Long,
        monto: Double,
        componentes: List<Long> = emptyList(),
        mesesDeGracia: Int = 0,
    ) = Obligacion(
        // La gracia entra en el id: si no, el bloque de este corte y el del
        // siguiente compartirían clave cuando caen en la misma categoría.
        id = -(tarjeta.id * 10_000 + categoriaId * 10 + mesesDeGracia) - 1,
        descripcion = if (mesesDeGracia > 0) {
            "Compras del próximo corte"
        } else {
            "Compras a una cuota"
        },
        valorOriginal = monto,
        instrumentoId = tarjeta.id,
        cuotaCapital = monto,
        cuotasRestantes = 1,
        tasaMensual = 0.0,
        cuotasTotales = 1,
        categoriaId = categoriaId,
        componentes = componentes,
        mesesDeGracia = mesesDeGracia,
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
                cuotasTotales = 1,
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
            // El plan se reconstruye a partir de hoy, así que arranca en la
            // cuota 1: hacia atrás no hay nada que numerar, y decir lo contrario
            // inventaría un historial que el extracto no respalda.
            cuotasTotales = cuotas,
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
    /**
     * ¿El corte vigente ya está saldado?
     *
     * Se exige que el corte pidiera algo: un extracto con exigible en 0 no está
     * "pagado", simplemente no pedía nada, y tratarlo como pagado adelantaría
     * una cuota que sí se debe.
     */
    private fun yaSePagoElCorte(extracto: Statement, movs: List<Movimiento>): Boolean {
        val exigido = extracto.pagoMinimo.takeIf { it > 0.0 } ?: extracto.pagoTotal
        return exigido > 0.0 && pendienteDelCorte(extracto, movs) <= 0.005
    }

    private fun pendienteDelCorte(extracto: Statement?, movs: List<Movimiento>): Double {
        val corte = extracto ?: return 0.0
        val abonado = movs
            .filter { it.tipo == TipoMovimiento.ABONO && it.fechaHora > corte.periodoFin }
            .sumOf { it.valor }

        val exigido = corte.pagoMinimo.takeIf { it > 0.0 } ?: corte.pagoTotal
        return (exigido - abonado).coerceAtLeast(0.0)
    }
}
