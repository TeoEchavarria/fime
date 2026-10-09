package com.fime.domain.simulador

import kotlin.math.ceil

/**
 * Lo que se le pide a un plan de pagos.
 *
 * El usuario no piensa en "abonos de más con estrategia de ahorro óptimo": piensa
 * en "quiero salir en dos años", "no quiero regalarle más de dos millones al
 * banco" o "necesito que me quede al menos la mitad del sueldo". Cada meta se
 * traduce a **una** cifra fija mensual, que es lo que sí se puede cumplir.
 */
sealed interface Meta {
    /** Pagar lo que el banco exija cada mes, sin poner nada de más. Es la referencia. */
    data object LoExigido : Meta

    /** Quedar libre en [meses] o antes. */
    data class SalirEn(val meses: Int) : Meta

    /** No pagar más de [tope] en intereses de aquí al final. */
    data class InteresMaximo(val tope: Double) : Meta

    /** Girar como mucho lo que deja libre la fracción [fraccionLibre] del [ingreso]. */
    data class DejarLibre(val ingreso: Double, val fraccionLibre: Double) : Meta
}

/**
 * Un plan concreto: cuánto girar cada mes y qué se obtiene con eso.
 *
 * @param cuotaFija lo que se gira cada mes; 0 significa "lo que exija el banco".
 *   Cuando lo exigido de un mes supera la cuota, ese mes se paga lo exigido: no
 *   pagarlo no es una opción del plan.
 * @param referencia pagar solo lo exigido, contra lo que se mide el ahorro.
 */
data class PlanDePago(
    val meta: Meta,
    val cuotaFija: Double,
    val proyeccion: Proyeccion,
    val referencia: Proyeccion,
) {
    val esLoExigido: Boolean get() = cuotaFija <= 0.0

    val meses: Int get() = proyeccion.mesesLibreDeDeuda
    val intereses: Double get() = proyeccion.interesTotalRemanente
    val totalAPagar: Double get() = proyeccion.totalAPagar

    val interesAhorrado: Double
        get() = (referencia.interesTotalRemanente - intereses).coerceAtLeast(0.0)

    val mesesGanados: Int
        get() = (referencia.mesesLibreDeDeuda - meses).coerceAtLeast(0)

    /**
     * Los meses en que el banco exige más que la cuota fija.
     *
     * Pasa al principio, cuando todavía corren las compras diferidas: un plan de
     * "$900 mil fijos" que en el segundo mes pide $1,5 millones tiene que decirlo,
     * o el usuario se encuentra el cobro sin haberlo previsto.
     */
    val mesesQueExigenMas: List<MesProyectado>
        get() = if (esLoExigido) emptyList()
        else proyeccion.meses.filter { it.exigido > cuotaFija + 0.5 }

    /** Lo más que se llega a girar en un mes con este plan. */
    val pagoMaximo: Double get() = proyeccion.meses.maxOfOrNull { it.pago } ?: 0.0
}

sealed interface ResultadoPlan {
    data class Ok(val plan: PlanDePago) : ResultadoPlan

    /** La meta no se puede cumplir con ningún monto. Se explica por qué. */
    data class Imposible(val motivo: String) : ResultadoPlan
}

/**
 * Arma planes de pago a partir de lo que ya se debe.
 *
 * Todo plan es una **cuota fija mensual** sobre el mismo [MotorProyeccion]: lo que
 * sobra después de cubrir lo exigido va a la deuda que más interés evita por
 * peso, que es el reparto óptimo para una cifra dada. Así, para cada meta basta
 * buscar la cuota más baja que la cumple; con ella el plan ya es el más barato.
 */
object PlanesDePago {

    /** Las cuotas se proponen redondas: nadie se compromete a $1.163.102. */
    private const val REDONDEO = 10_000.0

    /** Plazos que se proponen sin que el usuario pregunte nada. */
    val PLAZOS_SUGERIDOS = listOf(12, 24, 36)

