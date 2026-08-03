package com.fime.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los valores base salen del extracto real de la Visa *5678:
 * tasa 2.1285 % mes vencido, saldo $6.306.724, cuota de manejo $25.893.
 */
class AmortizationEngineTest {

    private val tasa = 0.021285
    private val saldo = 6_306_724.0
    private val cuotaManejo = 25_893.0

    // --- Interés del mes ---

    @Test
    fun `solo la deuda diferida causa intereses, no el saldo completo`() {
        // El extracto liquidó $78.768,46 sobre un saldo anterior de $5.650.802,86.
        // Aplicar la tasa al saldo completo daría $120.277: las compras a 1 cuota
        // están al 0 % y no entran en la base de cálculo.
        val sobreSaldoCompleto = AmortizationEngine.interesDelMes(5_650_802.86, tasa)
        assertTrue(
            "Cobrar sobre el saldo total sobreestima el interés",
            sobreSaldoCompleto > 78_768.46 * 1.5,
        )

        // La base real se deriva del interés que efectivamente cobró el banco.
        val baseReal = AmortizationEngine.saldoQueCausaIntereses(78_768.46, tasa)
        assertEquals(3_700_655.0, baseReal, 1_000.0)
        assertEquals(78_768.46, AmortizationEngine.interesDelMes(baseReal, tasa), 0.01)
    }

    @Test
    fun `el saldo diferido es la suma de las cuotas pendientes`() {
        val compras = listOf(
            CompraDiferida("Nevera", valorCuota = 200_000.0, cuotasRestantes = 3),
            CompraDiferida("Mercado", valorCuota = 50_000.0, cuotasRestantes = 12),
        )
        // 200.000×3 + 50.000×12 = 1.200.000
        assertEquals(1_200_000.0, AmortizationEngine.saldoDiferido(compras), 0.01)
    }

    @Test
    fun `sin saldo no hay interes`() {
        assertEquals(0.0, AmortizationEngine.interesDelMes(0.0, tasa), 0.001)
        assertEquals(0.0, AmortizationEngine.interesDelMes(-100.0, tasa), 0.001)
    }

    // --- Escenario de pago fijo ---

    @Test
    fun `pagando un millon al mes la deuda se salda y el saldo llega a cero`() {
        val p = AmortizationEngine.proyectar(saldo, tasa, 1_000_000.0)

        assertFalse(p.nuncaSeSalda)
        assertTrue("Debería tardar entre 6 y 9 meses", p.mesesParaSaldar in 6..9)
        assertEquals(0.0, p.meses.last().saldoFinal, 0.01)
    }

    @Test
    fun `pagar mas reduce el interes total`() {
        val lento = AmortizationEngine.proyectar(saldo, tasa, 500_000.0)
        val rapido = AmortizationEngine.proyectar(saldo, tasa, 1_500_000.0)

        assertTrue(rapido.interesTotal < lento.interesTotal)
        assertTrue(rapido.mesesParaSaldar < lento.mesesParaSaldar)
    }

    @Test
    fun `el ultimo pago solo cubre lo que falta`() {
        val p = AmortizationEngine.proyectar(saldo, tasa, 1_000_000.0)
        assertTrue("El último pago no debe exceder la cuota", p.meses.last().pago <= 1_000_000.0)
        assertEquals(0.0, p.meses.last().saldoFinal, 0.01)
    }

    @Test
    fun `la suma de abonos a capital equivale al saldo inicial`() {
        val p = AmortizationEngine.proyectar(saldo, tasa, 800_000.0)
        assertEquals(saldo, p.meses.sumOf { it.abonoCapital }, 1.0)
    }

    @Test
    fun `lo pagado es el capital mas los intereses`() {
        val p = AmortizationEngine.proyectar(saldo, tasa, 800_000.0)
        assertEquals(saldo + p.interesTotal, p.pagoTotal, 1.0)
    }

    // --- El caso que hay que advertir ---

    @Test
    fun `si el pago no cubre los intereses la deuda es perpetua`() {
        // El interés del primer mes es ~$134.000; pagando $100.000 nunca se salda.
        val p = AmortizationEngine.proyectar(saldo, tasa, 100_000.0)
        assertTrue(p.nuncaSeSalda)
    }

    @Test
    fun `pagar exactamente el interes tampoco salda la deuda`() {
        val interes = AmortizationEngine.interesDelMes(saldo, tasa)
        assertTrue(AmortizationEngine.proyectar(saldo, tasa, interes).nuncaSeSalda)
    }

    @Test
    fun `la cuota de manejo se descuenta del abono a capital`() {
        val sinCuota = AmortizationEngine.proyectar(saldo, tasa, 700_000.0)
        val conCuota = AmortizationEngine.proyectar(saldo, tasa, 700_000.0, cuotaManejo)
        assertTrue(
            "Con cuota de manejo debe tardar igual o más",
            conCuota.mesesParaSaldar >= sinCuota.mesesParaSaldar,
        )
    }

    // --- Pago mínimo basado en cuotas de compras diferidas ---

    @Test
    fun `el minimo baja a medida que se acaban las cuotas`() {
        val compras = listOf(
            CompraDiferida("Nevera", valorCuota = 200_000.0, cuotasRestantes = 3),
            CompraDiferida("Mercado", valorCuota = 50_000.0, cuotasRestantes = 12),
        )
        val p = AmortizationEngine.proyectarPagoMinimo(1_000_000.0, tasa, compras)

        // Los 3 primeros meses cobran ambas cuotas; después solo la de 12.
        val cuotasMes1 = p.meses[0].pago - p.meses[0].interes
        val cuotasMes5 = p.meses[4].pago - p.meses[4].interes
        assertTrue("El mínimo debe bajar al terminar la primera compra", cuotasMes5 < cuotasMes1)
    }

