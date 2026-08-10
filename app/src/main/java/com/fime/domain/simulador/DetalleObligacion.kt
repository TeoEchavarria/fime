package com.fime.domain.simulador

import kotlin.math.ceil

/**
 * La vida completa de **una** deuda: lo que ya se pagó, lo que falta y lo que
 * termina costando.
 *
 * Nada de esto sale de recibos. El banco reporta un solo abono por corte
 * —$2.511.457 a la Gold—, nunca cuánto de ese pago fue a la nevera y cuánto a
 * Homecenter. Lo que sí se conoce es la posición dentro del plan ("cuota 6 de
 * 12") y la tasa pactada, y con eso el pasado se reconstruye con **la misma
 * fórmula** que proyecta el futuro: en una compra a capital constante, la cuota
 * `j` cobra `c` de capital más `i · c · (N − j + 1)` de interés sobre el saldo
 * que quedaba.
 *
 * De ahí sale que el interés ya causado sea
 *
 *     I(pagado) = i · c · [N(N+1) − r(r+1)] / 2
 *
 * que sumado a [Obligacion.interesRemanente] da exactamente el interés de toda
 * la vida de la compra: `i · c · N(N+1)/2`. Que las dos mitades cierren contra
 * el total es lo que hace verificable la reconstrucción.
 *
 * **Son cifras derivadas, no hechos.** La pantalla tiene que decirlo: si el
 * plazo real se reprogramó o hubo un prepago que no se importó, la
 * reconstrucción no lo sabe.
 */
data class DetalleObligacion(val obligacion: Obligacion) {

    private val c: Double get() = obligacion.cuotaCapital
    private val r: Int get() = obligacion.cuotasRestantes
    private val i: Double get() = obligacion.tasaMensual

    /** Plazo pactado. Sin él no hay pasado que reconstruir. */
    val plazo: Int? get() = obligacion.cuotasTotales

    /** La cuota que se cobra en el próximo corte. */
    val cuotaEnCurso: Int? get() = obligacion.cuotaActual

    /** Cuántas cuotas quedaron atrás. */
    val cuotasPagadas: Int get() = plazo?.let { it - r } ?: 0

    val capitalPagado: Double get() = c * cuotasPagadas

    /**
     * Interés ya causado por esta compra, reconstruido con la fórmula del plan.
     * Cero cuando no se conoce el plazo: sin él no se sabe dónde empezó.
     */
    val interesPagado: Double
        get() {
            val n = plazo ?: return 0.0
            return i * c * (n.toDouble() * (n + 1) - r.toDouble() * (r + 1)) / 2.0
        }

    val capitalPendiente: Double get() = obligacion.saldoPendiente

    val interesPendiente: Double get() = obligacion.interesRemanente

    /** Lo que falta por girar por esta compra. */
    val faltaPorPagar: Double get() = capitalPendiente + interesPendiente

    /** Lo que costaba la compra antes de intereses. */
    val capitalTotal: Double get() = plazo?.let { c * it } ?: capitalPendiente

    /** Lo que la compra termina costando de principio a fin, intereses incluidos. */
    val costoTotal: Double get() = capitalTotal + interesPagado + interesPendiente

    /** Cuánto encarecen los intereses la compra, en tanto por uno. */
    val sobrecosto: Double
        get() = if (capitalTotal <= 0.0) 0.0
        else (interesPagado + interesPendiente) / capitalTotal

    /**
     * Qué pasaría si a partir de hoy esta deuda se pagara a razón de [montoMensual].
     *
     * Se traduce el monto a un plazo y se reusa [Obligaciones.rediferir], que es
     * el motor que ya compara una deuda contra sí misma. Traducir aquí y
     * comparar allá evita tener dos definiciones de "cuánto ahorro".
     *
     * En una compra a capital constante la primera cuota es
     * `c' + i·c'·n` con `c' = S/n`, es decir `S·(1/n + i)`. Despejando:
     *
     *     n = S / (P − i·S)
     *
     * @return null si [montoMensual] no supera el interés del mes: ahí la deuda
     *   no se extingue nunca, y devolver un plazo enorme lo disfrazaría de plan.
     */
    fun siPagara(montoMensual: Double): CambioDeCuotas? {
        val saldo = capitalPendiente
        if (saldo <= 0.0 || montoMensual <= 0.0) return null

        val interesDelMes = i * saldo
        if (montoMensual <= interesDelMes) return null

        val plazoNuevo = ceil(saldo / (montoMensual - interesDelMes)).toInt()
        return Obligaciones.rediferir(obligacion, plazoNuevo.coerceAtLeast(1))
    }

    /** El mínimo que hay que girar cada mes para que la deuda baje. */
    val montoMinimoUtil: Double get() = i * capitalPendiente
}
