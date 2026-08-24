package com.fime.domain.simulador

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow

/**
 * Cómo se amortiza una deuda.
 *
 * - [CAPITAL_CONSTANTE]: el capital de la cuota es fijo y el interés se cobra
 *   aparte sobre el saldo. Es el esquema de las compras diferidas de tarjeta: el
 *   pago total **decrece** mes a mes aunque el capital sea constante.
 * - [FRANCES]: cuota fija, con el reparto capital/interés cambiando cada mes.
 * - [ROTATIVO]: el mínimo es un porcentaje del saldo y no amortiza de verdad.
 */
enum class EsquemaAmortizacion { CAPITAL_CONSTANTE, FRANCES, ROTATIVO }

/**
 * Una deuda individual dentro de un producto.
 *
 * **La unidad atómica no es la tarjeta, es la obligación.** Una tarjeta es un
 * contenedor de N deudas independientes, cada una con su plazo, su tasa fija
 * pactada al origen y su fecha de extinción. Tratar la tarjeta como una sola
 * deuda con una tasa promedio produce error en la cuota, en el interés y en la
 * fecha en que se termina de pagar.
 */
data class Obligacion(
    val id: Long,
    val descripcion: String,
    val valorOriginal: Double,
    /** Producto al que pertenece, para poder desglosar la cuota por tarjeta. */
    val instrumentoId: Long = 0,
    /** Capital de cada cuota: `V / N`. Constante durante toda la vida. */
    val cuotaCapital: Double,
    /** Cuotas que faltan por cobrarse: `N − n`. */
    val cuotasRestantes: Int,
    /** Tasa mensual **fija al origen**, no la vigente hoy. */
    val tasaMensual: Double,
    val esquema: EsquemaAmortizacion = EsquemaAmortizacion.CAPITAL_CONSTANTE,
    /** Plazo pactado al comprar. Null cuando el origen no lo dice. */
    val cuotasTotales: Int? = null,
    /** En qué se fue esta compra. Ver `Categorizador`. */
    val categoriaId: Long = com.fime.data.db.entity.Categoria.VARIOS,
    /**
     * Movimientos que componen un bloque agregado, cuando lo es.
     *
     * Vacío en una compra diferida, que ya **es** un movimiento. Lleno en
     * "Compras a una cuota", que resume varias: sin esta lista el bloque es un
     * monto ciego que solo se puede etiquetar entero, y el usuario no puede
     * decir que el mercado es Alimentación y el cine es Ocio.
     */
    val componentes: List<Long> = emptyList(),
    /**
     * Cortes que faltan para que esta deuda empiece a cobrarse.
     *
     * Una compra hecha **después** del corte vigente no entra en ese corte: el
     * banco la factura en el siguiente. Sin esto, una compra del 17 de agosto
     * caía dentro del mínimo del corte del 15, que ya estaba cerrado.
     *
     * No cambia cuánto se debe, solo cuándo se cobra: [saldoPendiente] sigue
     * siendo el capital íntegro desde el primer día.
     */
    val mesesDeGracia: Int = 0,
) {
    /** Capital que falta por pagar: `c · r`. */
    val saldoPendiente: Double get() = cuotaCapital * cuotasRestantes

    /** Cuota que ya va corriendo dentro del plan: `N − r + 1`. */
    val cuotaActual: Int? get() = cuotasTotales?.let { it - cuotasRestantes + 1 }

    /**
     * Lo que se cobra el próximo mes por esta deuda: capital fijo más el interés
     * del saldo vivo. Decrece mes a mes porque el saldo baja.
     */
    val primeraCuota: Double get() = cuotaCapital + tasaMensual * saldoPendiente

    /**
     * Interés que falta por causarse hasta extinguir la obligación.
     *
     *     I = i · S · (r + 1) / 2
     *
     * Sale de sumar los saldos decrecientes: cada mes el saldo baja en `c`, así
     * que `Σ c·(r−m+1) = S·(r+1)/2`.
     */
    val interesRemanente: Double
        get() = if (cuotasRestantes <= 0) 0.0
        else tasaMensual * saldoPendiente * (cuotasRestantes + 1) / 2.0

    /**
     * Interés evitado por cada peso abonado a **esta** obligación.
     *
     * Es la métrica correcta para priorizar un abono, y no la tasa sola: una
     * deuda barata pero larga puede ahorrar más por peso que una cara a punto de
     * terminar. Ordenar solo por tasa —la "avalancha" clásica— es subóptimo aquí.
     */
    val ahorroPorPeso: Double
        get() = if (cuotasRestantes <= 0) 0.0
        else tasaMensual * (cuotasRestantes + 1) / 2.0

    /** Una compra a una cuota va al 0 %: prepagarla no ahorra nada. */
    val generaIntereses: Boolean get() = tasaMensual > 0.0
}

