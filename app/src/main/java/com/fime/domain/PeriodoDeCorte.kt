package com.fime.domain

import com.fime.data.db.entity.Statement
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A qué corte va a parar un movimiento, y cuándo hay que pagarlo.
 *
 * En una tarjeta la fecha de la compra no dice casi nada: lo que importa es en
 * qué corte cae, porque de eso depende si se paga este mes o el otro. Una compra
 * del 18 de agosto y una del 16 están a dos días una de otra y se pagan con un
 * mes de diferencia si el corte es el 17.
 */
data class PeriodoImputado(
    val mes: YearMonth,
    /** Corte que va a facturar el movimiento. Null en cuentas: no tienen corte. */
    val corte: LocalDate? = null,
    /** Fecha límite de pago de ese corte. */
    val pagarAntesDe: LocalDate? = null,
) {
    private val formatoCorto = DateTimeFormatter.ofPattern("d 'de' MMMM", Locale.forLanguageTag("es-CO"))
    private val formatoMes = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale.forLanguageTag("es-CO"))

    /**
     * Cómo se le cuenta al usuario, en una línea.
     *
     * Sin corte conocido dice el mes y nada más: inventar una fecha de pago que
     * no se sabe sería peor que no decirla.
     */
    val descripcion: String
        get() = when {
            corte != null && pagarAntesDe != null ->
                "Entra al corte del ${corte.format(formatoCorto)} · " +
                    "se paga antes del ${pagarAntesDe.format(formatoCorto)}"

            corte != null -> "Entra al corte del ${corte.format(formatoCorto)}"

            else -> "Queda en ${mes.atDay(1).format(formatoMes)}"
        }
}

object PeriodoDeCorte {

    /** Tope de seguridad al avanzar cortes desde un extracto viejo. */
    private const val MAX_CORTES = 60

    /**
     * @param ancla el último extracto del producto. Sin él solo se puede decir
     *   el mes: el ciclo de corte no se puede adivinar de la nada.
     */
    fun de(
        fechaHora: Long,
        ancla: Statement?,
        zona: ZoneId = ZoneId.systemDefault(),
    ): PeriodoImputado {
        val fecha = Instant.ofEpochMilli(fechaHora).atZone(zona).toLocalDate()
        val mes = YearMonth.from(fecha)

        if (ancla == null) return PeriodoImputado(mes)

        val corteAncla = Instant.ofEpochMilli(ancla.periodoFin).atZone(zona).toLocalDate()
        val pagoAncla = Instant.ofEpochMilli(ancla.pagarAntesDe).atZone(zona).toLocalDate()

        // El ciclo se repite cada mes en el mismo día. Se avanza —o se retrocede,
        // si el movimiento es anterior al extracto— hasta el primer corte que
        // pueda facturarlo, que es el primero que cae en su fecha o después.
        var saltos = 0L
        var corte = corteAncla
        while (corte.isBefore(fecha) && saltos < MAX_CORTES) {
            saltos++
            corte = corteAncla.plusMonths(saltos)
        }
        while (corte.minusMonths(1) >= fecha && -saltos < MAX_CORTES) {
            saltos--
            corte = corteAncla.plusMonths(saltos)
        }

        // La fecha límite se mueve los mismos meses que el corte: el banco las
        // mantiene a la misma distancia una de otra.
        val pago = pagoAncla.plusMonths(saltos).takeIf { ancla.pagarAntesDe > 0L }

        return PeriodoImputado(mes = YearMonth.from(corte), corte = corte, pagarAntesDe = pago)
    }
}
