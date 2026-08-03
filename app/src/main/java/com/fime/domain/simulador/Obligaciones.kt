package com.fime.domain.simulador

import com.fime.data.db.entity.Movimiento

/**
 * Deriva las obligaciones vivas de una tarjeta a partir de sus movimientos.
 *
 * Es la misma lectura que hace la app del banco en "Tus movimientos": cada compra
 * diferida es una deuda aparte con su plazo propio, y solo las que aún tienen
 * cuotas por cobrarse siguen contando.
 *
 * Vive en el dominio y no en un ViewModel porque la usan dos pantallas —el
 * detalle de la tarjeta y el simulador— y tienen que coincidir: si el detalle
 * dijera 4 deudas activas y el simulador proyectara sobre 5, ninguna de las dos
 * cifras sería creíble.
 */
object Obligaciones {

    /**
     * @param tasaMensual tasa del producto, que se aplica a las diferidas.
     *   Las compras a una cuota van al 0 %: el banco no las financia.
     */
    fun activas(movimientos: List<Movimiento>, tasaMensual: Double): List<Obligacion> =
        movimientos.mapNotNull { m -> deMovimiento(m, tasaMensual) }
            // Primero la que más cuotas le faltan: es la que domina el plazo.
            .sortedByDescending { it.saldoPendiente }

    /**
     * @return null si el movimiento no es una compra diferida viva: sin plan de
     *   cuotas, a una sola cuota, o ya terminada de pagar.
     */
    fun deMovimiento(m: Movimiento, tasaMensual: Double): Obligacion? {
        val total = m.cuotaTotal ?: return null
        val actual = m.cuotaActual ?: return null
        val cuota = m.valorCuota ?: return null

        if (total <= 1) return null

        val restantes = total - actual + 1
        if (restantes <= 0) return null

        return Obligacion(
            id = m.id,
            descripcion = m.contraparte,
            valorOriginal = m.valor,
            instrumentoId = m.instrumentoId,
            cuotaCapital = cuota,
            cuotasRestantes = restantes,
            tasaMensual = tasaMensual,
            cuotasTotales = total,
        )
    }

    /** Cuota de capital que se cobra este mes por el conjunto. */
    fun capitalDelMes(obligaciones: List<Obligacion>): Double =
        obligaciones.sumOf { it.cuotaCapital }

    /** Interés que causa este mes el conjunto, cada una con su tasa. */
    fun interesDelMes(obligaciones: List<Obligacion>): Double =
        obligaciones.sumOf { it.tasaMensual * it.saldoPendiente }

    /**
     * Qué cambia si esta deuda se pasa a otro número de cuotas.
     *
     * El capital pendiente no cambia —se reparte distinto—, así que el efecto real
     * es sobre la cuota del mes y sobre el interés que falta por causarse.
     *
     * @param tasaNueva la vigente hoy: reprogramar re-precia la deuda, y suponer
     *   que conserva la tasa del origen subestima el costo.
     */
    fun rediferir(
        original: Obligacion,
        nuevoPlazo: Int,
        tasaNueva: Double = original.tasaMensual,
    ): CambioDeCuotas? {
        if (nuevoPlazo <= 0) return null

        val saldo = original.saldoPendiente
        return CambioDeCuotas(
            original = original,
            propuesta = original.copy(
                cuotaCapital = saldo / nuevoPlazo,
                cuotasRestantes = nuevoPlazo,
                tasaMensual = tasaNueva,
                cuotasTotales = nuevoPlazo,
            ),
        )
    }
}

/**
 * Comparación de una deuda contra sí misma con otro plazo.
 *
 * Se expone en deltas porque es lo accionable: el valor absoluto de la cuota
 * nueva no dice si conviene, la diferencia sí.
 */
data class CambioDeCuotas(
    val original: Obligacion,
    val propuesta: Obligacion,
) {
    /** Negativo = la cuota del próximo mes baja. */
    val deltaCuota: Double get() = propuesta.primeraCuota - original.primeraCuota

    /** Positivo = terminas pagando más intereses por estirar el plazo. */
    val deltaInteres: Double get() = propuesta.interesRemanente - original.interesRemanente

    /**
     * Cuánto interés extra cuesta cada peso de alivio mensual.
     *
     * Null cuando no hay alivio que comprar (la cuota sube o queda igual).
     */
    val costoPorPesoDeAlivio: Double?
        get() = if (deltaCuota < 0 && deltaInteres > 0) deltaInteres / -deltaCuota else null
}
