package com.fime.domain

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow

/**
 * Una compra diferida que todavía tiene cuotas por cobrarse.
 * Sale del extracto, donde el número de cuotas viene como "5/36".
 */
data class CompraDiferida(
    val descripcion: String,
    val valorCuota: Double,
    val cuotasRestantes: Int,
)

/** Una fila de la tabla de amortización. */
data class MesProyectado(
    val numero: Int,
    val saldoInicial: Double,
    val interes: Double,
    val pago: Double,
    val abonoCapital: Double,
    val saldoFinal: Double,
)

/**
 * Resultado de proyectar una forma de pago.
 *
 * @param nuncaSeSalda true si el pago no alcanza a cubrir los intereses: la deuda
 *   crece o se queda igual para siempre. Es el caso que hay que advertir.
 */
data class Proyeccion(
    val meses: List<MesProyectado>,
    val interesTotal: Double,
    val pagoTotal: Double,
    val nuncaSeSalda: Boolean,
) {
    val mesesParaSaldar: Int get() = if (nuncaSeSalda) Int.MAX_VALUE else meses.size
}

/**
 * Cálculos de amortización de tarjeta de crédito.
 *
 * Kotlin puro y sin dependencias de Android para poder probarlo con precisión.
 * Todas las tasas se manejan en tanto por uno mensual (2.1285 % → 0.021285).
 */
object AmortizationEngine {

    /** Tope de la simulación: 50 años. Evita ciclos infinitos con pagos ridículos. */
    private const val MAX_MESES = 600

    /**
     * Interés que causa en un mes la parte del saldo que sí genera intereses.
     *
     * OJO: [saldoQueCausaIntereses] NO es la deuda total. En el extracto de
     * Bancolombia las compras a 1 cuota están al 0 % y solo las diferidas a 2-36
     * meses causan el 2.1285 %. En el corte de julio 2026, sobre un saldo anterior
     * de $5.650.802 el banco liquidó $78.768 de intereses, que corresponden a unos
     * $3.700.655 diferidos: aplicar la tasa al saldo completo daría $120.277 y
     * sobreestimaría la deuda en más de un 50 %.
     *
     * Usa [saldoQueCausaIntereses] para obtener la base correcta.
     */
    fun interesDelMes(saldoQueCausaIntereses: Double, tasaMensual: Double): Double =
        if (saldoQueCausaIntereses <= 0) 0.0 else saldoQueCausaIntereses * tasaMensual

    /**
     * Deriva, a partir del interés que cobró el banco, qué parte del saldo está
     * causando intereses. Es la operación inversa de [interesDelMes].
     *
     * Permite calibrar la proyección con lo que el extracto ya cobró, en vez de
     * suponer que toda la deuda es diferida.
     */
    fun saldoQueCausaIntereses(interesCobrado: Double, tasaMensual: Double): Double =
        if (tasaMensual <= 0.0) 0.0 else interesCobrado / tasaMensual

    /**
     * Suma de las cuotas pendientes: la parte de la deuda que sí genera intereses.
     * Cada compra diferida aporta `valorCuota × cuotasRestantes`.
     */
    fun saldoDiferido(compras: List<CompraDiferida>): Double =
        compras.sumOf { it.valorCuota * it.cuotasRestantes }

    /**
     * Convierte una tasa efectiva anual a su equivalente mensual:
     *
     *     r_mensual = (1 + EA)^(1/12) − 1
     *
     * Hace falta porque el extracto de crédito solo publica la E.A. (14.43 %),
     * mientras que el de tarjeta trae ambas. No es dividir entre 12: eso ignoraría
     * la capitalización y subestimaría el interés.
     *
     * @param efectivaAnual en tanto por uno (0.1443 para 14.43 %).
     */
    fun mensualDesdeEfectivaAnual(efectivaAnual: Double): Double =
        if (efectivaAnual <= 0.0) 0.0 else (1.0 + efectivaAnual).pow(1.0 / 12.0) - 1.0

