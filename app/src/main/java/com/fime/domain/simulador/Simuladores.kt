package com.fime.domain.simulador

import kotlin.math.ceil

/**
 * Diferencias entre el escenario y la situación actual.
 *
 * Ningún resultado se muestra en absoluto: siempre contra la base. Un "vas a
 * pagar $12 millones de interés" no dice nada; un "pagas $800.000 más" sí.
 */
data class Comparacion(
    val base: Proyeccion,
    val escenario: Proyeccion,
) {
    val deltaInteres: Double
        get() = escenario.interesTotalRemanente - base.interesTotalRemanente

    val deltaPrimerPago: Double
        get() = escenario.pagoDelPrimerMes - base.pagoDelPrimerMes

    /** Meses que se adelanta (negativo) o se aplaza (positivo) la libertad. */
    val deltaMeses: Int
        get() = escenario.mesesLibreDeDeuda - base.mesesLibreDeDeuda

    val deltaTotal: Double get() = escenario.totalAPagar - base.totalAPagar

    /** Si el mes más apretado cambia de lugar, hay que decirlo. */
    val picoSeMueve: Boolean
        get() = base.picoDeCarga?.first != escenario.picoDeCarga?.first

    val picoBase: Pair<Int, Double>? get() = base.picoDeCarga
    val picoEscenario: Pair<Int, Double>? get() = escenario.picoDeCarga
}

/** Por qué un escenario no se puede simular. */
sealed interface Infactible {
    data class SinCupo(val maximoViable: Double) : Infactible
    data class SobreCarga(val carga: Double) : Infactible
    data object SinLiquidez : Infactible
    data object CuotaNoCubreInteres : Infactible

    /** El monto propuesto no llega ni a lo que el banco ya está cobrando. */
    data class PorDebajoDeLaCuota(val cuotaActual: Double) : Infactible
}

/** Resultado de un simulador: o compara, o explica por qué no puede. */
sealed interface ResultadoSimulacion {
    data class Ok(
        val comparacion: Comparacion,
        val notas: List<String> = emptyList(),
    ) : ResultadoSimulacion

    data class NoSePuede(val motivo: Infactible, val explicacion: String) : ResultadoSimulacion
}

// --------------------------------------------------------------------------
// Simulador 1 — Añadir un monto
// --------------------------------------------------------------------------

/**
 * ¿Qué pasa si tomo una deuda nueva de X a k cuotas?
 */
object SimuladorAnadir {

    /**
     * @param tasaMensual la **vigente hoy** del producto, no el promedio del
     *   portafolio ni la de una compra vieja. A una cuota la tasa es 0.
     */
    fun simular(
        snapshot: Snapshot,
        monto: Double,
        cuotas: Int,
        tasaMensual: Double,
    ): ResultadoSimulacion {
        if (monto <= 0 || cuotas <= 0) {
            return ResultadoSimulacion.NoSePuede(
                Infactible.SinLiquidez,
                "El monto y el número de cuotas deben ser mayores que cero",
            )
        }

        snapshot.cupoDisponible?.let { disponible ->
            if (monto > disponible) {
                return ResultadoSimulacion.NoSePuede(
                    Infactible.SinCupo(disponible),
                    "No te alcanza el cupo: lo máximo sería ${disponible.toLong()}",
                )
            }
        }

        // Una compra a una sola cuota va al 0 %.
        val tasa = if (cuotas == 1) 0.0 else tasaMensual

        val nueva = Obligacion(
            id = -1L,
            descripcion = "Compra simulada",
            valorOriginal = monto,
            cuotaCapital = monto / cuotas,
            cuotasRestantes = cuotas,
            tasaMensual = tasa,
        )

        val base = MotorProyeccion.proyectar(snapshot)
        val escenario = MotorProyeccion.proyectar(
            snapshot.copy(obligaciones = snapshot.obligaciones + nueva)
        )

        val notas = buildList {
            if (tasa > 0) {
                // i·(k+1)/2 es el costo real de diferir, y crece con el plazo.
                val costoPorcentual = tasa * (cuotas + 1) / 2.0
                add(
                    "Diferir a $cuotas cuotas cuesta %.1f %% del monto en intereses"
                        .format(costoPorcentual * 100)
                )
            } else {
                add("A una cuota no genera intereses")
            }

            val comparacion = Comparacion(base, escenario)
            if (comparacion.deltaMeses > 0) {
                add("Aplaza ${comparacion.deltaMeses} meses la fecha en que quedas libre")
            }
        }

        return ResultadoSimulacion.Ok(Comparacion(base, escenario), notas)
    }

