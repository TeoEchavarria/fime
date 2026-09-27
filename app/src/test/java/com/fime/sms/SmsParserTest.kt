package com.fime.sms

import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Los cuerpos de SMS son los mensajes reales de Bancolombia, copiados literalmente.
 * Si el banco cambia un formato, el test que falla dice exactamente cuál.
 */
class SmsParserTest {

    private fun epoch(texto: String): Long =
        LocalDateTime.parse(texto).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    // --- Patrón A: compra con tarjeta de crédito ---

    private val smsCompra =
        "Bancolombia: Compraste COP5.600,00 en NOVAVENTA con tu T.Cred *5678, " +
            "el 31/07/2026 a las 15:43. Si tienes dudas, encuentranos aqui: " +
            "6045109095 o 018000931987. Estamos cerca."

    @Test
    fun `compra con tarjeta`() {
        val m = SmsParser.parse(smsCompra)!!
        assertEquals(TipoMovimiento.COMPRA, m.tipo)
        assertEquals(TipoInstrumento.TARJETA_CREDITO, m.tipoInstrumento)
        assertEquals("5678", m.last4)
        assertEquals(5600.0, m.valor, 0.001)
        assertEquals("NOVAVENTA", m.contraparte)
        assertEquals(epoch("2026-07-31T15:43"), m.fechaHora)
    }

    @Test
    fun `una compra aumenta la deuda de la tarjeta`() {
        assertEquals(1, SmsParser.parse(smsCompra)!!.tipo.signo)
    }

    // --- Patrón B: transferencia saliente por llave (Bre-b) ---

    private val smsLlave =
        "Bancolombia: JUAN, transferiste \$5,000.00 a la llave 3200000001 desde " +
            "tu cuenta *1234 a Juliana Ramirez Montoya el 28/07/26 a las 15:15. " +
            "Con Bre-b es de una y gratis. Dudas al 018000912345."

