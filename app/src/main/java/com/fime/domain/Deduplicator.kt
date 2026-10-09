package com.fime.domain

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToLong

/**
 * Genera la huella que identifica a un movimiento sin importar por dónde entró.
 *
 * Un mismo gasto llega dos veces: primero por SMS (en el momento) y después en el
 * extracto (al cierre del mes). Sin esta huella la deuda se contaría doble.
 *
 * Estrategia, de más a menos confiable:
 *  1. **Referencia del banco** (autorización o `refMov`) — única por transacción.
 *  2. **Día + valor + ordinal** — el SMS trae hora exacta y el extracto solo la
 *     fecha, así que se compara por día. El **ordinal** distingue transacciones
 *     legítimamente iguales.
 *
 * El ordinal no es un detalle menor: sin él, dos transferencias a Nequi de $6.000
 * el mismo día colapsaban en una y la segunda se perdía. En el extracto de julio
 * eso borró 4 movimientos y $86.000 del saldo, sin ningún aviso.
 *
 * El comercio deliberadamente NO entra en la huella: el SMS dice `NOVAVENTA` y el
 * extracto `NOVAVENTA MEDELLIN COD`, así que incluirlo rompería el match.
 */
object Deduplicator {

    private val FORMATO_DIA = DateTimeFormatter.ofPattern("yyyyMMdd")

    private val zona: ZoneId = ZoneId.systemDefault()

    /** Separador entre la base y el ordinal. También delimita el prefijo al contar. */
    const val SEPARADOR_ORDINAL = "|n"

    /**
     * @param ordinal cuántas transacciones idénticas ya existen antes que esta.
     *   Solo se usa cuando no hay referencia del banco.
     */
    fun huella(
        instrumentoId: Long,
        fechaHora: Long,
        valor: Double,
        numeroAutorizacion: String? = null,
        esEntrada: Boolean = false,
        ordinal: Int = 0,
    ): String {
        val base = base(instrumentoId, fechaHora, valor, numeroAutorizacion, esEntrada)

        // Con referencia del banco no hace falta ordinal: ya es única.
        return if (tieneReferencia(numeroAutorizacion)) base
        else "$base$SEPARADOR_ORDINAL$ordinal"
    }

    /**
     * La parte estable de la huella, sin ordinal.
     *
     * Sirve para contar cuántos movimientos equivalentes ya están guardados.
     */
    fun base(
        instrumentoId: Long,
        fechaHora: Long,
        valor: Double,
        numeroAutorizacion: String? = null,
        esEntrada: Boolean = false,
    ): String {
        val autorizacion = numeroAutorizacion?.trim()
            ?.takeIf { it.isNotEmpty() && it != "000000" }

        // El valor se redondea a pesos: el SMS y el extracto pueden diferir en centavos.
        val valorEnPesos = valor.roundToLong()

        return if (autorizacion != null) {
            "i$instrumentoId|a$autorizacion|v$valorEnPesos"
        } else {
            val dia = Instant.ofEpochMilli(fechaHora)
                .atZone(zona)
                .toLocalDate()
                .format(FORMATO_DIA)
            // El signo distingue una entrada de una salida del mismo monto el
            // mismo día, que son movimientos distintos.
            val signo = if (esEntrada) "e" else "s"
            "i$instrumentoId|d$dia|$signo|v$valorEnPesos"
        }
    }

    /** Dos SMS iguales dentro de esta ventana, hacia la misma contraparte, son uno solo. */
    private const val VENTANA_REPETIDO_MS = 10L * 60 * 1000

    /**
     * ¿Este SMS es un movimiento nuevo o el aviso de uno que ya se guardó?
     *
     * [equivalentes] son los ya guardados del mismo producto con el mismo día,
     * signo y valor. Que haya uno no basta para descartar el SMS: dos
     * transferencias de $11.000 a cuentas distintas el mismo día son dos.
     *
     *  - El mismo texto otra vez es siempre un repetido (reprocesar la bandeja).
     *  - El mismo destino a los pocos minutos también: el banco a veces avisa dos veces.
     *  - Lo que el extracto o lo anotado a mano ya registró no vuelve a entrar por
     *    SMS. Se compara contra los SMS guardados: si ya hay tantos o más
     *    registros de otra fuente que SMS, el aviso corresponde a uno de ellos.
     */
    fun admiteSms(nuevo: Movimiento, equivalentes: List<Movimiento>): Boolean {
        if (equivalentes.isEmpty()) return true

        val cuerpo = nuevo.rawSms
        if (cuerpo != null && equivalentes.any { it.rawSms == cuerpo }) return false

        val porSms = equivalentes.filter { it.fuente == FuenteMovimiento.SMS }
        val repetido = porSms.any {
            it.contraparte.equals(nuevo.contraparte, ignoreCase = true) &&
                kotlin.math.abs(it.fechaHora - nuevo.fechaHora) < VENTANA_REPETIDO_MS
        }
        if (repetido) return false

        return porSms.size > equivalentes.size - porSms.size
    }

    fun tieneReferencia(numeroAutorizacion: String?): Boolean =
        numeroAutorizacion?.trim()?.let { it.isNotEmpty() && it != "000000" } == true

    /**
     * Prefijo para contar los ya guardados con la misma base.
     *
     * Lleva el separador a propósito: sin él, la base `…v15000` también contaría
     * los `…v150000`.
     */
    fun prefijoDeConteo(base: String): String = "$base$SEPARADOR_ORDINAL"
}