    /**
     * La operación inversa: de mes vencido a efectiva anual.
     *
     *     EA = (1 + r_mensual)^12 − 1
     *
     * Hace falta porque el extracto de Nu solo publica la mensual —lo dice en el
     * pie: "La tasa de tu extracto está expresada en Mes Vencido"— y la app
     * muestra la E.A., que es la cifra con la que se comparan productos.
     *
     * @param mensual en tanto por uno (0.0216 para 2.16 %).
     */
    fun efectivaAnualDesdeMensual(mensual: Double): Double =
        if (mensual <= 0.0) 0.0 else (1.0 + mensual).pow(12.0) - 1.0

    /**
     * Cuota fija necesaria para saldar una deuda en un plazo dado.
     *
     *     P = B · r / (1 − (1+r)^−n)
     *
     * Es la respuesta a "no me alcanza con el mínimo, ¿entonces cuánto?". Decir
     * solo que la deuda es perpetua no ayuda; esto da la cifra concreta.
     *
     * @param cargosFijos cuota de manejo o seguros, que se suman aparte porque no
     *   generan intereses.
     */
    fun cuotaParaPlazo(
        saldo: Double,
        tasaMensual: Double,
        meses: Int,
        cargosFijos: Double = 0.0,
    ): Double {
        if (saldo <= 0.0 || meses <= 0) return 0.0
        // Sin intereses el capital se reparte en partes iguales.
        if (tasaMensual <= 0.0) return saldo / meses + cargosFijos

        val descuento = (1.0 + tasaMensual).pow(-meses.toDouble())
        return saldo * tasaMensual / (1.0 - descuento) + cargosFijos
    }

    /** Plazo por defecto cuando el mínimo no amortiza: 7 años. */
    const val PLAZO_POR_DEFECTO_MESES = 84

    /**
     * Proyecta el pago de una deuda abonando un monto fijo cada mes.
     *
     * Es el simulador de escenarios: "si pago $X mensuales, ¿cuánto tardo y cuánto
     * interés termino pagando?".
     */
    fun proyectar(
        saldo: Double,
        tasaMensual: Double,
        pagoMensual: Double,
        cuotaManejo: Double = 0.0,
    ): Proyeccion {
        if (saldo <= 0.0) {
            return Proyeccion(emptyList(), 0.0, 0.0, nuncaSeSalda = false)
        }

        // Si el pago no cubre ni los intereses más la cuota de manejo, la deuda
        // nunca baja. Se detecta antes de simular para poder avisarlo claro.
        val primerInteres = interesDelMes(saldo, tasaMensual)
        if (pagoMensual <= primerInteres + cuotaManejo) {
            return Proyeccion(
                meses = emptyList(),
                interesTotal = 0.0,
                pagoTotal = 0.0,
                nuncaSeSalda = true,
            )
        }

        val meses = mutableListOf<MesProyectado>()
        var saldoActual = saldo
        var interesAcumulado = 0.0
        var pagadoAcumulado = 0.0
        var mes = 1

        while (saldoActual > 0.005 && mes <= MAX_MESES) {
            val interes = interesDelMes(saldoActual, tasaMensual)
            val deudaConInteres = saldoActual + interes + cuotaManejo

            // El último mes se paga solo lo que falta, no la cuota completa.
            val pago = minOf(pagoMensual, deudaConInteres)
            val abonoCapital = pago - interes - cuotaManejo
            val saldoFinal = (saldoActual - abonoCapital).coerceAtLeast(0.0)

            meses += MesProyectado(
                numero = mes,
                saldoInicial = saldoActual,
                interes = interes,
                pago = pago,
                abonoCapital = abonoCapital,
                saldoFinal = saldoFinal,
            )

            interesAcumulado += interes
            pagadoAcumulado += pago
            saldoActual = saldoFinal
            mes++
        }

        return Proyeccion(
            meses = meses,
            interesTotal = interesAcumulado,
            pagoTotal = pagadoAcumulado,
            nuncaSeSalda = saldoActual > 0.005,
        )
    }

