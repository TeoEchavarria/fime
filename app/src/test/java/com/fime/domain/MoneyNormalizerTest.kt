package com.fime.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Casos tomados literalmente de los SMS y del extracto reales de Bancolombia.
 * El banco mezcla las dos convenciones (punto/coma) dentro del mismo documento.
 */
class MoneyNormalizerTest {

    private fun assertMonto(esperado: Double, raw: String) {
        assertEquals(raw, esperado, MoneyNormalizer.parse(raw)!!, 0.001)
    }

    // --- Formato europeo/colombiano: punto de miles, coma decimal ---

    @Test
    fun `SMS de compra con COP y coma decimal`() {
        assertMonto(5600.0, "COP5.600,00")
    }

    @Test
    fun `extracto pago total`() {
        assertMonto(6306724.0, "6.306.724,00")
    }

    @Test
    fun `extracto cupo disponible con centavos reales`() {
        assertMonto(2293276.68, "2.293.276,68")
    }

    @Test
    fun `extracto abono negativo`() {
        assertMonto(-1920726.0, "-1.920.726,00")
    }

    // --- Formato anglosajón: coma de miles, punto decimal ---

    @Test
    fun `extracto pago minimo usa la convencion contraria`() {
        assertMonto(2511457.0, "2,511,457.00")
    }

    @Test
    fun `SMS de transferencia Bre-b`() {
        assertMonto(5000.0, "$5,000.00")
    }

    // --- Sin decimales: el separador único debe leerse como miles ---

    @Test
    fun `SMS de transferencia sin decimales`() {
        assertMonto(4500.0, "$4,500")
    }

    @Test
    fun `miles con punto y sin decimales`() {
        assertMonto(4500.0, "$4.500")
    }

    @Test
    fun `monto simple sin separadores`() {
        assertMonto(950.0, "950")
    }

    // --- Casos límite ---

    @Test
    fun `dos digitos tras la coma son decimales, no miles`() {
        assertMonto(1.5, "1,50")
    }

    @Test
    fun `millon justo`() {
        assertMonto(1000000.0, "1.000.000")
    }

    @Test
    fun `texto sin numeros devuelve null`() {
        assertNull(MoneyNormalizer.parse("N/A"))
        assertNull(MoneyNormalizer.parse(""))
        assertNull(MoneyNormalizer.parse(null))
    }

    // --- Porcentajes del extracto ---

    @Test
    fun `tasa mensual a tanto por uno`() {
        assertEquals(0.021285, MoneyNormalizer.parsePorcentaje("2.1285 %")!!, 1e-9)
    }

    @Test
    fun `tasa efectiva anual a tanto por uno`() {
        assertEquals(0.287548, MoneyNormalizer.parsePorcentaje("28.7548 %")!!, 1e-9)
    }

    @Test
    fun `tasa cero`() {
        assertEquals(0.0, MoneyNormalizer.parsePorcentaje("0.0000 %")!!, 1e-9)
    }
}
