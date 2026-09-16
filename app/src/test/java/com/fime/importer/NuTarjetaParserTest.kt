package com.fime.importer

import com.fime.domain.simulador.Obligaciones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Extracto real de la tarjeta Nu *1943, corte del 20 de agosto de 2026.
 *
 * El PDF viene cifrado con RC4 y con las fuentes subconjuntadas, así que además
 * de la tabla verifica que el descifrado y la traducción de glifos funcionan.
 */
class NuTarjetaParserTest {

    private val recurso = "/extracto_nu_tarjeta.pdf"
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

    private fun leer() = NuTarjetaParser.leer(filas())

    private fun fecha(epoch: Long): LocalDate =
        Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()

    @Test
    fun `reconoce el extracto de Nu y no lo confunde con los de Bancolombia`() {
        val filas = filas()
        assertTrue(NuTarjetaParser.reconoce(filas))
        assertTrue(!NuCuentaParser.reconoce(filas))
        assertTrue(!CuentaAhorrosParser.reconoce(filas))
        assertTrue(!CreditoStatementParser.reconoce(filas))
    }

    @Test
    fun `lee el encabezado`() {
        val e = leer()

        assertEquals("1943", e.last4)
        assertEquals("4635", e.last4Virtual)
        assertEquals(LocalDate.of(2026, 8, 20), fecha(e.fechaCorte!!))
        assertEquals(LocalDate.of(2026, 9, 9), fecha(e.fechaLimitePago!!))
        assertEquals(LocalDate.of(2026, 7, 20), fecha(e.periodoInicio!!))
        assertEquals(LocalDate.of(2026, 8, 19), fecha(e.periodoFin!!))
    }

    @Test
    fun `lee el cupo, incluido el sobregiro entre parentesis`() {
        val e = leer()

        assertEquals(2_700_000.00, e.cupoTotal!!, 0.01)
        assertEquals(2_720_838.87, e.cupoUsado!!, 0.01)
        // Nu escribe ($20.838,87): la tarjeta está POR ENCIMA del cupo.
        assertEquals(-20_838.87, e.cupoDisponible!!, 0.01)
    }

    @Test
    fun `el resumen cuadra consigo mismo`() {
        val e = leer()

        assertEquals(170_436.69, e.deudaDelMes, 0.01)
        assertEquals(56_044.72, e.intereses, 0.01)
        assertEquals(226_481.41, e.pagoMinimo, 0.01)
        assertEquals(2_494_357.46, e.deudaRestante, 0.01)
        assertEquals(2_720_838.87, e.deudaTotal, 0.01)

        // Mínimo = capital del mes + intereses + comisiones − abonos.
        assertEquals(
            e.pagoMinimo,
            e.deudaDelMes + e.intereses + e.comisionesAvances + e.comisionesServicio +
                e.cargosConversion - e.abonos - e.devoluciones,
            0.01,
        )
        // Deuda total = lo que se paga este mes + lo que queda diferido.
        assertEquals(e.deudaTotal, e.pagoMinimo + e.deudaRestante, 0.01)
        // Y coincide con el cupo usado, que se calcula por otro camino.
        assertEquals(e.deudaTotal, e.cupoUsado!!, 0.01)
        assertEquals(e.cupoDisponible!!, e.cupoTotal!! - e.cupoUsado!!, 0.01)
    }