    @Test
    fun `sin compras diferidas el minimo solo paga intereses y la deuda es perpetua`() {
        val p = AmortizationEngine.proyectarPagoMinimo(saldo, tasa, compras = emptyList())
        assertTrue(p.nuncaSeSalda)
    }

    @Test
    fun `pagar el minimo cuesta mas intereses que pagar de mas`() {
        val compras = listOf(
            CompraDiferida("Compra a 36", valorCuota = 150_000.0, cuotasRestantes = 36),
        )
        val minimo = AmortizationEngine.proyectarPagoMinimo(3_000_000.0, tasa, compras)
        val agresivo = AmortizationEngine.proyectar(3_000_000.0, tasa, 600_000.0)

        assertFalse(minimo.nuncaSeSalda)
        assertTrue(
            "Pagar solo el mínimo debe costar más intereses",
            minimo.interesTotal > agresivo.interesTotal,
        )
    }

    // --- Fórmula cerrada ---

    @Test
    fun `la formula coincide con la simulacion mes a mes`() {
        val pago = 900_000.0
        val porFormula = AmortizationEngine.mesesParaSaldar(saldo, tasa, pago)!!
        val porSimulacion = AmortizationEngine.proyectar(saldo, tasa, pago).mesesParaSaldar
        assertEquals(porFormula, porSimulacion)
    }

    @Test
    fun `la formula avisa cuando el pago es insuficiente`() {
        assertNull(AmortizationEngine.mesesParaSaldar(saldo, tasa, 100_000.0))
    }

    @Test
    fun `sin deuda no hay nada que pagar`() {
        assertEquals(0, AmortizationEngine.mesesParaSaldar(0.0, tasa, 100_000.0))
        val p = AmortizationEngine.proyectar(0.0, tasa, 100_000.0)
        assertTrue(p.meses.isEmpty())
        assertFalse(p.nuncaSeSalda)
    }

    // --- Cuota necesaria para un plazo dado ---

    @Test
    fun `calcula la cuota que salda la deuda en el plazo pedido`() {
        val cuota = AmortizationEngine.cuotaParaPlazo(saldo, tasa, meses = 84)
        val p = AmortizationEngine.proyectar(saldo, tasa, cuota)

        assertFalse("Con esa cuota sí se salda", p.nuncaSeSalda)
        assertEquals("Debe tardar exactamente el plazo pedido", 84, p.mesesParaSaldar)
    }

    @Test
    fun `un plazo mas largo baja la cuota`() {
        val a3 = AmortizationEngine.cuotaParaPlazo(saldo, tasa, meses = 36)
        val a7 = AmortizationEngine.cuotaParaPlazo(saldo, tasa, meses = 84)

        assertTrue("A más plazo, menos cuota", a7 < a3)
        // Pero siempre por encima del interés del mes, o no amortizaría.
        assertTrue(a7 > AmortizationEngine.interesDelMes(saldo, tasa))
    }

    @Test
    fun `la cuota del plazo por defecto es de 7 anios`() {
        assertEquals(84, AmortizationEngine.PLAZO_POR_DEFECTO_MESES)
    }

    @Test
    fun `los cargos fijos se suman sin generar intereses`() {
        val sin = AmortizationEngine.cuotaParaPlazo(saldo, tasa, 84)
        val con = AmortizationEngine.cuotaParaPlazo(saldo, tasa, 84, cargosFijos = cuotaManejo)

        assertEquals(cuotaManejo, con - sin, 0.01)
    }

    @Test
    fun `sin intereses la cuota es el capital repartido`() {
        assertEquals(
            1_200_000.0 / 12,
            AmortizationEngine.cuotaParaPlazo(1_200_000.0, tasaMensual = 0.0, meses = 12),
            0.01,
        )
    }

    @Test
    fun `sin deuda no hay cuota`() {
        assertEquals(0.0, AmortizationEngine.cuotaParaPlazo(0.0, tasa, 84), 0.001)
    }

    @Test
    fun `reproduce la cuota del credito real`() {
        // Crédito del JSON: capital 20.923.332 a 14,4353 % E.A. y 90 cuotas.
        // La cuota del banco es 467.188 e incluye seguros, así que la parte de
        // capital+interés debe quedar por debajo y explicar el grueso.
        val mensual = AmortizationEngine.mensualDesdeEfectivaAnual(0.144353)
        val cuota = AmortizationEngine.cuotaParaPlazo(20_923_332.0, mensual, meses = 90)

        assertTrue("Debe rondar los 370 mil", cuota in 360_000.0..385_000.0)
        assertTrue("Y quedar bajo la cuota con seguros del banco", cuota < 467_188.0)
    }

    // --- Comparación de escenarios ---

    @Test
    fun `el ahorro por pagar mas es positivo`() {
        val ahorro = AmortizationEngine.ahorroEnIntereses(
            saldo = saldo,
            tasaMensual = tasa,
            pagoBase = 500_000.0,
            pagoPropuesto = 1_200_000.0,
        )
        assertTrue("Pagar más debe ahorrar intereses", ahorro > 0)
    }
}
