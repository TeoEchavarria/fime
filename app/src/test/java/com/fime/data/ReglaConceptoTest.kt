package com.fime.data

import com.fime.data.db.entity.ReglaConcepto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * La normalización decide si dos pagos "son el mismo concepto".
 *
 * Si fuera demasiado laxa, pagos de tarjetas distintas caerían en la misma regla
 * y el dinero se abonaría a la tarjeta equivocada.
 */
class ReglaConceptoTest {

    @Test
    fun `ignora mayusculas y espacios sobrantes`() {
        assertEquals(
            ReglaConcepto.normalizar("PAGO SUC VIRT TC VISA"),
            ReglaConcepto.normalizar("  pago suc virt   tc visa  "),
        )
    }

    @Test
    fun `distingue las tarjetas entre si`() {
        // El riesgo real: confundir estos dos abonaría el pago a la tarjeta
        // equivocada, subiendo una deuda y bajando otra.
        assertNotEquals(
            ReglaConcepto.normalizar("PAGO SUC VIRT TC VISA"),
            ReglaConcepto.normalizar("PAGO SUC VIRT TC AMEX PESOS"),
        )
    }

    @Test
    fun `el resultado queda en mayusculas`() {
        assertEquals("PAGO SUC VIRT TC VISA", ReglaConcepto.normalizar("pago suc virt tc visa"))
    }

    @Test
    fun `los saltos de linea y tabulaciones cuentan como espacio`() {
        assertEquals(
            ReglaConcepto.normalizar("PAGO SUC VIRT TC VISA"),
            ReglaConcepto.normalizar("PAGO\tSUC\nVIRT TC VISA"),
        )
    }
}
