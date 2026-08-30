package com.fime.sms

import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los SMS reales que quedaron sin registrar en el teléfono.
 *
 * Se guardan tal cual llegaron —con sus tildes, sus abreviaturas y su
 * puntuación— porque el parser tiene que aguantar el texto del banco, no una
 * versión limpia de él. Cada uno representa un formato distinto que costó un
 * movimiento perdido, así que ninguno puede volver a romperse en silencio.
 */
class SmsRealesTest {

    private val qr =
        "Bancolombia: MATEO ECHAVARRIA SIERRA pagaste \$59,000.00 por codigo QR desde tu " +
            "cuenta *7462 a la llave 0092355686 el 19/08/2026 a las 20:59. Con codigo QR es " +
            "facil y de una. Dudas al 018000912345."

    private val pagoComercio =
        "Bancolombia: Pagaste \$8,500.00 a COLOMBIANA DE CINES SA desde tu producto 7462 " +
            "el 17/08/2026 07:37:50. ¿Dudas? Llamanos al 6045109095. Estamos cerca"

    private val recarga =
        "Bancolombia le informa Recarga de Tarjeta Civica por \$35,000.00 desde cta *7462. " +
            "07/08/2026 10:38. Inquietudes al 018000945555."

    private val transferenciaConEspacio =
        "Bancolombia: Transferiste \$14,000 desde tu cuenta *7462 a la cuenta * 91285206206 " +
            "el 04/08/2026 a las 13:41. ¿Dudas? Llamanos al 018000931987. Estamos cerca."

    private val pagoProveedor =
        "Bancolombia: Recibiste un pago PROVEEDOR de SEG DE VIDA SUR por \$20,206.00 en tu " +
            "cuenta de Ahorros el 21/08/2026 a las 13:47. Si tienes dudas, llamanos al " +
            "018000931987. A tu lado siempre."

    // Mismo formato, pero el concepto lleva preposición ("de Nomina") en vez de
    // ser una sola palabra. Es el mensaje de la nómina, que antes se perdía.
    private val pagoNomina =
        "Bancolombia: Recibiste un pago de Nomina de GLOBAL MVM SAS por \$3,094,561.00 en tu " +
            "cuenta de Ahorros el 28/08/2026 a las 09:44. Si tienes dudas, llamanos al " +
            "018000931987. A tu lado siempre."

    private val publicidad =
        "Puntos Colombia: Compra tu boleta con Puntos para 360ColorsNight y podrias recibir " +
            "7000 Puntos completando el pago con Tarjetas Bancolombia TyC pcol.co/KQr4CZ07"

    @Test
    fun `el pago por codigo QR se registra`() {
        val datos = SmsParser.parse(qr)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, datos.tipo)
        assertEquals(59_000.0, datos.valor, 0.01)
        assertEquals("7462", datos.last4)
        // Sin nombre de comercio: el SMS de QR solo trae la llave.
        assertTrue(datos.contraparte.contains("0092355686"))
    }

    @Test
    fun `el pago a comercio dice producto en vez de cuenta y fecha sin a las`() {
        val datos = SmsParser.parse(pagoComercio)!!

        assertEquals(8_500.0, datos.valor, 0.01)
        assertEquals("7462", datos.last4)
        assertEquals("COLOMBIANA DE CINES SA", datos.contraparte)
    }

    @Test
    fun `el aviso informativo abrevia la cuenta y deja la fecha suelta`() {
        val datos = SmsParser.parse(recarga)!!

        assertEquals(35_000.0, datos.valor, 0.01)
        assertEquals("7462", datos.last4)
        assertEquals("Recarga de Tarjeta Civica", datos.contraparte)
    }

    /** El banco escribe `a la cuenta * 91285206206`, con espacio tras el asterisco. */
    @Test
    fun `la cuenta destino aguanta el espacio tras el asterisco`() {
        val datos = SmsParser.parse(transferenciaConEspacio)!!

        assertEquals(14_000.0, datos.valor, 0.01)
        assertEquals("7462", datos.last4)
    }

    /**
     * El banco nombra la cuenta por su tipo, no por su número. Sin `last4` que
     * buscar, el movimiento se imputa a la cuenta principal del usuario.
     */
    @Test
    fun `el pago de un proveedor entra aunque no diga el numero de cuenta`() {
        val datos = SmsParser.parse(pagoProveedor)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, datos.tipo)
        assertEquals(20_206.0, datos.valor, 0.01)
        assertNull(datos.last4)
        assertEquals("SEG DE VIDA SUR", datos.contraparte)
    }

    /**
     * La nómina viene con el concepto "de Nomina" (con preposición), no como una
     * sola palabra. El pagador —lo que el usuario reconoce— es la empresa, y va
     * después del último "de" antes de "por".
     */
    @Test
    fun `el pago de nomina entra aunque el concepto lleve preposicion`() {
        val datos = SmsParser.parse(pagoNomina)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, datos.tipo)
        assertEquals(3_094_561.0, datos.valor, 0.01)
        assertNull(datos.last4)
        assertEquals("GLOBAL MVM SAS", datos.contraparte)
    }

    // --- La red de seguridad ---

    @Test
    fun `la publicidad del banco no cuenta como transaccion`() {
        // Pasa el filtro de "es del banco" porque menciona Bancolombia...
        assertTrue(SmsParser.esDelBanco("87136", publicidad))
        // ...pero no mueve plata, así que no debe avisar ni llenar la bandeja.
        assertFalse(SmsParser.pareceTransaccion(publicidad))
        assertNull(SmsParser.montoAproximado(publicidad))
    }

    @Test
    fun `un formato desconocido conserva monto y producto para el aviso`() {
        val inventado =
            "Bancolombia: Te debitamos \$123,400.00 de tu cuenta *7462 por un concepto nuevo " +
                "el 20/08/2026. Dudas al 018000912345."

        // Ningún patrón lo entiende...
        assertNull(SmsParser.parse(inventado))
        // ...pero se rescata lo suficiente para que el usuario lo registre a mano.
        assertTrue(SmsParser.pareceTransaccion(inventado))
        assertEquals(123_400.0, SmsParser.montoAproximado(inventado)!!, 0.01)
        assertEquals("7462", SmsParser.productoAproximado(inventado))
    }

    @Test
    fun `el resumen quita el sobre del banco`() {
        val resumen = SmsParser.resumen(recarga)

        assertFalse(resumen.startsWith("Bancolombia"))
        assertFalse(resumen.contains("Inquietudes"))
        assertTrue(resumen.contains("Recarga de Tarjeta Civica"))
    }
}
