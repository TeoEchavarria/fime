package com.fime.domain.simulador

/** Lo que hay que pagar en un mes de la proyección. */
data class MesProyectado(
    val numero: Int,
    /** Suma de las cuotas de capital de las obligaciones vivas. */
    val capital: Double,
    /** Interés del mes, con la tasa propia de cada obligación. */
    val interes: Double,
    /** Cuota de manejo y seguros: no bajan con la deuda. */
    val fijos: Double,
    /** Cuota del crédito de cuota fija, si sigue vivo. */
    val credito: Double,
    val saldoAlCierre: Double,
    val obligacionesVivas: Int,
    /** Capital abonado de más por encima de lo exigido, cuando hay presupuesto fijo. */
    val prepago: Double = 0.0,
) {
    val pago: Double get() = capital + interes + fijos + credito + prepago

    /** Lo que el banco exige este mes, sin contar el abono voluntario. */
    val exigido: Double get() = capital + interes + fijos + credito
}

/**
 * Resultado de proyectar un portafolio mes a mes.
 */
data class Proyeccion(
    val meses: List<MesProyectado>,
    val interesTotalRemanente: Double,
    val ingresoBase: Double?,
) {
    /** Cuántos meses faltan para no deber nada. */
    val mesesLibreDeDeuda: Int
        get() = meses.indexOfLast { it.capital > 0.005 || it.credito > 0.005 } + 1

    val pagoDelPrimerMes: Double get() = meses.firstOrNull()?.pago ?: 0.0

    val totalAPagar: Double get() = meses.sumOf { it.pago }

    /** Proporción del ingreso que se va en deuda cada mes. */
    fun cargaFinanciera(mes: MesProyectado): Double? =
        ingresoBase?.takeIf { it > 0 }?.let { mes.pago / it }

    /** El mes más apretado y cuánto pesa. */
    val picoDeCarga: Pair<Int, Double>?
        get() {
            val ingreso = ingresoBase?.takeIf { it > 0 } ?: return null
            val peor = meses.maxByOrNull { it.pago } ?: return null
            return peor.numero to (peor.pago / ingreso)
        }

    /** Meses en los que la carga supera un umbral. */
    fun mesesSobreUmbral(umbral: Double): List<Int> {
        val ingreso = ingresoBase?.takeIf { it > 0 } ?: return emptyList()
        return meses.filter { it.pago / ingreso > umbral }.map { it.numero }
    }
}

/**
 * Proyecta el portafolio mes a mes.
 *
 * Cada obligación aporta su cuota de capital y **su propio interés con su propia
 * tasa**. Aplicar una tasa única al saldo agregado introduce un error sistemático
 * cuando las compras se originaron en momentos distintos.
 *
 * La cuota de manejo se proyecta aparte de la deuda: es un gasto fijo mientras el
 * producto esté abierto, así que mezclarla con la deuda haría creer que
 * desaparece cuando se termina de pagar.
 */
object MotorProyeccion {

    /** Tope de seguridad: 30 años. */
    private const val MAX_MESES = 360