    /**
     * Cuánto es lo máximo que se puede tomar sin pasar de un umbral de carga.
     *
     * Se busca por bisección y no con fórmula cerrada porque el pico de carga
     * depende de en qué mes caiga el nuevo compromiso frente a los existentes.
     */
    fun capacidadMaxima(
        snapshot: Snapshot,
        cuotas: Int,
        tasaMensual: Double,
        umbralCarga: Double,
    ): Double {
        val ingreso = snapshot.ingresoBase?.takeIf { it > 0 } ?: return 0.0
        var bajo = 0.0
        var alto = snapshot.cupoDisponible ?: (ingreso * cuotas)

        repeat(40) {
            val medio = (bajo + alto) / 2
            val r = simular(snapshot, medio, cuotas, tasaMensual)
            val viable = r is ResultadoSimulacion.Ok &&
                (r.comparacion.escenario.picoDeCarga?.second ?: 0.0) <= umbralCarga
            if (viable) bajo = medio else alto = medio
        }
        return bajo
    }
}

// --------------------------------------------------------------------------
// Simulador 2 — Abonar un monto
// --------------------------------------------------------------------------

/** Cómo se decide a qué deuda va el abono. */
enum class Estrategia(val etiqueta: String, val explicacion: String) {
    AHORRO_OPTIMO(
        "Ahorro óptimo",
        "Ordena por interés evitado por peso abonado: i · (r+1) / 2",
    ),
    AVALANCHA("Avalancha", "La tasa más alta primero"),
    BOLA_DE_NIEVE("Bola de nieve", "El saldo más pequeño primero, para cerrar deudas"),
    ALIVIO_DE_CAJA("Alivio de caja", "La cuota más alta primero, para liberar flujo"),
}

/** Qué se hace con un abono parcial. */
enum class ModoAbono(val etiqueta: String) {
    /** Mantiene la cuota y recorta meses. Elimina también seguros y cuota de manejo. */
    REDUCIR_PLAZO("Reducir plazo"),

    /** Mantiene los meses y baja la cuota. Los cargos fijos siguen todo el plazo. */
    REDUCIR_CUOTA("Reducir cuota"),
}

/**
 * ¿Qué pasa si abono X extraordinario y a qué deuda lo mando?
 */
object SimuladorAbono {

    fun simular(
        snapshot: Snapshot,
        monto: Double,
        estrategia: Estrategia = Estrategia.AHORRO_OPTIMO,
        modo: ModoAbono = ModoAbono.REDUCIR_PLAZO,
        pisoLiquidez: Double = 0.0,
    ): ResultadoSimulacion {
        val base = MotorProyeccion.proyectar(snapshot)

        // Un abono extraordinario no puede comerse el mínimo del mes ni el fondo
        // de emergencia.
        val disponible = monto - pisoLiquidez
        if (disponible <= 0) {
            return ResultadoSimulacion.NoSePuede(
                Infactible.SinLiquidez,
                "Después de dejar el fondo de emergencia no queda nada para abonar",
            )
        }

        // Las obligaciones al 0 % nunca se prepagan: no ahorran un peso.
        val candidatas = snapshot.obligaciones.filter { it.generaIntereses }
        val sinInteres = snapshot.obligaciones.count { !it.generaIntereses }

        val cola = ordenar(candidatas, estrategia)
        val resultado = aplicar(cola, disponible, modo)

        val intactas = snapshot.obligaciones.filterNot { o -> candidatas.any { it.id == o.id } }
        val escenario = MotorProyeccion.proyectar(
            snapshot.copy(obligaciones = intactas + resultado.obligaciones)
        )

        val notas = buildList {
            if (resultado.canceladas.isNotEmpty()) {
                add("Cancelas por completo: ${resultado.canceladas.joinToString(", ")}")
                add("Liberas ${resultado.alivioMensual.toLong()} al mes de forma permanente")
            }
            if (sinInteres > 0) {
                add("$sinInteres compras a una cuota quedan fuera: al 0 % prepagarlas no ahorra nada")
            }
            if (modo == ModoAbono.REDUCIR_CUOTA) {
                add("Reducir plazo ahorraría más: elimina meses completos de cuota de manejo y seguros")
            }
            if (resultado.sobrante > 1.0) {
                add("Sobran ${resultado.sobrante.toLong()}: alcanza para todas las deudas con interés")
            }
        }

        return ResultadoSimulacion.Ok(Comparacion(base, escenario), notas)
    }