    @Test
    fun `lee las cinco filas de la tabla`() {
        val m = leer().movimientos
        assertEquals(5, m.size)

        assertEquals(
            listOf(
                "Movistar Pagosepayco",
                "Aliexpress",
                "Pago",
                "Refinanciado",
                "Dlo*Temu.Com",
            ),
            m.map { it.descripcion },
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 8, 15),
                LocalDate.of(2026, 8, 14),
                LocalDate.of(2026, 7, 30),
                LocalDate.of(2026, 7, 20),
                LocalDate.of(2026, 7, 2),
            ),
            m.map { fecha(it.fecha) },
        )
    }

    @Test
    fun `las columnas de una compra diferida caen en su campo`() {
        val temu = leer().movimientos.single { it.descripcion == "Dlo*Temu.Com" }

        assertEquals(119_693.00, temu.valor, 0.01)
        assertEquals(2, temu.cuotaActual)
        assertEquals(3, temu.cuotaTotal)
        assertEquals(39_897.67, temu.capitalDelMes!!, 0.01)
        assertEquals(0.0210, temu.tasaMensual!!, 0.00001)
        assertEquals(3_520.72, temu.interesDelMes!!, 0.01)
        assertEquals(43_418.39, temu.totalDelMes!!, 0.01)
        assertEquals(39_897.66, temu.restantePorPagar!!, 0.01)

        // Capital + interés es lo que esta compra aporta al pago mínimo.
        assertEquals(temu.totalDelMes!!, temu.capitalDelMes!! + temu.interesDelMes!!, 0.01)
    }

    @Test
    fun `el desglose de un pago se lee de sus tres lineas`() {
        val pago = leer().movimientos.single { it.esPago }

        assertEquals(160_281.01, pago.valor, 0.01)
        assertEquals(96_795.67, pago.pagoACapital!!, 0.01)
        assertEquals(63_485.34, pago.pagoAIntereses!!, 0.01)
        assertEquals(0.0, pago.pagoACargos!!, 0.01)
        assertEquals(pago.valor, pago.pagoACapital!! + pago.pagoAIntereses!!, 0.01)
        // Un pago no tiene plan de cuotas.
        assertNull(pago.cuotaTotal)
    }

    @Test
    fun `las filas suman los totales del resumen`() {
        val e = leer()

        assertEquals(e.deudaDelMes, e.compras.sumOf { it.capitalDelMes ?: 0.0 }, 0.01)
        assertEquals(e.intereses, e.compras.sumOf { it.interesDelMes ?: 0.0 }, 0.01)
        assertEquals(e.pagoMinimo, e.compras.sumOf { it.totalDelMes ?: 0.0 }, 0.01)
        assertEquals(e.deudaRestante, e.compras.sumOf { it.restantePorPagar ?: 0.0 }, 0.01)
    }

    @Test
    fun `la tasa es la de cada compra, no una sola de la tarjeta`() {
        val compras = leer().compras
        assertEquals(
            setOf(0.0216, 0.0210),
            compras.mapNotNull { it.tasaMensual }.toSet(),
        )
    }

    @Test
    fun `las cuotas restantes salen del saldo y no de la etiqueta`() {
        val compras = leer().compras.associateBy { it.descripcion }

        // Donde Nu es consistente, la etiqueta y el saldo dicen lo mismo.
        assertEquals(24, compras["Aliexpress"]!!.cuotasRestantes)
        assertEquals(1, compras["Aliexpress"]!!.cuotaActualDerivada)
        assertEquals(2, compras["Dlo*Temu.Com"]!!.cuotaActualDerivada)
        assertEquals(1, compras["Movistar Pagosepayco"]!!.cuotaActualDerivada)

        // Donde no lo es, manda el dinero: el refinanciado dice "2 de 35" pero
        // le quedan $2.420.460,86 por pagar, que son 35 cuotas de $69.156,02.
        val refinanciado = compras["Refinanciado"]!!
        assertEquals(2, refinanciado.cuotaActual)
        assertEquals(35, refinanciado.cuotasRestantes)
        assertEquals(1, refinanciado.cuotaActualDerivada)
    }

    @Test
    fun `el capital vivo derivado reproduce la deuda que cobra el banco`() {
        val e = leer()

        // saldo = cuota × cuotas restantes, sumado sobre las compras vivas. Es la
        // misma derivación que hace el simulador, así que si esto cuadra, la
        // proyección arranca del saldo correcto.
        val capitalVivo = e.compras.sumOf { c ->
            (c.capitalDelMes ?: 0.0) * (c.cuotasRestantes ?: 0)
        }
        assertEquals(e.deudaDelMes + e.deudaRestante, capitalVivo, 1.0)
        assertEquals(e.deudaTotal - e.intereses, capitalVivo, 1.0)
    }

    @Test
    fun `las obligaciones del simulador cuadran con el extracto`() {
        val e = leer()

        val obligaciones = e.compras.mapNotNull { c ->
            val total = c.cuotaTotal ?: return@mapNotNull null
            if (total <= 1) return@mapNotNull null
            Obligaciones.deMovimiento(
                com.fime.data.db.entity.Movimiento(
                    instrumentoId = 1,
                    tipo = com.fime.data.db.entity.TipoMovimiento.COMPRA,
                    fechaHora = c.fecha,
                    valor = c.valor,
                    contraparte = c.descripcion,
                    cuotaActual = c.cuotaActualDerivada,
                    cuotaTotal = total,
                    valorCuota = c.capitalDelMes,
                    interesMensual = c.tasaMensual,
                    fuente = com.fime.data.db.entity.FuenteMovimiento.EXTRACTO,
                ),
                tasaMensual = 0.0216,
            )
        }

        // Movistar es a una cuota: no es una obligación diferida.
        assertEquals(3, obligaciones.size)

        // La cuota de capital del próximo mes es la que el extracto ya cobró,
        // menos la de la compra que se extingue en este corte.
        assertEquals(
            e.deudaDelMes - 56_898.00,
            Obligaciones.capitalDelMes(obligaciones),
            0.01,
        )
        assertEquals(
            e.deudaDelMes + e.deudaRestante - 56_898.00,
            obligaciones.sumOf { it.saldoPendiente },
            1.0,
        )
    }
}