/**
 * Un crédito de cuota fija.
 *
 * El seguro y los otros conceptos **no atacan la deuda**: son cargos fijos por
 * mes de vida del crédito. Solo [disponible] amortiza.
 */
data class CreditoFrances(
    val id: Long,
    val descripcion: String,
    val saldoCapital: Double,
    val tasaMensual: Double,
    /** Cuota total que cobra el banco, seguros incluidos. */
    val cuotaTotal: Double,
    val seguro: Double = 0.0,
    val otrosConceptos: Double = 0.0,
    /**
     * Categoría del crédito entero.
     *
     * Su cuota no viene de ningún comercio, así que el reparto no puede
     * deducirla: un crédito de vehículo es Transporte y uno de libre inversión
     * es Personal, y eso solo lo sabe el usuario. Sin decidir, cae en `Varios`.
     */
    val categoriaId: Long = com.fime.data.db.entity.Categoria.VARIOS,
    /** Cuota que va corriendo según el extracto ("12" de 12/60). */
    val cuotaActual: Int? = null,
) {
    /** Lo único que baja el capital. */
    val disponible: Double get() = cuotaTotal - seguro - otrosConceptos

    /** Interés del primer mes. Si la cuota no lo cubre, la deuda no se extingue. */
    val interesDelMes: Double get() = saldoCapital * tasaMensual

    /**
     * Con `D ≤ S·i` la deuda es perpetua. Hay que bloquear la proyección y
     * avisar, no devolver un número grande que parezca un plazo.
     */
    val esFactible: Boolean get() = disponible > interesDelMes

    /** Meses que faltan: `n = −ln(1 − S·i/D) / ln(1+i)`. */
    val mesesRestantes: Int?
        get() {
            if (!esFactible) return null
            if (tasaMensual <= 0.0) return ceil(saldoCapital / disponible).toInt()
            val n = -ln(1 - saldoCapital * tasaMensual / disponible) / ln(1 + tasaMensual)
            return ceil(n).toInt()
        }

    companion object {
        /** Cuota que salda un capital en un plazo: `PMT = S·i / (1 − (1+i)^−n)`. */
        fun cuotaPara(saldo: Double, tasaMensual: Double, meses: Int): Double {
            if (saldo <= 0 || meses <= 0) return 0.0
            if (tasaMensual <= 0.0) return saldo / meses
            return saldo * tasaMensual / (1 - (1 + tasaMensual).pow(-meses.toDouble()))
        }

        /**
         * Plazo necesario para una cuota objetivo.
         *
         * @return null si la cuota no cubre ni el interés: es infactible, no un
         *   plazo muy largo.
         */
        fun plazoPara(saldo: Double, tasaMensual: Double, cuotaDisponible: Double): Int? {
            if (saldo <= 0) return 0
            if (cuotaDisponible <= saldo * tasaMensual) return null
            if (tasaMensual <= 0.0) return ceil(saldo / cuotaDisponible).toInt()
            val n = -ln(1 - saldo * tasaMensual / cuotaDisponible) / ln(1 + tasaMensual)
            return ceil(n).toInt()
        }
    }
}

/**
 * Foto inmutable del portafolio sobre la que corren los simuladores.
 *
 * Los simuladores son funciones puras sobre este snapshot: nunca tocan el estado
 * real, así que se pueden encadenar y comparar sin efectos secundarios.
 */
data class Snapshot(
    val obligaciones: List<Obligacion> = emptyList(),
    val creditos: List<CreditoFrances> = emptyList(),
    /** Gasto fijo mientras el producto esté abierto, aunque no haya deuda. */
    val cuotaManejo: Double = 0.0,
    val cupoTotal: Double? = null,
    val ingresoBase: Double? = null,
) {
    val saldoUtilizado: Double get() = obligaciones.sumOf { it.saldoPendiente }

    val cupoDisponible: Double?
        get() = cupoTotal?.let { (it - saldoUtilizado).coerceAtLeast(0.0) }

    /** Interés que falta por pagar en todo el portafolio. */
    val interesRemanente: Double
        get() = obligaciones.sumOf { it.interesRemanente } + interesRemanenteCreditos

    private val interesRemanenteCreditos: Double
        get() = creditos.sumOf { c ->
            val n = c.mesesRestantes ?: return@sumOf 0.0
            (c.disponible * n - c.saldoCapital).coerceAtLeast(0.0)
        }
}