    private fun ordenar(obligaciones: List<Obligacion>, estrategia: Estrategia) =
        when (estrategia) {
            // El criterio correcto no es la tasa sola: una deuda barata pero larga
            // puede ahorrar más por peso que una cara a punto de terminar.
            Estrategia.AHORRO_OPTIMO -> obligaciones.sortedByDescending { it.ahorroPorPeso }
            Estrategia.AVALANCHA -> obligaciones.sortedByDescending { it.tasaMensual }
            Estrategia.BOLA_DE_NIEVE -> obligaciones.sortedBy { it.saldoPendiente }
            Estrategia.ALIVIO_DE_CAJA -> obligaciones.sortedByDescending { it.cuotaCapital }
        }

    private data class Aplicacion(
        val obligaciones: List<Obligacion>,
        val canceladas: List<String>,
        val alivioMensual: Double,
        val sobrante: Double,
    )

    private fun aplicar(cola: List<Obligacion>, monto: Double, modo: ModoAbono): Aplicacion {
        var resto = monto
        val resultantes = mutableListOf<Obligacion>()
        val canceladas = mutableListOf<String>()
        var alivio = 0.0

        for (o in cola) {
            when {
                resto <= 0.0 -> resultantes += o

                resto >= o.saldoPendiente -> {
                    // Cancelación total: desaparece y libera su cuota.
                    resto -= o.saldoPendiente
                    canceladas += o.descripcion
                    alivio += o.cuotaCapital
                }

                else -> {
                    val nuevoSaldo = o.saldoPendiente - resto
                    resultantes += when (modo) {
                        ModoAbono.REDUCIR_PLAZO -> o.copy(
                            cuotasRestantes = ceil(nuevoSaldo / o.cuotaCapital).toInt(),
                        )
                        ModoAbono.REDUCIR_CUOTA -> o.copy(
                            cuotaCapital = nuevoSaldo / o.cuotasRestantes,
                        )
                    }
                    resto = 0.0
                }
            }
        }

        return Aplicacion(resultantes, canceladas, alivio, resto)
    }
}

// --------------------------------------------------------------------------
// Simulador 3 — Sostener un pago mensual
// --------------------------------------------------------------------------

/**
 * ¿Qué pasa si todos los meses pago **al menos** $X?
 *
 * Es distinto de abonar una vez: aquí el compromiso se repite, y cuando una
 * deuda se acaba su cuota no vuelve al bolsillo sino a la siguiente deuda. Ese
 * efecto acumulado es lo que recorta años, y no se ve simulando un abono suelto.
 */
object SimuladorSostener {

    fun simular(snapshot: Snapshot, montoMensual: Double): ResultadoSimulacion {
        val base = MotorProyeccion.proyectar(snapshot)
        val exigidoHoy = base.pagoDelPrimerMes

        if (base.meses.isEmpty()) {
            return ResultadoSimulacion.NoSePuede(
                Infactible.SinLiquidez,
                "No hay deudas que proyectar",
            )
        }

        // Por debajo de la cuota no hay escenario: al banco no se le paga menos
        // del mínimo, así que decir "no cambia nada" sería engañoso.
        if (montoMensual <= exigidoHoy + 1.0) {
            return ResultadoSimulacion.NoSePuede(
                Infactible.PorDebajoDeLaCuota(exigidoHoy),
                "El próximo mes ya tienes que pagar ${exigidoHoy.toLong()}. " +
                    "Escribe algo por encima de esa cifra para ver cuánto se acorta el plan.",
            )
        }

        val escenario = MotorProyeccion.proyectar(
            snapshot = snapshot,
            presupuestoMensual = montoMensual,
        )
        val comparacion = Comparacion(base, escenario)
        val extra = montoMensual - exigidoHoy

        val notas = buildList {
            val adelanto = -comparacion.deltaMeses
            if (adelanto > 0) {
                add(
                    "Son ${extra.toLong()} más al mes sobre lo exigido, y quedas libre " +
                        "$adelanto meses antes"
                )
                add(
                    "Cuando una deuda se acaba, su cuota no se libera: entra completa a la " +
                        "siguiente. Por eso el plan se acorta más de lo que parece."
                )
            } else {
                add("Con ese monto el plan no se acorta: el excedente no alcanza a cancelar cuotas")
            }

            val alCeroPorCiento = snapshot.obligaciones.count { !it.generaIntereses }
            if (alCeroPorCiento > 0) {
                add(
                    "$alCeroPorCiento compras a una cuota quedan fuera del abono: al 0 % " +
                        "adelantarlas no ahorra nada"
                )
            }
        }

        return ResultadoSimulacion.Ok(comparacion, notas)
    }

