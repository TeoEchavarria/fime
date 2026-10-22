package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Periodicidad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PeriodosTest {

    private fun mensual(dia: Int = 1) = Bolsillo(nombre = "m", tope = 1.0, diaInicio = dia)

    @Test
    fun `el mes calendario va del 1 al ultimo dia`() {
        val p = Periodos.de(mensual(), LocalDate.of(2026, 10, 25))
        assertEquals(LocalDate.of(2026, 10, 1), p.desde)
        assertEquals(LocalDate.of(2026, 10, 31), p.hasta)
        assertEquals("Octubre 2026", p.etiqueta())
    }

    @Test
    fun `un periodo que arranca el 25 antes del 25 sigue en el del mes anterior`() {
        val p = Periodos.de(mensual(25), LocalDate.of(2026, 10, 10))
        assertEquals(LocalDate.of(2026, 9, 25), p.desde)
        assertEquals(LocalDate.of(2026, 10, 24), p.hasta)
    }

    @Test
    fun `el dia de inicio se limita a 28 para que exista en febrero`() {
        val p = Periodos.de(mensual(31), LocalDate.of(2026, 3, 5))
        assertEquals(LocalDate.of(2026, 2, 28), p.desde)
        assertEquals(LocalDate.of(2026, 3, 27), p.hasta)
    }

    @Test
    fun `atras cruza el cambio de año`() {
        val p = Periodos.de(mensual(), LocalDate.of(2026, 2, 10), atras = 3)
        assertEquals(LocalDate.of(2025, 11, 1), p.desde)
        assertEquals(LocalDate.of(2025, 11, 30), p.hasta)
    }

    @Test
    fun `quincenal reparte el mes en dos mitades`() {
        val b = Bolsillo(nombre = "q", tope = 1.0, periodicidad = Periodicidad.QUINCENAL)
        val primera = Periodos.de(b, LocalDate.of(2026, 10, 15))
        val segunda = Periodos.de(b, LocalDate.of(2026, 10, 16))
        assertEquals(LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 15), primera.desde to primera.hasta)
        assertEquals(LocalDate.of(2026, 10, 16) to LocalDate.of(2026, 10, 31), segunda.desde to segunda.hasta)
    }

    @Test
    fun `quincenal hacia atras cruza el año sin saltarse mitades`() {
        val b = Bolsillo(nombre = "q", tope = 1.0, periodicidad = Periodicidad.QUINCENAL)
        val p = Periodos.de(b, LocalDate.of(2026, 1, 5), atras = 1)
        assertEquals(LocalDate.of(2025, 12, 16), p.desde)
        assertEquals(LocalDate.of(2025, 12, 31), p.hasta)
        val dos = Periodos.de(b, LocalDate.of(2026, 1, 5), atras = 2)
        assertEquals(LocalDate.of(2025, 12, 1), dos.desde)
    }

    @Test
    fun `semanal va de lunes a domingo`() {
        val b = Bolsillo(nombre = "s", tope = 1.0, periodicidad = Periodicidad.SEMANAL)
        // 25 de octubre de 2026 es domingo.
        val p = Periodos.de(b, LocalDate.of(2026, 10, 25))
        assertEquals(LocalDate.of(2026, 10, 19), p.desde)
        assertEquals(LocalDate.of(2026, 10, 25), p.hasta)
        assertTrue(LocalDate.of(2026, 10, 25) in p)
        assertTrue(LocalDate.of(2026, 10, 26) !in p)
    }
}