    /**
     * @param presupuestoMensual monto que el usuario se compromete a pagar cada
     *   mes. Lo que sobre después de cubrir lo exigido prepaga capital, y como las
     *   cuotas exigidas van bajando, el sobrante crece solo: es el efecto bola de
     *   nieve. En 0 se proyecta el plan tal como viene.
     */
    fun proyectar(
        snapshot: Snapshot,
        horizonte: Int = MAX_MESES,
        presupuestoMensual: Double = 0.0,
    ): Proyeccion {
        val restantes = snapshot.obligaciones.map { it.cuotasRestantes }.toMutableList()
        // Cortes que faltan para que cada deuda empiece a cobrarse. Una compra
        // posterior al corte vigente no entra en el mínimo de este mes.
        val gracia = snapshot.obligaciones.map { it.mesesDeGracia }.toMutableList()
        val creditos = snapshot.creditos.map { it.saldoCapital }.toMutableList()

        val meses = mutableListOf<MesProyectado>()
        var interesAcumulado = 0.0

        for (m in 1..minOf(horizonte, MAX_MESES)) {
            var capital = 0.0
            var interes = 0.0
            var vivas = 0

            snapshot.obligaciones.forEachIndexed { i, o ->
                val r = restantes[i]
                if (r <= 0) return@forEachIndexed
                // Se debe, pero todavía no se cobra: no aporta cuota este mes.
                if (gracia[i] > 0) return@forEachIndexed
                vivas++
                capital += o.cuotaCapital
                // El saldo del mes es lo que aún queda por amortizar.
                interes += o.tasaMensual * o.cuotaCapital * r
            }

            var capitalCredito = 0.0
            var interesCredito = 0.0
            var fijosCredito = 0.0

            snapshot.creditos.forEachIndexed { i, c ->
                val saldo = creditos[i]
                if (saldo <= 0.005) return@forEachIndexed

                val iMes = saldo * c.tasaMensual
                // Solo lo disponible ataca el capital: seguros y otros no.
                val amortiza = minOf((c.disponible - iMes).coerceAtLeast(0.0), saldo)

                capitalCredito += amortiza
                interesCredito += iMes
                fijosCredito += c.seguro + c.otrosConceptos
                creditos[i] = saldo - amortiza
            }

            // Cuenta lo que se debe, no lo que se cobra: si lo único que queda
            // está en gracia, el plan sigue vivo y el corte llega el mes que viene.
            val quedaAlgo = restantes.any { it > 0 } || creditos.any { it > 0.005 }
            if (!quedaAlgo) break

            // La cuota de manejo se cobra mientras el producto exista; los
            // seguros del crédito, mientras el crédito viva.
            val fijos = snapshot.cuotaManejo + fijosCredito
            val exigido = capital + interes + interesCredito + fijos + capitalCredito

            // El excedente del presupuesto prepaga capital y acorta el plan.
            val prepago = if (presupuestoMensual > exigido) {
                prepagar(snapshot, restantes, creditos, presupuestoMensual - exigido)
            } else {
                0.0
            }

            val saldoCierre = snapshot.obligaciones.mapIndexed { i, o ->
                // La que está en gracia no amortizó nada: cierra con todo su saldo.
                val tras = if (gracia[i] > 0) restantes[i] else restantes[i] - 1
                o.cuotaCapital * tras.coerceAtLeast(0)
            }.sum() + creditos.sum()

            meses += MesProyectado(
                numero = m,
                capital = capital,
                interes = interes + interesCredito,
                fijos = fijos,
                credito = capitalCredito,
                saldoAlCierre = saldoCierre,
                obligacionesVivas = vivas,
                prepago = prepago,
            )

            interesAcumulado += interes + interesCredito
            for (i in restantes.indices) {
                // Primero se consume la gracia; solo después empieza a amortizar.
                if (gracia[i] > 0) gracia[i]-- else if (restantes[i] > 0) restantes[i]--
            }
        }

        return Proyeccion(
            meses = meses,
            interesTotalRemanente = interesAcumulado,
            ingresoBase = snapshot.ingresoBase,
        )
    }

    /**
     * Reparte un abono voluntario y devuelve cuánto se pudo aplicar.
     *
     * El orden es por interés evitado por peso, `i·(r+1)/2`, no por tasa: una
     * deuda barata pero larga puede ahorrar más que una cara a punto de terminar.
     * Las compras a una cuota quedan fuera porque están al 0 %: prepagarlas no
     * ahorra un peso, solo mueve dinero de sitio.
     *
     * Se prepaga sobre las cuotas **futuras**: la de este mes ya se está pagando
     * aparte, y descontarla dos veces adelantaría el plan más de lo real.
     */
    private fun prepagar(
        snapshot: Snapshot,
        restantes: MutableList<Int>,
        creditos: MutableList<Double>,
        extra: Double,
    ): Double {
        var resto = extra

        val porAhorro = snapshot.obligaciones.indices
            .filter { restantes[it] > 1 && snapshot.obligaciones[it].generaIntereses }
            .sortedByDescending { snapshot.obligaciones[it].ahorroPorPeso }

        for (i in porAhorro) {
            if (resto <= 0.005) break
            val o = snapshot.obligaciones[i]
            val prepagable = o.cuotaCapital * (restantes[i] - 1)
            val aplica = minOf(resto, prepagable)
            // +1 por la cuota de este mes, que el ciclo descuenta al final.
            restantes[i] = Math.ceil((prepagable - aplica) / o.cuotaCapital).toInt() + 1
            resto -= aplica
        }

        for (i in creditos.indices.sortedByDescending { snapshot.creditos[it].tasaMensual }) {
            if (resto <= 0.005) break
            val aplica = minOf(resto, creditos[i])
            creditos[i] -= aplica
            resto -= aplica
        }

        return extra - resto
    }
}