    /**
     * Proyecta pagando cada mes solo lo mínimo exigido.
     *
     * El mínimo no es un porcentaje fijo: es la suma de las cuotas de las compras
     * diferidas vigentes ese mes, más los intereses y la cuota de manejo. Por eso
     * baja a medida que las compras se van terminando de pagar.
     */
    fun proyectarPagoMinimo(
        saldo: Double,
        tasaMensual: Double,
        compras: List<CompraDiferida>,
        cuotaManejo: Double = 0.0,
    ): Proyeccion {
        if (saldo <= 0.0) {
            return Proyeccion(emptyList(), 0.0, 0.0, nuncaSeSalda = false)
        }

        val meses = mutableListOf<MesProyectado>()
        var saldoActual = saldo
        var interesAcumulado = 0.0
        var pagadoAcumulado = 0.0

        // Copia mutable de las cuotas pendientes de cada compra.
        val restantes = compras.map { it.cuotasRestantes }.toMutableList()
        var mes = 1

        while (saldoActual > 0.005 && mes <= MAX_MESES) {
            val interes = interesDelMes(saldoActual, tasaMensual)

            val cuotasDelMes = compras.indices
                .filter { restantes[it] > 0 }
                .sumOf { compras[it].valorCuota }

            val minimo = cuotasDelMes + interes + cuotaManejo
            val deudaConInteres = saldoActual + interes + cuotaManejo
            val pago = minOf(minimo, deudaConInteres)
            val abonoCapital = pago - interes - cuotaManejo

            // Sin compras diferidas vigentes el mínimo solo cubre intereses:
            // el capital no baja y la deuda es perpetua.
            if (abonoCapital <= 0.0) {
                return Proyeccion(
                    meses = meses,
                    interesTotal = interesAcumulado,
                    pagoTotal = pagadoAcumulado,
                    nuncaSeSalda = true,
                )
            }

            val saldoFinal = (saldoActual - abonoCapital).coerceAtLeast(0.0)

            meses += MesProyectado(
                numero = mes,
                saldoInicial = saldoActual,
                interes = interes,
                pago = pago,
                abonoCapital = abonoCapital,
                saldoFinal = saldoFinal,
            )

            interesAcumulado += interes
            pagadoAcumulado += pago
            saldoActual = saldoFinal

            for (i in restantes.indices) {
                if (restantes[i] > 0) restantes[i]--
            }
            mes++
        }

        return Proyeccion(
            meses = meses,
            interesTotal = interesAcumulado,
            pagoTotal = pagadoAcumulado,
            nuncaSeSalda = saldoActual > 0.005,
        )
    }

    /**
     * Meses para saldar una deuda con abono fijo, por fórmula cerrada:
     *
     *     n = -ln(1 - r·B/P) / ln(1 + r)
     *
     * Sirve para responder rápido sin construir la tabla completa.
     *
     * @return null si el pago no alcanza a cubrir los intereses.
     */
    fun mesesParaSaldar(saldo: Double, tasaMensual: Double, pagoMensual: Double): Int? {
        if (saldo <= 0.0) return 0
        if (tasaMensual <= 0.0) return ceil(saldo / pagoMensual).toInt()

        val interes = saldo * tasaMensual
        if (pagoMensual <= interes) return null

        val n = -ln(1 - tasaMensual * saldo / pagoMensual) / ln(1 + tasaMensual)
        return ceil(n).toInt()
    }

    /**
     * Cuánto se ahorra en intereses pagando [pagoPropuesto] en vez de [pagoBase].
     * Negativo significaría pagar más intereses.
     */
    fun ahorroEnIntereses(
        saldo: Double,
        tasaMensual: Double,
        pagoBase: Double,
        pagoPropuesto: Double,
        cuotaManejo: Double = 0.0,
    ): Double {
        val base = proyectar(saldo, tasaMensual, pagoBase, cuotaManejo)
        val propuesto = proyectar(saldo, tasaMensual, pagoPropuesto, cuotaManejo)
        if (base.nuncaSeSalda || propuesto.nuncaSeSalda) return 0.0
        return base.interesTotal - propuesto.interesTotal
    }
}
