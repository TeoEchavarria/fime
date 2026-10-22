package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Periodicidad
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Un tramo de calendario, con ambos extremos incluidos. */
data class PeriodoDeBolsillo(val desde: LocalDate, val hasta: LocalDate) {

    operator fun contains(dia: LocalDate): Boolean = dia >= desde && dia <= hasta

    /** Primer instante del periodo, en epoch millis. */
    fun desdeMillis(zona: ZoneId): Long = desde.atStartOfDay(zona).toInstant().toEpochMilli()

    /** Primer instante **posterior** al periodo: el límite superior es exclusivo. */
    fun hastaMillisExclusivo(zona: ZoneId): Long =
        hasta.plusDays(1).atStartOfDay(zona).toInstant().toEpochMilli()

    /**
     * Cómo se nombra al leerlo. El mes calendario va como «octubre 2026» y el
     * resto como rango, porque «octubre» a secas sería mentira para un periodo
     * que arranca el 25.
     */
    fun etiqueta(): String =
        if (desde.dayOfMonth == 1 && hasta == desde.plusMonths(1).minusDays(1)) {
            desde.format(MES_Y_ANO).replaceFirstChar { it.uppercase() }
        } else {
            "${desde.format(DIA_Y_MES)} – ${hasta.format(DIA_Y_MES)}"
        }

    private companion object {
        val ES = Locale.forLanguageTag("es-CO")
        val MES_Y_ANO: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", ES)
        val DIA_Y_MES: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", ES)
    }
}

object Periodos {

    /**
     * El periodo del [bolsillo] que contiene a [referencia], o el que quedó
     * [atras] periodos antes (0 es el vigente).
     */
    fun de(bolsillo: Bolsillo, referencia: LocalDate, atras: Int = 0): PeriodoDeBolsillo {
        require(atras >= 0) { "atras no puede ser negativo: $atras" }
        return when (bolsillo.periodicidad) {
            Periodicidad.MENSUAL -> mensual(bolsillo.diaInicio, referencia, atras)
            Periodicidad.QUINCENAL -> quincenal(referencia, atras)
            Periodicidad.SEMANAL -> semanal(referencia, atras)
        }
    }

    private fun mensual(diaInicio: Int, referencia: LocalDate, atras: Int): PeriodoDeBolsillo {
        val dia = diaInicio.coerceIn(1, Bolsillo.DIA_INICIO_MAXIMO)
        val inicioVigente = if (referencia.dayOfMonth >= dia) {
            referencia.withDayOfMonth(dia)
        } else {
            referencia.minusMonths(1).withDayOfMonth(dia)
        }
        val desde = inicioVigente.minusMonths(atras.toLong())
        return PeriodoDeBolsillo(desde, desde.plusMonths(1).minusDays(1))
    }

    /** Mitades de mes numeradas de corrido, para poder restar sin cruzar años a mano. */
    private fun quincenal(referencia: LocalDate, atras: Int): PeriodoDeBolsillo {
        val indice = referencia.year * 24 + (referencia.monthValue - 1) * 2 +
            (if (referencia.dayOfMonth <= 15) 0 else 1) - atras
        val anio = Math.floorDiv(indice, 24)
        val mes = Math.floorMod(indice, 24) / 2 + 1
        val primeraMitad = Math.floorMod(indice, 2) == 0
        val primero = LocalDate.of(anio, mes, 1)
        return if (primeraMitad) {
            PeriodoDeBolsillo(primero, primero.withDayOfMonth(15))
        } else {
            PeriodoDeBolsillo(primero.withDayOfMonth(16), primero.with(TemporalAdjusters.lastDayOfMonth()))
        }
    }

    private fun semanal(referencia: LocalDate, atras: Int): PeriodoDeBolsillo {
        val lunes = referencia.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .minusWeeks(atras.toLong())
        return PeriodoDeBolsillo(lunes, lunes.plusDays(6))
    }
}