    /**
     * Cuánto habría que pagar cada mes para quedar libre en un plazo dado.
     *
     * Por bisección: el reparto del excedente cambia de deuda a medida que unas
     * se cancelan, así que no hay fórmula cerrada.
     *
     * @return null si ni pagándolo todo de una se llega a ese plazo.
     */
    fun montoParaSaldarEn(snapshot: Snapshot, meses: Int): Double? {
        if (meses <= 0) return null

        val base = MotorProyeccion.proyectar(snapshot)
        if (base.meses.isEmpty()) return null
        if (base.mesesLibreDeDeuda <= meses) return base.pagoDelPrimerMes

        var bajo = base.pagoDelPrimerMes
        var alto = snapshot.saldoUtilizado +
            snapshot.creditos.sumOf { it.saldoCapital } +
            base.pagoDelPrimerMes

        if (MotorProyeccion.proyectar(snapshot, presupuestoMensual = alto).mesesLibreDeDeuda > meses) {
            return null
        }

        repeat(40) {
            val medio = (bajo + alto) / 2
            if (MotorProyeccion.proyectar(snapshot, presupuestoMensual = medio)
                    .mesesLibreDeDeuda <= meses
            ) {
                alto = medio
            } else {
                bajo = medio
            }
        }
        return alto
    }
}

// --------------------------------------------------------------------------
// Simulador 4 — Cambiar el número de cuotas
// --------------------------------------------------------------------------

/**
 * ¿Qué pasa si redifiero esta deuda a más o menos cuotas?
 */
object SimuladorRediferir {

    /**
     * @param tasaNueva la **vigente hoy**, no la del origen. Reprogramar re-precia
     *   la obligación, y suponer que conserva su tasa vieja subestima el costo.
     */
    fun simular(
        snapshot: Snapshot,
        obligacionId: Long,
        nuevoPlazo: Int,
        tasaNueva: Double,
        costoReprogramacion: Double = 0.0,
    ): ResultadoSimulacion {
        val original = snapshot.obligaciones.firstOrNull { it.id == obligacionId }
            ?: return ResultadoSimulacion.NoSePuede(
                Infactible.SinLiquidez,
                "No se encontró esa deuda",
            )

        if (nuevoPlazo <= 0) {
            return ResultadoSimulacion.NoSePuede(
                Infactible.SinLiquidez,
                "El plazo debe ser al menos de un mes",
            )
        }

        val saldo = original.saldoPendiente
        val rediferida = original.copy(
            cuotaCapital = saldo / nuevoPlazo,
            cuotasRestantes = nuevoPlazo,
            tasaMensual = tasaNueva,
        )

        val base = MotorProyeccion.proyectar(snapshot)
        val escenario = MotorProyeccion.proyectar(
            snapshot.copy(
                obligaciones = snapshot.obligaciones.map {
                    if (it.id == obligacionId) rediferida else it
                }
            )
        )

        val deltaInteres = rediferida.interesRemanente - original.interesRemanente + costoReprogramacion
        val deltaCuota = saldo * (1.0 / nuevoPlazo - 1.0 / original.cuotasRestantes)

        val notas = buildList {
            if (tasaNueva > original.tasaMensual) {
                // Esto va primero: es lo que el usuario no ve si solo mira la cuota.
                add(
                    "Te re-precian del %.4f %% al %.4f %% mensual"
                        .format(original.tasaMensual * 100, tasaNueva * 100)
                )
            }

            if (deltaCuota < 0 && deltaInteres > 0) {
                val alivio = -deltaCuota
                val costoPorPeso = deltaInteres / alivio
                add(
                    "Por cada peso que te alivias al mes, pagas %.2f de interés extra"
                        .format(costoPorPeso)
                )
            }

            if (deltaInteres > 0) {
                add("Pagarás ${deltaInteres.toLong()} más de intereses")
            } else if (deltaInteres < 0) {
                add("Ahorras ${(-deltaInteres).toLong()} de intereses")
            }
        }

        return ResultadoSimulacion.Ok(Comparacion(base, escenario), notas)
    }

    /**
     * Plazo mínimo para que la cuota de una obligación no pase de un objetivo.
     *
     *     r' ≥ S / (P − i·S)
     *
     * @return null si el pago objetivo no cubre ni el interés del mes.
     */
    fun plazoParaCuota(saldo: Double, tasaMensual: Double, cuotaObjetivo: Double): Int? {
        val interes = tasaMensual * saldo
        if (cuotaObjetivo <= interes) return null
        return ceil(saldo / (cuotaObjetivo - interes)).toInt()
    }
}
