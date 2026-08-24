package com.fime.domain

import com.fime.data.db.entity.Statement
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A qué corte va cada movimiento.
 *
 * Es la diferencia entre pagar algo este mes o el otro, y en una tarjeta con
 * corte a mitad de mes la fecha de la compra por sí sola no lo dice.
 */
class PeriodoDeCorteTest {

    private val zona: ZoneId = ZoneId.systemDefault()

    private fun epoch(fecha: LocalDate, hora: Int = 12): Long =
        LocalDateTime.of(fecha, java.time.LocalTime.of(hora, 0))
            .atZone(zona).toInstant().toEpochMilli()

    /** El corte real de la Gold: cierra el 17 de agosto, se paga el 2 de septiembre. */
    private val ancla = Statement(
        instrumentoId = 1L,
        periodoInicio = epoch(LocalDate.of(2026, 7, 15)),
        periodoFin = epoch(LocalDate.of(2026, 8, 17)),
        pagarAntesDe = epoch(LocalDate.of(2026, 9, 2)),
        pagoMinimo = 1_403_762.0,
        pagoTotal = 4_910_662.0,
    )

    @Test
    fun `una compra anterior al corte entra en ese mismo corte`() {
        val periodo = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 8, 11)), ancla, zona)

        assertEquals(LocalDate.of(2026, 8, 17), periodo.corte)
        assertEquals(LocalDate.of(2026, 9, 2), periodo.pagarAntesDe)
    }

    /** El día del corte todavía cuenta: el banco factura hasta esa fecha inclusive. */
    @Test
    fun `una compra el dia del corte entra en ese corte`() {
        val periodo = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 8, 17)), ancla, zona)

        assertEquals(LocalDate.of(2026, 8, 17), periodo.corte)
    }

    /**
     * Dos días después ya es otro mes de pago. Es justo el caso que confunde:
     * el 16 y el 19 de agosto se ven igual de "de agosto" y se pagan con un mes
     * de diferencia.
     */
    @Test
    fun `una compra posterior al corte se va al siguiente`() {
        val periodo = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 8, 19)), ancla, zona)

        assertEquals(LocalDate.of(2026, 9, 17), periodo.corte)
        assertEquals(LocalDate.of(2026, 10, 2), periodo.pagarAntesDe)
    }

    @Test
    fun `varios meses adelante avanza el ciclo completo`() {
        val periodo = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 11, 20)), ancla, zona)

        assertEquals(LocalDate.of(2026, 12, 17), periodo.corte)
        assertEquals(LocalDate.of(2027, 1, 2), periodo.pagarAntesDe)
    }

    /** Un movimiento anterior al extracto pertenece a un corte ya pasado. */
    @Test
    fun `hacia atras retrocede el ciclo`() {
        val periodo = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 7, 3)), ancla, zona)

        assertEquals(LocalDate.of(2026, 7, 17), periodo.corte)
    }

    @Test
    fun `sin extracto solo se puede afirmar el mes`() {
        val periodo = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 8, 19)), null, zona)

        assertEquals(YearMonth.of(2026, 8), periodo.mes)
        assertNull(periodo.corte)
        assertNull(periodo.pagarAntesDe)
    }

    @Test
    fun `la descripcion nombra corte y fecha de pago`() {
        val texto = PeriodoDeCorte.de(epoch(LocalDate.of(2026, 8, 19)), ancla, zona).descripcion

        assertEquals(
            "Entra al corte del 17 de septiembre · se paga antes del 2 de octubre",
            texto,
        )
    }
}
