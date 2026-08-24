package com.fime.domain.simulador

import com.fime.data.db.entity.Movimiento
import com.fime.domain.categorias.Categorizador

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
     * @param tasaMensual tasa del producto. Solo se usa como respaldo: manda la
     *   tasa que el extracto reporta para **cada compra**. Las compras a una
     *   cuota van al 0 %: el banco no las financia.
     */
    /**
     * @param cuotasYaPagadas cuántas cuotas posteriores al extracto ya se
     *   abonaron. Ver [deMovimiento].
     */
    fun activas(
        movimientos: List<Movimiento>,
        tasaMensual: Double,
        categorizador: Categorizador = Categorizador(),
        cuotasYaPagadas: Int = 0,
    ): List<Obligacion> =
        movimientos
            .mapNotNull { m -> deMovimiento(m, tasaMensual, categorizador, cuotasYaPagadas) }
            // Primero la que más cuotas le faltan: es la que domina el plazo.
            .sortedByDescending { it.saldoPendiente }

    /**
     * @param cuotasYaPagadas cuotas que el extracto todavía muestra como
     *   pendientes pero que ya se pagaron.
     *
     *   El extracto congela `cuotaActual` en el corte: si el corte se pagó
     *   después, esa cuota ya no se debe. Sin descontarla, el capital pendiente
     *   de la Gold daba $4.849.179 contra un saldo derivado de $4.291.667 —más
     *   deuda en cuotas que deuda total—, la diferencia se recortaba a cero y
     *   las compras sin facturar desaparecían del plan.
     *
     * @return null si el movimiento no es una compra diferida viva: sin plan de
     *   cuotas, a una sola cuota, o ya terminada de pagar.
     */
    fun deMovimiento(
        m: Movimiento,
        tasaMensual: Double,
        categorizador: Categorizador = Categorizador(),
        cuotasYaPagadas: Int = 0,
    ): Obligacion? {
        // La tasa vive en la COMPRA, no en la tarjeta. El extracto la reporta
        // compra por compra y no todas pagan lo mismo: en la Blue las tres de
        // MERCADO PAGO venían a 0 % —las "3 cuotas sin interés"— y en la Gold
        // convivían cinco tasas entre 1,8311 % y 2,1285 %. Aplicarle a todas la
        // nominal de la tarjeta inflaba el mínimo de la Blue en $12.102, que era
        // exactamente toda su diferencia contra la cifra del banco.
        //
        // La del producto queda de respaldo: los movimientos que llegan por SMS
        // no traen tasa, y ahí lo prudente es suponer la más cara.
        val total = m.cuotaTotal ?: return null
        val actual = m.cuotaActual ?: return null
        val cuota = m.valorCuota ?: return null

        if (total <= 1) return null

        val restantes = total - actual + 1 - cuotasYaPagadas
        if (restantes <= 0) return null

        return Obligacion(
            id = m.id,
            descripcion = m.contraparte,
            valorOriginal = m.valor,
            instrumentoId = m.instrumentoId,
            cuotaCapital = cuota,
            cuotasRestantes = restantes,
            tasaMensual = m.interesMensual ?: tasaMensual,
            cuotasTotales = total,
            categoriaId = categorizador.de(m),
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
