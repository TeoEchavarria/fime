package com.fime.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Extracto real de la Cuenta Nu 30791033, agosto de 2026.
 *
 * El PDF va cifrado con RC4 de 40 bits (`/R 2`), que es más viejo que el de la
 * tarjeta: sirve para cubrir la otra rama del descifrador.
 */
class NuCuentaParserTest {

    private val recurso = "/extracto_nu_cuenta.pdf"
    private val clave = "1000295140"

    @Before
    fun comprobarRecurso() {
        assumeTrue(
            "Falta $recurso (no se versiona por privacidad)",
            javaClass.getResourceAsStream(recurso) != null,
        )
    }

    private fun bytes() = javaClass.getResourceAsStream(recurso)!!.use { it.readBytes() }

    private fun filas() = PdfTextReader.leerFilas(bytes(), clave)

    private fun leer() = NuCuentaParser.leer(filas())

    private fun fecha(epoch: Long): LocalDate =
        Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()

    @Test
    fun `reconoce la cuenta y no la confunde con la tarjeta`() {
        val filas = filas()
        assertTrue(NuCuentaParser.reconoce(filas))
        assertTrue(!NuTarjetaParser.reconoce(filas))
        assertTrue(!CuentaAhorrosParser.reconoce(filas))
    }

    @Test
    fun `lee el encabezado`() {
        val e = leer()

        assertEquals("30791033", e.numeroCuenta)
        assertEquals("1033", e.last4)
        assertEquals(LocalDate.of(2026, 8, 1), fecha(e.desde!!))
        assertEquals(LocalDate.of(2026, 8, 31), fecha(e.hasta!!))
    }

    @Test
    fun `lee el resumen del mes`() {
        val e = leer()

        assertEquals(350_951.01, e.saldoInicial, 0.01)
        assertEquals(283_000.00, e.totalEntradas, 0.01)
        assertEquals(627_481.41, e.totalSalidas, 0.01)
        assertEquals(2_509.93, e.impuesto4x1000, 0.01)
        assertEquals(0.0, e.costosRetiro, 0.01)
        assertEquals(146.53, e.rendimientos, 0.01)
        assertEquals(4_106.20, e.saldoFinal!!, 0.01)
        assertEquals(0.0, e.saldoCajitas, 0.01)

        // El resumen cierra por sí solo.
        assertEquals(
            e.saldoFinal!!,
            e.saldoInicial + e.totalEntradas - e.totalSalidas - e.impuesto4x1000 -
                e.costosRetiro + e.rendimientos,
            0.01,
        )
    }

    @Test
    fun `los movimientos reconstruyen el saldo final`() {
        val e = leer()

        // 8 movimientos con fecha + 5 filas de 4x1000 + el rendimiento del mes.
        assertEquals(14, e.movimientos.size)
        assertTrue("El saldo no cuadra con los movimientos", e.cuadra)
        assertEquals(
            e.saldoFinal!!,
            e.saldoInicial + e.movimientos.sumOf { it.valor },
            0.01,
        )
    }

    @Test
    fun `las entradas y salidas suman lo que declara el resumen`() {
        val e = leer()

        val entradas = e.movimientos.filter { it.valor > 0 && !esRendimiento(it) }
        val salidas = e.movimientos.filter { it.valor < 0 && !es4x1000(it) }
        val gmf = e.movimientos.filter { es4x1000(it) }

        assertEquals(e.totalEntradas, entradas.sumOf { it.valor }, 0.01)
        assertEquals(e.totalSalidas, -salidas.sumOf { it.valor }, 0.01)
        assertEquals(e.impuesto4x1000, -gmf.sumOf { it.valor }, 0.01)
    }

    @Test
    fun `el 4x1000 hereda la fecha del movimiento que lo causo`() {
        val e = leer()

        // La fila del impuesto no trae fecha: cuelga de la de arriba.
        val pagoTarjeta = e.movimientos.first { it.descripcion == "Pagaste tu tarjeta" }
        val impuesto = e.movimientos.first { es4x1000(it) && it.valor == -905.93 }

        assertEquals(LocalDate.of(2026, 8, 28), fecha(pagoTarjeta.fecha))
        assertEquals(fecha(pagoTarjeta.fecha), fecha(impuesto.fecha))
    }

    @Test
    fun `los pagos de la tarjeta aparecen como salidas`() {
        val pagos = leer().movimientos.filter { it.descripcion == "Pagaste tu tarjeta" }

        assertEquals(2, pagos.size)
        assertEquals(setOf(-226_481.41, -50_000.00), pagos.map { it.valor }.toSet())
    }

    @Test
    fun `el rendimiento se fecha al cierre del periodo`() {
        val e = leer()
        val rendimiento = e.movimientos.single { esRendimiento(it) }

        assertEquals(146.53, rendimiento.valor, 0.01)
        assertEquals(LocalDate.of(2026, 8, 31), fecha(rendimiento.fecha))
    }

    @Test
    fun `el resumen de la primera pagina no se cuela entre los movimientos`() {
        // La página 1 repite "Impuesto del 4x1000" y "Rendimiento total de tu
        // cuenta" con los TOTALES del mes. Contarlos duplicaría el GMF entero.
        val e = leer()
        assertEquals(5, e.movimientos.count { es4x1000(it) })
        assertEquals(1, e.movimientos.count { esRendimiento(it) })
    }

    private fun es4x1000(m: MovimientoNuCuenta) = m.descripcion.startsWith("Impuesto del 4x1000")
    private fun esRendimiento(m: MovimientoNuCuenta) = m.descripcion.startsWith("Rendimiento")
}