    fun armar(snapshot: Snapshot, meta: Meta): ResultadoPlan {
        val referencia = MotorProyeccion.proyectar(snapshot)
        fun plan(cuota: Double) = PlanDePago(
            meta = meta,
            cuotaFija = cuota,
            proyeccion = if (cuota > 0.0) {
                MotorProyeccion.proyectar(snapshot, presupuestoMensual = cuota)
            } else {
                referencia
            },
            referencia = referencia,
        )

        return when (meta) {
            Meta.LoExigido -> ResultadoPlan.Ok(plan(0.0))

            is Meta.SalirEn -> {
                if (meta.meses <= 0) {
                    return ResultadoPlan.Imposible("Escribe en cuántos meses quieres salir.")
                }
                if (referencia.mesesLibreDeDeuda <= meta.meses) {
                    return ResultadoPlan.Ok(plan(0.0))
                }
                val cuota = cuotaMinima(snapshot, referencia) { it.mesesLibreDeDeuda <= meta.meses }
                    ?: return ResultadoPlan.Imposible(
                        "Ni pagando todo de una vez se sale en ${meta.meses} " +
                            (if (meta.meses == 1) "mes" else "meses") +
                            ": hay compras que el banco solo cobra en el corte siguiente."
                    )
                ResultadoPlan.Ok(plan(cuota))
            }

            is Meta.InteresMaximo -> {
                if (referencia.interesTotalRemanente <= meta.tope) {
                    return ResultadoPlan.Ok(plan(0.0))
                }
                val cuota = cuotaMinima(snapshot, referencia) {
                    it.interesTotalRemanente <= meta.tope
                } ?: return ResultadoPlan.Imposible(
                    "Ni pagando todo de una vez bajas de esa cifra: el interés de este " +
                        "mes ya está corriendo."
                )
                ResultadoPlan.Ok(plan(cuota))
            }

            is Meta.DejarLibre -> {
                val cuota = meta.ingreso * (1.0 - meta.fraccionLibre)
                if (meta.ingreso <= 0.0 || cuota <= 0.0) {
                    return ResultadoPlan.Imposible(
                        "Escribe tu ingreso mensual y qué parte quieres que te quede libre."
                    )
                }
                // Redondeado hacia abajo: el tope es lo que se puede gastar, y
                // pasarse unos pesos ya rompería lo que pidió el usuario.
                val redonda = (cuota / REDONDEO).toLong() * REDONDEO
                ResultadoPlan.Ok(plan(redonda.takeIf { it > 0.0 } ?: cuota))
            }
        }
    }

    /** Los planes que se ofrecen de entrada: salir en 1, 2 y 3 años, si acortan algo. */
    fun sugeridos(snapshot: Snapshot): List<PlanDePago> {
        val referencia = MotorProyeccion.proyectar(snapshot)
        return PLAZOS_SUGERIDOS
            .filter { it < referencia.mesesLibreDeDeuda }
            .mapNotNull { (armar(snapshot, Meta.SalirEn(it)) as? ResultadoPlan.Ok)?.plan }
            .filter { !it.esLoExigido }
    }

    /**
     * La cuota fija más baja con la que la proyección cumple [cumple].
     *
     * Plazo e intereses solo mejoran al subir la cuota, así que se busca por
     * bisección. El techo es pagarlo todo en el primer mes: si ni así se cumple,
     * no hay cuota que sirva.
     */
    private fun cuotaMinima(
        snapshot: Snapshot,
        referencia: Proyeccion,
        cumple: (Proyeccion) -> Boolean,
    ): Double? {
        fun con(cuota: Double) = MotorProyeccion.proyectar(snapshot, presupuestoMensual = cuota)

        val todo = snapshot.saldoUtilizado +
            snapshot.creditos.sumOf { it.saldoCapital } +
            referencia.pagoDelPrimerMes
        if (!cumple(con(todo))) return null

        var bajo = 0.0
        var alto = todo
        repeat(40) {
            val medio = (bajo + alto) / 2
            if (cumple(con(medio))) alto = medio else bajo = medio
        }

        val redonda = ceil(alto / REDONDEO) * REDONDEO
        return if (cumple(con(redonda))) redonda else alto
    }

    /**
     * A qué deudas va primero lo que se gire de más, en el orden del motor.
     *
     * Es la misma prioridad de [MotorProyeccion]: interés evitado por peso. Las
     * compras a una cuota no aparecen porque van al 0 %, y los créditos van al
     * final, por tasa.
     */
    fun ordenDeAtaque(snapshot: Snapshot): List<Obligacion> =
        snapshot.obligaciones
            .filter { it.cuotasRestantes > 1 && it.generaIntereses }
            .sortedByDescending { it.ahorroPorPeso }
}