    @Test
    fun `transferencia por llave`() {
        val m = SmsParser.parse(smsLlave)!!
        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, m.tipo)
        assertEquals(TipoInstrumento.CUENTA, m.tipoInstrumento)
        assertEquals("1234", m.last4)
        assertEquals(5000.0, m.valor, 0.001)
        assertEquals(epoch("2026-07-28T15:15"), m.fechaHora)
    }

    @Test
    fun `de una transferencia por llave se guarda el beneficiario, no la llave`() {
        assertEquals("Juliana Ramirez Montoya", SmsParser.parse(smsLlave)!!.contraparte)
    }

    // --- Patrón C: transferencia saliente a otra cuenta ---

    private val smsCuenta =
        "Bancolombia: Transferiste \$4,500 desde tu cuenta *1234 a la cuenta " +
            "*00600001111 el 27/07/2026 a las 16:20. ¿Dudas? Llamanos al " +
            "018000931987. Estamos cerca."

    @Test
    fun `transferencia a otra cuenta`() {
        val m = SmsParser.parse(smsCuenta)!!
        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, m.tipo)
        assertEquals(TipoInstrumento.CUENTA, m.tipoInstrumento)
        assertEquals("1234", m.last4)
        assertEquals(4500.0, m.valor, 0.001)
        assertEquals("Cuenta *00600001111", m.contraparte)
        assertEquals(epoch("2026-07-27T16:20"), m.fechaHora)
    }

    @Test
    fun `una transferencia de salida reduce el saldo`() {
        assertEquals(-1, SmsParser.parse(smsCuenta)!!.tipo.signo)
    }

    // El mismo formato pero con la cuenta de origen sin asterisco. Es la variante
    // que el banco empezó a mandar y que antes acababa en la bandeja.
    private val smsCuentaSinAsterisco =
        "Bancolombia: Transferiste \$6,200.00 desde tu cuenta 7462 a la cuenta " +
            "*1234567890 el 03/08/2026 a las 18:13. ¿Dudas? Llamanos al " +
            "018000931987. Estamos cerca."

    @Test
    fun `transferencia con la cuenta de origen sin asterisco`() {
        val m = SmsParser.parse(smsCuentaSinAsterisco)!!
        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, m.tipo)
        assertEquals(TipoInstrumento.CUENTA, m.tipoInstrumento)
        assertEquals("7462", m.last4)
        assertEquals(6200.0, m.valor, 0.001)
        assertEquals("Cuenta *1234567890", m.contraparte)
        assertEquals(epoch("2026-08-03T18:13"), m.fechaHora)
    }

    // --- Patrón D: transferencia entrante ---

    private val smsEntrante =
        "Bancolombia: Juan, recibiste una transferencia de CARLOS PEREZ RAMIREZ " +
            "por \$40,000.00 en tu cuenta *1234 conectada a la llave 1000000001 " +
            "el 31/07/26 a las 17:08. Con llaves es de una y gratis. " +
            "Dudas al 018000912345."

    @Test
    fun `transferencia entrante`() {
        val m = SmsParser.parse(smsEntrante)!!
        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, m.tipo)
        assertEquals(TipoInstrumento.CUENTA, m.tipoInstrumento)
        assertEquals("1234", m.last4)
        assertEquals(40000.0, m.valor, 0.001)
        assertEquals("CARLOS PEREZ RAMIREZ", m.contraparte)
        assertEquals(epoch("2026-07-31T17:08"), m.fechaHora)
    }

    @Test
    fun `una transferencia entrante aumenta el saldo`() {
        assertEquals(1, SmsParser.parse(smsEntrante)!!.tipo.signo)
    }

    // --- Discriminación entre patrones ---

    @Test
    fun `entrante y saliente no se confunden pese a compartir palabras`() {
        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, SmsParser.parse(smsEntrante)!!.tipo)
        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, SmsParser.parse(smsLlave)!!.tipo)
        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, SmsParser.parse(smsCuenta)!!.tipo)
    }

    @Test
    fun `la misma cuenta se reconoce en los tres mensajes de cuenta`() {
        assertEquals("1234", SmsParser.parse(smsLlave)!!.last4)
        assertEquals("1234", SmsParser.parse(smsCuenta)!!.last4)
        assertEquals("1234", SmsParser.parse(smsEntrante)!!.last4)
    }

    // --- Mensajes que NO deben producir un movimiento ---

    @Test
    fun `un mensaje informativo del banco no es un movimiento`() {
        assertNull(
            SmsParser.parse(
                "Bancolombia: Tu clave dinamica es 483920. No la compartas con nadie."
            )
        )
    }

    @Test
    fun `un mensaje ajeno al banco no se interpreta`() {
        assertNull(SmsParser.parse("Hola, nos vemos a las 5 en el centro"))
    }

    // --- Filtro previo: qué llega siquiera a intentarse ---

    @Test
    fun `solo los mensajes del banco entran al parser`() {
        assertTrue(SmsParser.esDelBanco("890255", smsCompra))
        assertTrue(SmsParser.esDelBanco("Bancolombia", "cualquier texto"))
        // Un SMS personal no debe terminar guardado en la bandeja de no reconocidos.
        assertFalse(SmsParser.esDelBanco("+573001234567", "Hola, llego tarde"))
    }

    // --- Robustez de formato ---

    @Test
    fun `el SMS multiparte llega con saltos de linea`() {
        val partido = smsCompra.replace(" el 31/07/2026", "\nel 31/07/2026")
        assertNotNull(SmsParser.parse(partido))
    }

    @Test
    fun `acepta año de dos y de cuatro digitos`() {
        // 28/07/26 en el de llave, 27/07/2026 en el de cuenta.
        assertEquals(epoch("2026-07-28T15:15"), SmsParser.parse(smsLlave)!!.fechaHora)
        assertEquals(epoch("2026-07-27T16:20"), SmsParser.parse(smsCuenta)!!.fechaHora)
    }

    // --- Ingresos: los formatos que dejaban la cuenta solo con salidas ---

    @Test
    fun `una transferencia recibida con el monto antes del remitente`() {
        // El banco alterna el orden y escribe la cuenta con dos asteriscos.
        // Sin este formato, tres ingresos de 30 días no entraban.
        val sms = "Bancolombia: Recibiste una transferencia por $214,260 de ANA HENAO " +
            "en tu cuenta **7462, el 31/08/2026 a las 16:41. Si tienes dudas, hablemos: 018000931987."

        val m = SmsParser.parse(sms)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, m.tipo)
        assertEquals(TipoInstrumento.CUENTA, m.tipoInstrumento)
        assertEquals("7462", m.last4)
        assertEquals(214_260.0, m.valor, 0.01)
        assertEquals("ANA HENAO", m.contraparte)
        assertEquals(epoch("2026-08-31T16:41"), m.fechaHora)
    }

    @Test
    fun `la nomina entra aunque el banco no diga el numero de cuenta`() {
        val sms = "Bancolombia: Recibiste un pago de Nomina de GLOBAL MVM SAS por " +
            "$3,094,561.00 en tu cuenta de Ahorros el 28/08/2026 a las 09:44. " +
            "Si tienes dudas, llamanos al 018000931987. A tu lado siempre."

        val m = SmsParser.parse(sms)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, m.tipo)
        assertEquals(null, m.last4)
        assertEquals(3_094_561.0, m.valor, 0.01)
        assertEquals("GLOBAL MVM SAS", m.contraparte)
    }

    @Test
    fun `un pago de proveedor tambien es un ingreso`() {
        val sms = "Bancolombia: Recibiste un pago PROVEEDOR de SEG DE VIDA SUR por " +
            "$20,206.00 en tu cuenta de Ahorros el 21/08/2026 a las 13:47."

        val m = SmsParser.parse(sms)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, m.tipo)
        assertEquals(20_206.0, m.valor, 0.01)
        assertEquals("SEG DE VIDA SUR", m.contraparte)
    }

    @Test
    fun `los dos ordenes de la transferencia recibida conviven`() {
        // El formato viejo, con el remitente antes del monto, sigue funcionando.
        val viejo = "Bancolombia: Mateo, recibiste una transferencia de Santiago Alexander " +
            "Gomez Salazar por $39,400.00 en tu cuenta *7462 conectada a la llave " +
            "1000295140 el 19/08/26 a las 21:00."

        val m = SmsParser.parse(viejo)!!

        assertEquals(TipoMovimiento.TRANSFERENCIA_ENTRADA, m.tipo)
        assertEquals(39_400.0, m.valor, 0.01)
        assertEquals("Santiago Alexander Gomez Salazar", m.contraparte)
    }
}
