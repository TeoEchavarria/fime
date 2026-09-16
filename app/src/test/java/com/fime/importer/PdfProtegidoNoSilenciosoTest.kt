package com.fime.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Un PDF protegido nunca puede dejar al usuario sin respuesta.
 *
 * Nace de un caso real: el extracto de tarjeta de septiembre venía en PDF con un
 * cifrado que el lector rechazaba, y la app respondía pidiendo otra vez la misma
 * contraseña. Sin error y sin datos, el usuario no tenía forma de saber qué
 * pasaba ni qué hacer.
 */
class PdfProtegidoNoSilenciosoTest {

    private val recurso = "/extracto_visa_sep.pdf"

    private fun bytes(): ByteArray? =
        javaClass.getResourceAsStream(recurso)?.use { it.readBytes() }

    @Test
    fun `el extracto de tarjeta en PDF se descifra con la cedula`() {
        val b = bytes()
        assumeTrue("Falta $recurso (no se versiona por privacidad)", b != null)

        assertTrue("Debería estar cifrado", PdfDecryptor.estaCifrado(b!!))

        // Usa /R 4 con /CFM /V2 (RC4 de 128 bits). El largo de clave aparece dos
        // veces y con unidades distintas: 128 bits arriba y 16 bytes dentro del
        // filtro. Tomar la primera daba 2 bytes y se rechazaba el archivo.
        val filas = PdfTextReader.leerFilas(b, "1000295140")

        assertTrue("Debería sacar texto", filas.size > 50)
        val plano = filas.flatten().joinToString(" ")
        assertTrue("Debería verse el número de tarjeta", plano.contains("3480"))
        assertTrue("Debería verse el pago mínimo", plano.contains("1.154.666"))
    }

    @Test
    fun `los movimientos del PDF si se leen`() {
        val b = bytes()
        assumeTrue("Falta $recurso", b != null)

        val filas = PdfTextReader.leerFilas(b!!, "1000295140")
        val leido = XlsxStatementParser.leerLibro(listOf(Hoja("pdf", filas)))

        assertEquals("3480", leido.cabecera.last4)
        assertEquals(38, leido.movimientos.size)

        // La compra que el SMS no podía repartir: va a 6 cuotas, no a una.
        val posgrado = leido.movimientos.first { it.descripcion.contains("POSGRADO") }
        assertEquals(283_090.0, posgrado.valor, 0.01)
        assertEquals(6, posgrado.cuotaTotal)
        assertEquals(47_181.67, posgrado.valorCuota!!, 0.01)
    }

    @Test
    fun `una contrasena que no abre el archivo no vuelve a pedir lo mismo en silencio`() {
        // Con clave dada y el PDF aún sin abrirse, el importador tiene que
        // decirlo; pedir otra vez la contraseña deja al usuario en un bucle mudo.
        val b = bytes()
        assumeTrue("Falta $recurso", b != null)

        // Se simula el caso sin tocar la base: lo que se comprueba es que el
        // lector ya no lanza "protegido" cuando la clave es correcta.
        val filas = runCatching { PdfTextReader.leerFilas(b!!, "1000295140") }
        assertTrue("Con la clave correcta no debe decir 'protegido'", filas.isSuccess)

        val mala = runCatching { PdfTextReader.leerFilas(b!!, "0000000000") }
        assertTrue(
            "Con la clave equivocada debe ser 'contraseña incorrecta', no 'protegido'",
            mala.exceptionOrNull() is ContrasenaIncorrectaException,
        )
    }

    @Test
    fun `el resumen del extracto en PDF se lee completo`() {
        val b = bytes()
        assumeTrue("Falta $recurso", b != null)

        val filas = PdfTextReader.leerFilas(b!!, "1000295140")
        assertTrue(ExtractoTarjetaPdfParser.reconoce(filas))

        val c = ExtractoTarjetaPdfParser.leer(filas)

        assertEquals("3480", c.last4)
        // Las dos cifras con que se paga. Salen de sumar el desglose, así que
        // esto comprueba que la suma reproduce lo que el banco imprime.
        assertEquals(1_154_666.0, c.pagoMinimo, 1.0)
        assertEquals(4_634_360.0, c.pagoTotal, 1.0)
        assertTrue(ExtractoTarjetaPdfParser.apareceImpreso(filas, c.pagoMinimo))
        assertTrue(ExtractoTarjetaPdfParser.apareceImpreso(filas, c.pagoTotal))

        assertEquals(4_910_661.23, c.saldoAnterior, 0.01)
        assertEquals(1_034_354.0, c.comprasDelMes, 0.01)
        assertEquals(67_213.66, c.interesesCorrientes, 0.01)
        assertEquals(25_893.0, c.otrosCargos, 0.01)
        assertEquals(1_403_762.0, c.pagosAbonos, 0.01)
        assertEquals(8_600_000.0, c.cupoTotal!!, 1.0)
        assertEquals(3_965_640.11, c.cupoDisponible!!, 0.01)

        // La tasa que se guarda es la de las diferidas, no el 0 % de una cuota.
        assertEquals(0.021593, c.tasaMensual!!, 0.000001)
        assertEquals(0.292215, c.tasaEfectivaAnual!!, 0.000001)
    }

    @Test
    fun `las fechas del corte salen del PDF`() {
        val b = bytes()
        assumeTrue("Falta $recurso", b != null)

        val c = ExtractoTarjetaPdfParser.leer(PdfTextReader.leerFilas(b!!, "1000295140"))
        fun fecha(e: Long) = java.time.Instant.ofEpochMilli(e)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate()

        // "17 ago - 15 sep. 2026" y "oct. 05, 2026".
        assertEquals(java.time.LocalDate.of(2026, 8, 17), fecha(c.periodoInicio!!))
        assertEquals(java.time.LocalDate.of(2026, 9, 15), fecha(c.periodoFin!!))
        assertEquals(java.time.LocalDate.of(2026, 10, 5), fecha(c.pagarAntesDe!!))
    }
}
