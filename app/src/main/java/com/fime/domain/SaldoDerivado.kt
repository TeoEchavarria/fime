package com.fime.domain

import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento

/**
 * Un sumando del saldo, con su origen.
 *
 * Existe para que la cifra final sea **auditable**: el usuario tiene que poder
 * contrastarla contra la app del banco línea por línea. Un saldo sin su
 * derivación no se puede verificar.
 */
data class TerminoSaldo(
    val concepto: String,
    val valor: Double,
    /** De dónde salió: nombre del extracto, número de movimientos, etc. */
    val origen: String? = null,
)

/**
 * Qué tan al día está la cifra.
 *
 * - [ALTA]: hay ancla certificada y movimientos que la cubren hasta hoy.
 * - [MEDIA]: hay ancla, pero después no se sabe qué pasó.
 * - [STALE]: el ancla tiene más de 45 días y nada la actualiza. La cifra es
 *   del corte, no de hoy, y así hay que presentarla.
 */
enum class Confianza { ALTA, MEDIA, STALE }

/**
 * El saldo de un producto y cómo se llegó a él.
 */
data class SaldoDerivado(
    val valor: Double,
    val confianza: Confianza,
    /** Fecha a la que corresponde la cifra. */
    val fechaReferencia: Long?,
    val terminos: List<TerminoSaldo>,
    val advertencias: List<String> = emptyList(),
) {
    val hayAncla: Boolean get() = terminos.isNotEmpty()

    companion object {
        val SIN_DATOS = SaldoDerivado(0.0, Confianza.STALE, null, emptyList())
    }
}

/**
 * Calcula el saldo de cada producto como **ancla certificada + delta**.
 *
 * El extracto es la única fuente de verdad: el banco lo certifica. Los archivos
 * de movimientos son un delta, no un saldo. Sumar movimientos desde cero da una
 * cifra que parece razonable pero no corresponde a nada, porque nunca se tiene
 * el histórico completo.
 */
object CalculadoraSaldo {

    /** Pasados estos días sin nada que lo actualice, el ancla deja de ser "hoy". */
    private const val DIAS_PARA_STALE = 45
    private const val UN_DIA_MS = 24L * 60 * 60 * 1000

    fun calcular(
        tipo: TipoInstrumento,
        ancla: Statement?,
        movimientos: List<Movimiento>,
        hoy: Long = System.currentTimeMillis(),
    ): SaldoDerivado = when (tipo) {
        TipoInstrumento.CUENTA -> deCuenta(ancla, movimientos, hoy)
        TipoInstrumento.TARJETA_CREDITO -> deTarjeta(ancla, movimientos, hoy)
        TipoInstrumento.CREDITO -> deCredito(ancla, movimientos, hoy)
    }

    /**
     * Cuenta: saldo certificado del extracto más los movimientos posteriores al corte.
     */
    private fun deCuenta(
        ancla: Statement?,
        movimientos: List<Movimiento>,
        hoy: Long,
    ): SaldoDerivado {
        val certificado = ancla?.saldoTotal
        if (ancla == null || certificado == null) {
            return sinAncla(movimientos, "Sin extracto: no hay saldo certificado del que partir")
        }

        // El saldo del extracto es el de la **noche** del último día: el banco
        // incluye todo lo de ese día, pero `periodoFin` lo guarda a las 00:00. Un
        // SMS del 30 de septiembre llega con su hora (16:53) y quedaba "posterior"
        // al corte aunque el saldo certificado ya lo contiene: el 30-sep de 2026
        // sumó $68.737 de más a la cuenta *7462 por contarlos dos veces.
        val inicioDelDiaSiguiente = ancla.periodoFin.siguienteDia()
        val posteriores = movimientos.filter { it.fechaHora >= inicioDelDiaSiguiente }
        val entradas = posteriores.filter { it.tipo.signo > 0 }.sumOf { it.valor }
        val salidas = posteriores.filter { it.tipo.signo < 0 }.sumOf { it.valor }

        val terminos = buildList {
            add(TerminoSaldo("Saldo del extracto", certificado, fechaCorta(ancla.periodoFin)))
            if (entradas > 0) {
                add(TerminoSaldo("Entradas posteriores", entradas, "${posteriores.count { it.tipo.signo > 0 }} movimientos"))
            }
            if (salidas > 0) {
                add(TerminoSaldo("Salidas posteriores", -salidas, "${posteriores.count { it.tipo.signo < 0 }} movimientos"))
            }
        }

        return SaldoDerivado(
            valor = certificado + entradas - salidas,
            confianza = confianza(ancla.periodoFin, posteriores, hoy),
            fechaReferencia = posteriores.maxOfOrNull { it.fechaHora } ?: ancla.periodoFin,
            terminos = terminos,
            advertencias = advertenciasContinuidad(inicioDelDiaSiguiente, posteriores),
        )
    }

