package com.fime.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/**
 * Corte del 20 de julio de 2026 de la tarjeta Nu *1943.
 *
 * Es el corte en el que Nu **refinanció** la tarjeta, y por eso trae tres cosas
 * que el de agosto no tiene y que rompían el parser:
 *
 *  - filas con el año dentro de la celda de la fecha (`15 JUL 2026`) conviviendo
 *    con las que lo llevan debajo (`02 JUL` / `2026`),
 *  - una segunda fila rotulada **"Abonos"** debajo del pago mínimo, que significa
 *    algo distinto de la de arriba,
 *  - veinte filas repartidas en dos páginas, con el encabezado y el pie de la
 *    tabla metidos en medio.
 */
class NuTarjetaJulioTest {

    private val recurso = "/extracto_nu_tarjeta_julio.pdf"

    @Before
    fun comprobarRecurso() {
        assumeTrue(
            "Falta $recurso (no se versiona por privacidad)",
            javaClass.getResourceAsStream(recurso) != null,
        )
    }

    private fun leer(): ExtractoNuTarjeta {
        val bytes = javaClass.getResourceAsStream(recurso)!!.use { it.readBytes() }
        return NuTarjetaParser.leer(PdfTextReader.leerFilas(bytes, "1000295140"))
    }

    private fun fecha(epoch: Long): LocalDate =
        Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()

    @Test
    fun `lee el encabezado`() {
        val e = leer()

        assertEquals("1943", e.last4)
        assertEquals(LocalDate.of(2026, 7, 20), fecha(e.fechaCorte!!))
        assertEquals(LocalDate.of(2026, 8, 10), fecha(e.fechaLimitePago!!))
        assertEquals(LocalDate.of(2026, 6, 19), fecha(e.periodoInicio!!))
        // Este corte NO está sobregirado: el disponible va sin paréntesis.
        assertEquals(39_462.80, e.cupoDisponible!!, 0.01)
    }

    @Test
    fun `separa los dos Abonos, que se llaman igual y no son lo mismo`() {
        val e = leer()

        // El de arriba baja el mínimo; en este corte no hubo.
        assertEquals(0.0, e.abonos, 0.01)
        // El de abajo baja la deuda total.
        assertEquals(79_385.78, e.abonosAlTotal, 0.01)
    }

    @Test
    fun `el resumen cuadra con las dos identidades`() {
        val e = leer()

        assertEquals(96_795.67, e.deudaDelMes, 0.01)
        assertEquals(63_485.34, e.intereses, 0.01)
        assertEquals(160_281.01, e.pagoMinimo, 0.01)
        assertEquals(2_579_641.97, e.deudaRestante, 0.01)
        assertEquals(2_660_537.20, e.deudaTotal, 0.01)

        assertEquals(e.pagoMinimo, e.deudaDelMes + e.intereses, 0.01)
        // Aquí sí entra el segundo "Abonos": sin él sobran $79.385,78.
        assertEquals(e.deudaTotal, e.pagoMinimo - e.abonosAlTotal + e.deudaRestante, 0.01)
        assertEquals(e.deudaTotal, e.cupoUsado!!, 0.01)
    }

    @Test
    fun `lee las veinte filas de las dos paginas`() {
        val m = leer().movimientos
        assertEquals(20, m.size)

        // La primera lleva el año dentro de la celda de la fecha.
        assertEquals(LocalDate.of(2026, 7, 15), fecha(m.first().fecha))
        assertEquals("Movistar Pagosepayco", m.first().descripcion)

        // La última está en la página 3 y es de octubre del año anterior.
        assertEquals(LocalDate.of(2025, 10, 2), fecha(m.last().fecha))
        assertEquals("Amazon Web Services", m.last().descripcion)
    }

    @Test
    fun `el pie de pagina no se pega a la ultima compra de cada hoja`() {
        val descripciones = leer().movimientos.map { it.descripcion }

        assertTrue(
            "Se coló el pie de página: $descripciones",
            descripciones.none {
                it.contains("Nu Financiera") || it.contains("tasa de interés") || it.contains("NIT")
            },
        )
    }

    @Test
    fun `los intereses de las filas suman los del resumen`() {
        val e = leer()

        // Es el checksum que demuestra que no se perdió ninguna fila. Vale en
        // este corte y en el de agosto; el del capital, no (ver abajo).
        assertEquals(e.intereses, e.compras.sumOf { it.interesDelMes ?: 0.0 }, 0.01)
    }

