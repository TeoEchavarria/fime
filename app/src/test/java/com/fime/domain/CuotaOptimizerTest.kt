package com.fime.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deudas tomadas del export real de movimientos de la tarjeta *5678.
 * Tasa 2.1285 % mensual, la del extracto.
 */
class CuotaOptimizerTest {

    private val tasa = 0.021285

    private val deudas = listOf(
        DeudaActiva(1, "BOLD*Punto Vet Clini", saldo = 2_929_000.0, cuotasActuales = 42),
        DeudaActiva(2, "BOLD*MIGAMES", saldo = 2_100_000.0, cuotasActuales = 42),
        DeudaActiva(3, "AEROLINEA", saldo = 554_400.0, cuotasActuales = 13),
        DeudaActiva(4, "DECATHLON", saldo = 335_000.0, cuotasActuales = 13),
        DeudaActiva(5, "HOMECENTER", saldo = 194_700.0, cuotasActuales = 14),
    )

    private val total = deudas.sumOf { it.saldo }

    @Test
    fun `un presupuesto mayor acorta las cuotas`() {
        val holgado = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 2_000_000.0)
        val ajustado = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 500_000.0)

        val plazoHolgado = holgado.ajustes.maxOf { it.cuotasPropuestas }
        val plazoAjustado = ajustado.ajustes.maxOf { it.cuotasPropuestas }
        assertTrue("Con más presupuesto las cuotas deben ser más cortas", plazoHolgado < plazoAjustado)
    }

    @Test
    fun `acortar cuotas reduce el interes total`() {
        val holgado = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 2_000_000.0)
        val ajustado = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 500_000.0)

        assertTrue(
            "Pagar más rápido debe costar menos intereses",
            holgado.interesTotal < ajustado.interesTotal,
        )
    }

    @Test
    fun `el plan optimizado respeta el presupuesto`() {
        val presupuesto = 800_000.0
        val plan = CuotaOptimizer.optimizar(deudas, tasa, presupuesto)

        val interesPrimerMes = AmortizationEngine.interesDelMes(total, tasa)
        assertTrue(
            "La cuota más el interés no debe exceder el presupuesto",
            plan.cuotaMensual + interesPrimerMes <= presupuesto + 0.01,
        )
    }

    @Test
    fun `aprovecha el presupuesto en vez de dejarlo sin usar`() {
        val presupuesto = 800_000.0
        val plan = CuotaOptimizer.optimizar(deudas, tasa, presupuesto)
        val interesPrimerMes = AmortizationEngine.interesDelMes(total, tasa)
        val usado = plan.cuotaMensual + interesPrimerMes

        // Debe quedar cerca del tope: si sobra mucho es que no acortó lo que podía.
        assertTrue(
            "Debería usar al menos el 85 % del presupuesto (usó $usado de $presupuesto)",
            usado >= presupuesto * 0.85,
        )
    }

    @Test
    fun `optimizar mejora frente al plan actual con el mismo presupuesto`() {
        val actual = CuotaOptimizer.planActual(deudas, tasa)
        // Se le da exactamente lo que ya está pagando hoy.
        val interesPrimerMes = AmortizationEngine.interesDelMes(total, tasa)
        val plan = CuotaOptimizer.optimizar(deudas, tasa, actual.cuotaMensual + interesPrimerMes)

        assertTrue(
            "Con el mismo desembolso mensual debería pagar igual o menos interés",
            plan.interesTotal <= actual.interesTotal + 1.0,
        )
    }

    @Test
    fun `avisa cuando el presupuesto no alcanza ni con el plazo maximo`() {
        val plan = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 50_000.0)

        assertFalse(plan.alcanzaElPresupuesto)
        // Aun así propone el plazo más largo, que es lo mejor que se puede hacer.
        assertTrue(plan.ajustes.all { it.cuotasPropuestas == CuotaOptimizer.CUOTAS_MAXIMAS })
    }

    @Test
    fun `con presupuesto enorme todo se paga en una cuota`() {
        val plan = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 50_000_000.0)

        assertTrue(plan.ajustes.all { it.cuotasPropuestas == 1 })
        assertEquals(total, plan.cuotaMensual, 1.0)
    }

    @Test
    fun `sin deudas activas no hay nada que optimizar`() {
        val plan = CuotaOptimizer.optimizar(emptyList(), tasa, 1_000_000.0)

        assertTrue(plan.ajustes.isEmpty())
        assertEquals(0.0, plan.cuotaMensual, 0.001)
        assertTrue(plan.alcanzaElPresupuesto)
    }

    @Test
    fun `nunca propone plazos fuera del rango permitido`() {
        listOf(100_000.0, 500_000.0, 1_000_000.0, 5_000_000.0).forEach { presupuesto ->
            val plan = CuotaOptimizer.optimizar(deudas, tasa, presupuesto)
            assertTrue(
                "Plazo fuera de rango con presupuesto $presupuesto",
                plan.ajustes.all { it.cuotasPropuestas in 1..CuotaOptimizer.CUOTAS_MAXIMAS },
            )
        }
    }

    @Test
    fun `identifica cuales deudas cambian`() {
        val plan = CuotaOptimizer.optimizar(deudas, tasa, presupuestoMensual = 2_000_000.0)

        assertTrue("Debería proponer cambios", plan.hayCambios)
        // A 42 cuotas y con presupuesto amplio, la compra grande tiene que bajar.
        val vet = plan.ajustes.first { it.deuda.id == 1L }
        assertTrue(vet.cambia)
        assertTrue(vet.cuotasPropuestas < 42)
    }
}
