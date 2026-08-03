package com.fime.domain

/**
 * Una deuda a la que todavía se le puede cambiar el número de cuotas.
 *
 * Solo las compras que no han entrado a un corte son modificables en la sucursal
 * virtual, así que son las únicas que el optimizador puede tocar.
 */
data class DeudaActiva(
    val id: Long,
    val descripcion: String,
    /** Valor pendiente de la compra. */
    val saldo: Double,
    val cuotasActuales: Int,
)

/** Cambio propuesto para una deuda. */
data class AjusteCuota(
    val deuda: DeudaActiva,
    val cuotasPropuestas: Int,
) {
    val cuotaMensual: Double get() = saldoSobre(cuotasPropuestas)
    val cuotaActual: Double get() = saldoSobre(deuda.cuotasActuales)
    val cambia: Boolean get() = cuotasPropuestas != deuda.cuotasActuales

    private fun saldoSobre(n: Int) = if (n <= 0) 0.0 else deuda.saldo / n
}

/**
 * Plan de cuotas resultante.
 *
 * @param alcanzaElPresupuesto false si ni siquiera la configuración más larga
 *   posible cabe en el monto que el usuario puede pagar.
 */
data class PlanCuotas(
    val ajustes: List<AjusteCuota>,
    val cuotaMensual: Double,
    val interesTotal: Double,
    val meses: Int,
    val alcanzaElPresupuesto: Boolean,
) {
    val hayCambios: Boolean get() = ajustes.any { it.cambia }
}

/**
 * Ajusta el número de cuotas de las deudas activas para pagar el mínimo interés
 * posible dentro de un presupuesto mensual.
 *
 * **La idea de fondo:** con una tasa única, el interés total depende de cuánto
 * capital queda vivo cada mes. Cuanto antes se amortice, menos interés se paga.
 * Como el banco exige al menos la suma de las cuotas, diferir a menos cuotas
 * obliga a pagar más rápido y por tanto a pagar menos intereses. Entonces
 * optimizar es **acortar las cuotas todo lo que el presupuesto permita**.
 */
object CuotaOptimizer {

    /** Máximo que ofrece Bancolombia para diferir compras. */
    const val CUOTAS_MAXIMAS = 48

    /**
     * @param presupuestoMensual cuánto está dispuesto a pagar al mes.
     * @return el plan óptimo, o uno marcado con [PlanCuotas.alcanzaElPresupuesto]
     *   en false si ni la configuración más larga cabe.
     */
    fun optimizar(
        deudas: List<DeudaActiva>,
        tasaMensual: Double,
        presupuestoMensual: Double,
        cuotasMaximas: Int = CUOTAS_MAXIMAS,
    ): PlanCuotas {
        if (deudas.isEmpty()) {
            return PlanCuotas(emptyList(), 0.0, 0.0, 0, alcanzaElPresupuesto = true)
        }

        val total = deudas.sumOf { it.saldo }
        val interesPrimerMes = AmortizationEngine.interesDelMes(total, tasaMensual)

        // Con el plazo más largo posible la cuota es la mínima alcanzable.
        val cuotaMasBaja = total / cuotasMaximas + interesPrimerMes
        if (presupuestoMensual < cuotaMasBaja) {
            val plan = deudas.map { AjusteCuota(it, cuotasMaximas) }
            return evaluar(plan, tasaMensual, alcanza = false)
        }

        // Punto de partida: el plazo uniforme más corto que cabe en el presupuesto.
        var plazo = cuotasMaximas
        for (m in 1..cuotasMaximas) {
            if (total / m + interesPrimerMes <= presupuestoMensual) {
                plazo = m
                break
            }
        }

        val cuotas = deudas.associate { it.id to plazo }.toMutableMap()

        // Con el plazo uniforme suele sobrar presupuesto. Se acortan deudas una a
        // una mientras quepa. Se empieza por las más grandes: son las que más
        // interés ahorran por cada mes que se adelantan.
        val porTamano = deudas.sortedByDescending { it.saldo }
        var huboMejora = true
        while (huboMejora) {
            huboMejora = false
            for (deuda in porTamano) {
                val actual = cuotas.getValue(deuda.id)
                if (actual <= 1) continue

                cuotas[deuda.id] = actual - 1
                val costo = costoMensual(deudas, cuotas) + interesPrimerMes
                if (costo <= presupuestoMensual) {
                    huboMejora = true
                } else {
                    cuotas[deuda.id] = actual
                }
            }
        }

        val ajustes = deudas.map { AjusteCuota(it, cuotas.getValue(it.id)) }
        return evaluar(ajustes, tasaMensual, alcanza = true)
    }

    /** Proyecta el plan actual, sin cambiar nada, para poder comparar. */
    fun planActual(deudas: List<DeudaActiva>, tasaMensual: Double): PlanCuotas =
        evaluar(
            deudas.map { AjusteCuota(it, it.cuotasActuales) },
            tasaMensual,
            alcanza = true,
        )

    private fun costoMensual(deudas: List<DeudaActiva>, cuotas: Map<Long, Int>): Double =
        deudas.sumOf { it.saldo / cuotas.getValue(it.id).coerceAtLeast(1) }

    private fun evaluar(
        ajustes: List<AjusteCuota>,
        tasaMensual: Double,
        alcanza: Boolean,
    ): PlanCuotas {
        val total = ajustes.sumOf { it.deuda.saldo }

        val proyeccion = AmortizationEngine.proyectarPagoMinimo(
            saldo = total,
            tasaMensual = tasaMensual,
            compras = ajustes.map {
                CompraDiferida(
                    descripcion = it.deuda.descripcion,
                    valorCuota = it.cuotaMensual,
                    cuotasRestantes = it.cuotasPropuestas,
                )
            },
        )

        return PlanCuotas(
            ajustes = ajustes,
            cuotaMensual = ajustes.sumOf { it.cuotaMensual },
            interesTotal = proyeccion.interesTotal,
            meses = if (proyeccion.nuncaSeSalda) Int.MAX_VALUE else proyeccion.meses.size,
            alcanzaElPresupuesto = alcanza,
        )
    }
}
