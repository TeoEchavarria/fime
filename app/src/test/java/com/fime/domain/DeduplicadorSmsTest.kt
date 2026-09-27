package com.fime.domain

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regresión: el 4 de octubre de 2026 una transferencia real de $11.000 a las
 * 17:06 se perdió sin rastro porque ya había otra de $11.000 ese día, a las
 * 13:41, hacia otra cuenta. El SMS entraba siempre con ordinal 0 y chocaba.
 */
class DeduplicadorSmsTest {

    private val trece41 = 1_791_139_260_000L
    private val diecisiete06 = trece41 + (3 * 60 + 25) * 60_000L

    private fun salida(
        hora: Long,
        destino: String,
        fuente: FuenteMovimiento = FuenteMovimiento.SMS,
        cuerpo: String? = "aviso a $destino a $hora",
    ) = Movimiento(
        instrumentoId = 12,
        tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
        fechaHora = hora,
        valor = 11_000.0,
        contraparte = destino,
        fuente = fuente,
        rawSms = cuerpo,
    )

    @Test
    fun `sin nada guardado el sms entra`() {
        assertTrue(Deduplicator.admiteSms(salida(trece41, "Cuenta *311"), emptyList()))
    }

    @Test
    fun `dos transferencias del mismo valor a cuentas distintas son dos`() {
        val primera = salida(trece41, "Cuenta *31100109509")
        val segunda = salida(diecisiete06, "Cuenta *1234567890")

        assertTrue(Deduplicator.admiteSms(segunda, listOf(primera)))
    }

    @Test
    fun `reprocesar la bandeja no duplica el mismo mensaje`() {
        val guardado = salida(trece41, "Cuenta *311", cuerpo = "Transferiste \$11,000")
        val repetido = salida(trece41, "Cuenta *311", cuerpo = "Transferiste \$11,000")

        assertFalse(Deduplicator.admiteSms(repetido, listOf(guardado)))
    }

    @Test
    fun `el banco avisando dos veces al mismo destino en minutos es uno`() {
        val guardado = salida(trece41, "Cuenta *311", cuerpo = "Transferiste uno")
        val eco = salida(trece41 + 60_000, "Cuenta *311", cuerpo = "Transferiste dos")

        assertFalse(Deduplicator.admiteSms(eco, listOf(guardado)))
    }

    @Test
    fun `lo que el extracto ya registro no vuelve a entrar por sms`() {
        val delExtracto = salida(trece41, "TRANSFERENCIA", fuente = FuenteMovimiento.EXTRACTO, cuerpo = null)

        assertFalse(Deduplicator.admiteSms(salida(trece41, "Cuenta *311"), listOf(delExtracto)))
    }

    @Test
    fun `lo anotado a mano tampoco se duplica por sms`() {
        val aMano = salida(trece41, "Pago", fuente = FuenteMovimiento.MANUAL, cuerpo = null)

        assertFalse(Deduplicator.admiteSms(salida(trece41, "Cuenta *311"), listOf(aMano)))
    }

    @Test
    fun `un sms ya refrescado por el extracto no tapa a un segundo evento real`() {
        // El SMS de las 13:41 ya casó con el extracto (sigue siendo fuente SMS).
        // Llega el de las 17:06: hay tantos SMS como registros ajenos? No: 1 > 0.
        val primero = salida(trece41, "Cuenta *311")

        assertTrue(Deduplicator.admiteSms(salida(diecisiete06, "Cuenta *300"), listOf(primero)))
    }

    @Test
    fun `si el extracto trae los dos el tercer aviso es un repetido`() {
        val sms = salida(trece41, "Cuenta *311")
        val delExtracto = salida(diecisiete06, "TRANSFERENCIA", fuente = FuenteMovimiento.EXTRACTO, cuerpo = null)

        assertFalse(Deduplicator.admiteSms(salida(diecisiete06, "Cuenta *300"), listOf(sms, delExtracto)))
    }
}