    /** El inicio del día calendario que sigue a [this]. */
    private fun Long.siguienteDia(): Long =
        java.time.Instant.ofEpochMilli(this)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .plusDays(1)
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    /**
     * Tarjeta: lo facturado en el corte, más lo comprado que aún no entra a
     * ninguno, menos lo pagado después.
     *
     * Lo que decide si una compra ya está facturada es el campo del banco
     * ([Movimiento.conciliado]), **nunca** comparar fechas: hay compras del 14/07
     * sin facturar cuando el corte del 15/07 sí incluyó otras del mismo día.
     */
    private fun deTarjeta(
        ancla: Statement?,
        movimientos: List<Movimiento>,
        hoy: Long,
    ): SaldoDerivado {
        if (ancla == null) {
            return sinAncla(movimientos, "Sin extracto: no se sabe cuánto quedó facturado")
        }

        val facturado = ancla.saldoTotal ?: ancla.pagoTotal

        val sinFacturar = movimientos.filter { !it.conciliado && it.tipo.signo > 0 }
        val compras = sinFacturar.sumOf { it.valor }

        val pagos = movimientos.filter {
            it.tipo == TipoMovimiento.ABONO && it.fechaHora > ancla.periodoFin
        }
        val abonado = pagos.sumOf { it.valor }

        val terminos = buildList {
            add(TerminoSaldo("Facturado en el corte", facturado, fechaCorta(ancla.periodoFin)))
            if (compras > 0) {
                add(TerminoSaldo("Compras sin facturar", compras, "${sinFacturar.size} movimientos"))
            }
            if (abonado > 0) {
                add(TerminoSaldo("Pagos posteriores", -abonado, "${pagos.size} pagos"))
            }
        }

        val advertencias = mutableListOf<String>()
        if (facturado <= 0.0 && compras <= 0.0) {
            advertencias += "El extracto no reporta saldo: puede ser de otra moneda o estar vacío"
        }

        return SaldoDerivado(
            valor = (facturado + compras - abonado).coerceAtLeast(0.0),
            confianza = confianza(ancla.periodoFin, sinFacturar + pagos, hoy),
            fechaReferencia = (sinFacturar + pagos).maxOfOrNull { it.fechaHora } ?: ancla.periodoFin,
            terminos = terminos,
            advertencias = advertencias,
        )
    }