    @Test
    fun `el capital de las filas NO suma la deuda del mes cuando hubo refinanciacion`() {
        val e = leer()

        // Nu deja en la tabla las compras que el refinanciado absorbió, con su
        // saldo entero en "Valor del mes" y "Restante por pagar" en cero. Ese
        // capital ya no se debe aparte: está dentro del refinanciado.
        val capital = e.compras.sumOf { it.capitalDelMes ?: 0.0 }
        assertTrue("El capital de las filas debería exceder la deuda del mes", capital > 1_400_000)
        assertEquals(96_795.67, e.deudaDelMes, 0.01)

        val absorbidas = e.compras.filter { it.cuotaTotal == null }
        assertEquals(15, absorbidas.size)
        assertTrue(
            "Las absorbidas quedan saldadas",
            absorbidas.all { (it.restantePorPagar ?: 0.0) == 0.0 },
        )
    }

    @Test
    fun `las tres obligaciones vivas son las que traen plan de cuotas`() {
        val vivas = leer().compras.filter { it.cuotaTotal != null }

        assertEquals(3, vivas.size)
        assertEquals(
            listOf("Movistar Pagosepayco", "Dlo*Temu.Com", "Refinanciado"),
            vivas.map { it.descripcion },
        )

        val refinanciado = vivas.single { it.descripcion == "Refinanciado" }
        assertEquals(1, refinanciado.cuotaActual)
        assertEquals(36, refinanciado.cuotaTotal)
        assertEquals(71_401.69, refinanciado.capitalDelMes!!, 0.01)
        assertEquals(2_499_059.17, refinanciado.restantePorPagar!!, 0.01)
        assertEquals(36, refinanciado.cuotasRestantes)
    }

    @Test
    fun `los dos pagos traen su desglose y su credito en negativo`() {
        val pagos = leer().pagos
        assertEquals(2, pagos.size)

        val grande = pagos.first { abs(it.valor - 150_000.0) < 0.01 }
        assertEquals(150_000.0, grande.pagoACapital!!, 0.01)
        assertEquals(0.0, grande.pagoAIntereses!!, 0.01)
        assertEquals(-78_598.31, grande.restantePorPagar!!, 0.01)

        val chico = pagos.first { abs(it.valor - 35_761.22) < 0.01 }
        assertEquals(0.0, chico.pagoACapital!!, 0.01)
        assertEquals(32_078.58, chico.pagoAIntereses!!, 0.01)
        assertEquals(3_682.64, chico.pagoACargos!!, 0.01)
    }

    /**
     * **La fórmula del interés de Nu**, que es lo que este corte permite fijar.
     *
     *     interés = saldo × tasa_m.v. × días / 30
     *
     * No es `tasa × saldo` a secas: Nu **prorratea por días**. Se ve en las
     * compras que el refinanciado del 2 de julio liquidó, porque todas dejaron de
     * causar intereses ese día y cada una lleva los suyos desde que se hizo.
     *
     * La tasa que imprime va redondeada a dos decimales; la real sale ~2,1010 %.
     */
    @Test
    fun `el interes es la tasa prorrateada por dias`() {
        val compras = leer().compras.associateBy { "${it.descripcion}|${fecha(it.fecha)}" }

        fun comprobar(clave: String, dias: Int) {
            val c = compras.getValue(clave)
            val esperado = c.valor * c.tasaMensual!! * dias / 30.0
            assertEquals(
                "$clave con $dias días",
                c.interesDelMes!!,
                esperado,
                // 0,5 % de holgura: la tasa impresa está redondeada a 2 decimales.
                esperado * 0.005 + 0.5,
            )
        }

        // Del 3 de junio al 1 de julio: 28 días. $458,87 sobre $23.400 al 2,10 %.
        comprobar("Rappi Colombia*Dl|2026-06-03", dias = 28)
        // Del 15 de junio: 16 días.
        comprobar("Movistar Pagosepayco|2026-06-15", dias = 16)
        // Del 4 de junio: 27 días.
        comprobar("Google Play|2026-06-04", dias = 27)
        // Del 1 de junio: 30 días.
        comprobar("Anthropic* Claude Sub|2026-06-01", dias = 30)
        // Del 23 de mayo: 39 días, y a otra tasa (2,06 %).
        comprobar("Movistar Pagosepayco|2026-05-23", dias = 39)
    }
}
