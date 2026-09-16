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
 * Export "Movimientos: Cuentas" en PDF de la Sucursal Virtual, 01 ago – 11 sept 2026.
 *
 * Trae los pagos de tarjeta y crédito que el banco no manda por SMS, así que es
 * la pieza que cierra el saldo de la cuenta entre corte y corte.
 */
class MovimientosCuentaPdfParserTest {

    private val recurso = "/mov_cuenta_sep.pdf"

    @Before
    fun comprobarRecurso() {
        assumeTrue(
            "Falta $recurso (no se versiona por privacidad)",
            javaClass.getResourceAsStream(recurso) != null,
        )
    }

    private fun filas() =
        PdfTextReader.leerFilas(javaClass.getResourceAsStream(recurso)!!.use { it.readBytes() })

    private fun leer() = MovimientosCuentaPdfParser.leer(filas())

    private fun fecha(epoch: Long): LocalDate =
        Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()

    @Test
    fun `lo reconoce y no lo confunde con el extracto certificado`() {
        val f = filas()
        assertTrue(MovimientosCuentaPdfParser.reconoce(f))
    }

    @Test
    fun `saca el numero de cuenta del encabezado`() {
        assertEquals("91248497462", MovimientosCuentaPdfParser.numeroCuenta(filas()))
    }

    @Test
    fun `lee todos los movimientos con su signo`() {
        val movs = leer()
        // 107 movimientos en las siete páginas.
        assertEquals(107, movs.size)

        val ent = movs.filter { it.valor > 0 }.sumOf { it.valor }
        val sal = movs.filter { it.valor < 0 }.sumOf { it.valor }
        assertEquals(4_643_466.34, ent, 0.01)
        assertEquals(-4_585_970.00, sal, 0.01)
        // El neto del periodo.
        assertEquals(57_496.34, ent + sal, 0.01)
    }

    @Test
    fun `las salidas que el SMS nunca reporta si estan`() {
        val movs = leer()

        fun salida(desc: String, valor: Double) = assertTrue(
            "Falta $desc por $valor",
            movs.any { it.valor < 0 && it.descripcion.contains(desc, true) &&
                kotlin.math.abs(it.valor + valor) < 1.0 },
        )

        salida("PAGO SUC VIRT TC VISA", 1_403_762.00)
        salida("PAGO SUC VIRT TC AMEX", 412_377.00)
        salida("PAGO CREDITO SUC VIRTUAL", 467_188.00)
    }

    @Test
    fun `la nomina entra como ingreso`() {
        val nomina = leer().single { it.descripcion.contains("NOMI", true) }
        assertEquals(3_094_561.00, nomina.valor, 0.01)
        assertEquals(LocalDate.of(2026, 8, 28), fecha(nomina.fecha))
    }

    @Test
    fun `el signo lo pone el guion separado del monto`() {
        val movs = leer().filter { fecha(it.fecha) == LocalDate.of(2026, 9, 11) }

        val salida = movs.single { it.descripcion.contains("PAGO QR", true) }
        assertEquals(-75_000.00, salida.valor, 0.01)

        val entrada = movs.single { it.descripcion.contains("LEDY", true) }
        assertEquals(40_000.00, entrada.valor, 0.01)
    }

    @Test
    fun `el pie de pagina que se repite no entra como movimiento`() {
        assertTrue(leer().none { it.descripcion.contains("Dirección IP", true) })
    }
}