    /**
     * Crédito: saldo del extracto menos los abonos posteriores.
     *
     * Es el más frágil de los tres: la cuota puede ser casi toda intereses y
     * seguro, así que abonarla no baja el saldo en la misma proporción. Por eso
     * solo se descuentan abonos explícitos y la cifra se marca con su fecha.
     */
    private fun deCredito(
        ancla: Statement?,
        movimientos: List<Movimiento>,
        hoy: Long,
    ): SaldoDerivado {
        if (ancla == null) {
            return sinAncla(movimientos, "Sin extracto del crédito")
        }

        // Manda el capital, no el saldo total: el total incluye intereses y
        // seguros que aún no se han causado, así que no es lo que se debe hoy.
        // Además es lo que usa `ConstructorPortafolio` para proyectar, y cuando
        // los dos elegían distinto el mismo crédito mostraba $21.384.460 en su
        // tarjeta y sumaba $21.080.334 al total de la deuda.
        val saldo = ancla.saldoCapital ?: ancla.saldoTotal ?: 0.0
        val abonos = movimientos.filter {
            it.tipo == TipoMovimiento.ABONO && it.fechaHora > ancla.periodoFin
        }
        val abonado = abonos.sumOf { it.valor }

        // De la cuota, solo amortiza lo que sobra después de intereses y seguros.
        // Descontarla entera daba una deuda 330.712 MENOR que la real en un
        // crédito cuya cuota de 467.188 se va íntegra en 313.740 de intereses y
        // 153.448 de seguro: cero a capital, por mucho que se pague puntual.
        // La proporción sale del propio extracto, no de la tasa nominal.
        val fraccionQueAmortiza = if (ancla.pagoMinimo > 0.0) {
            ((ancla.pagoMinimo - ancla.interesesCorrientes - ancla.otrosCargos) / ancla.pagoMinimo)
                .coerceIn(0.0, 1.0)
        } else {
            1.0
        }
        val amortizado = abonado * fraccionQueAmortiza

        val terminos = buildList {
            add(TerminoSaldo("Saldo del extracto", saldo, fechaCorta(ancla.periodoFin)))
            if (abonado > 0) {
                add(
                    TerminoSaldo(
                        "Abonos posteriores",
                        -amortizado,
                        "${abonos.size} abonos; solo amortiza el " +
                            "%.0f %% de la cuota".format(fraccionQueAmortiza * 100),
                    )
                )
            }
        }

        val advertencias = mutableListOf<String>()
        // Una cuota que no amortiza capital deja el saldo intacto pese al pago.
        if (ancla.saldoCapital != null && ancla.pagoMinimo > 0) {
            val aCapital = ancla.pagoMinimo - ancla.interesesCorrientes - ancla.otrosCargos
            if (aCapital <= 0.0) {
                advertencias += "En este corte la cuota no abonó a capital: fue intereses y seguros"
            }
        }

        return SaldoDerivado(
            valor = (saldo - amortizado).coerceAtLeast(0.0),
            confianza = confianza(ancla.periodoFin, abonos, hoy),
            fechaReferencia = abonos.maxOfOrNull { it.fechaHora } ?: ancla.periodoFin,
            terminos = terminos,
            advertencias = advertencias,
        )
    }

    /**
     * Sin extracto no hay saldo confiable. Se devuelve el acumulado de
     * movimientos pero marcado, para no presentarlo como una cifra certificada.
     */
    private fun sinAncla(movimientos: List<Movimiento>, motivo: String): SaldoDerivado {
        if (movimientos.isEmpty()) return SaldoDerivado.SIN_DATOS

        val neto = movimientos.sumOf { it.tipo.signo * it.valor }
        return SaldoDerivado(
            valor = neto,
            confianza = Confianza.STALE,
            fechaReferencia = movimientos.maxOfOrNull { it.fechaHora },
            terminos = listOf(
                TerminoSaldo("Neto de movimientos", neto, "${movimientos.size} movimientos"),
            ),
            advertencias = listOf(motivo),
        )
    }

    private fun confianza(corte: Long, delta: List<Movimiento>, hoy: Long): Confianza {
        // Un ancla vieja no se rejuvenece porque encima haya movimientos nuevos.
        // Midiendo solo el delta, un crédito anclado en un extracto de hace 83
        // días se presentaba como ALTA por un único pago registrado la semana
        // pasada: el pago es reciente, pero el saldo del que parte no lo es.
        val diasDelAncla = (hoy - corte) / UN_DIA_MS
        if (diasDelAncla > DIAS_PARA_STALE) return Confianza.STALE

        val ultimoDato = delta.maxOfOrNull { it.fechaHora } ?: corte
        val dias = (hoy - ultimoDato) / UN_DIA_MS

        return when {
            dias > DIAS_PARA_STALE -> Confianza.STALE
            delta.isEmpty() -> Confianza.MEDIA
            else -> Confianza.ALTA
        }
    }

    /**
     * V4 del pipeline: los movimientos deben empezar el día siguiente al corte.
     * Un hueco significa que falta información y el saldo no es confiable.
     */
    private fun advertenciasContinuidad(corte: Long, delta: List<Movimiento>): List<String> {
        if (delta.isEmpty()) return emptyList()

        val primero = delta.minOf { it.fechaHora }
        val huecoDias = (primero - corte) / UN_DIA_MS

        return if (huecoDias > 1) {
            listOf("Faltan los movimientos de $huecoDias días después del corte")
        } else {
            emptyList()
        }
    }

    private fun fechaCorta(epoch: Long): String =
        java.time.Instant.ofEpochMilli(epoch)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .toString()
}
