package com.fime.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compras reales de la VISA *5678 tomadas del JSON del banco.
 * Tasa 2.1285 % mensual, cuota de manejo $25.893.
 */
class CalendarioCuotasTest {

    private val tasa = 0.021285
    private val cuotaManejo = 25_893.0

    private val compras = listOf(
        // BOLD*Punto Vet: 2.929.000 a 42 cuotas, 6 facturadas -> quedan 36.
        CompraDiferida("BOLD*Punto Vet", valorCuota = 2_929_000.0 / 42, cuotasRestantes = 36),
        CompraDiferida("BOLD*MIGAMES", valorCuota = 2_100_000.0 / 42, cuotasRestantes = 36),
        CompraDiferida("AEROLINEA", valorCuota = 554_400.0 / 13, cuotasRestantes = 12),
        CompraDiferida("DECATHLON", valorCuota = 335_000.0 / 13, cuotasRestantes = 12),
        CompraDiferida("HOMECENTER BELLO", valorCuota = 194_700.0 / 14, cuotasRestantes = 12),
    )

    private fun calendario() = CalendarioCuotas.calcular(compras, tasa, cuotaManejo)

    @Test
    fun `el plan dura lo que la compra mas larga`() {
        // La compra más larga tiene 36 cuotas por delante.
        assertEquals(36, calendario().duracionMeses)
    }

    @Test
    fun `la cuota baja cuando se acaban las compras cortas`() {
        val c = calendario()

        val mes1 = c.meses[0].total
        // En el mes 13 ya terminaron las tres compras de 12 cuotas.
        val mes13 = c.meses[12].total

        assertTrue("La cuota del mes 13 debe ser menor que la del mes 1", mes13 < mes1)
        assertEquals("Solo quedan las dos compras largas", 2, c.meses[12].comprasVigentes)
    }

    @Test
    fun `avisa qué compras terminan cada mes`() {
        val c = calendario()

        // Las de 12 cuotas se acaban en el mes 12.
        val terminan = c.meses[11].comprasQueTerminan
        assertTrue(terminan.contains("AEROLINEA"))
        assertTrue(terminan.contains("DECATHLON"))
        assertEquals(3, terminan.size)
    }

    @Test
    fun `el saldo llega a cero al final`() {
        assertEquals(0.0, calendario().meses.last().saldoFinal, 0.01)
    }

    @Test
    fun `la suma de capital equivale a la deuda diferida`() {
        val c = calendario()
        assertEquals(AmortizationEngine.saldoDiferido(compras), c.capitalTotal, 1.0)
    }

    @Test
    fun `el interes baja mes a mes porque el saldo baja`() {
        val c = calendario()
        assertTrue("El interés del mes 1 debe superar al del último", c.meses.first().interes > c.meses.last().interes)
    }

    @Test
    fun `la cuota del proximo mes incluye intereses y cuota de manejo`() {
        val c = calendario()
        val mes1 = c.meses[0]

        assertEquals(mes1.cuotasDeCompras + mes1.interes + cuotaManejo, c.cuotaProximoMes, 0.01)
        assertEquals(cuotaManejo, mes1.otrosCargos, 0.01)
    }

    @Test
    fun `lo no diferido se paga completo el primer mes`() {
        // Las compras a una cuota del corte: 439.700 en total.
        val conNoDiferido = CalendarioCuotas.calcular(
            compras = compras,
            tasaMensual = tasa,
            otrosCargos = cuotaManejo,
            saldoNoDiferido = 439_700.0,
        )

        val soloDiferido = calendario()
        val diferencia = conNoDiferido.meses[0].cuotasDeCompras - soloDiferido.meses[0].cuotasDeCompras
        assertEquals(439_700.0, diferencia, 1.0)

        // Y a partir del mes 2 los planes coinciden.
        assertEquals(
            soloDiferido.meses[1].cuotasDeCompras,
            conNoDiferido.meses[1].cuotasDeCompras,
            1.0,
        )
    }

    @Test
    fun `sin compras no hay calendario`() {
        val vacio = CalendarioCuotas.calcular(emptyList(), tasa, cuotaManejo)
        assertEquals(0, vacio.duracionMeses)
        assertEquals(0.0, vacio.totalAPagar, 0.01)
    }

    @Test
    fun `el total a pagar es capital mas intereses mas cargos`() {
        val c = calendario()
        assertEquals(
            c.capitalTotal + c.interesTotal + c.cargosTotal,
            c.totalAPagar,
            0.01,
        )
        assertTrue("Los intereses deben pesar", c.interesTotal > 0)
    }

    @Test
    fun `la cuota maxima es la del primer mes`() {
        val c = calendario()
        // Con todas las compras vigentes y el saldo más alto, el mes 1 es el peor.
        assertEquals(c.meses[0].total, c.cuotaMaxima, 0.01)
    }
}
