package com.fime.domain

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Test

private const val AHORA = 1_754_000_000_000L

/**
 * Un pago mueve dinero entre dos productos. Lo que se prueba aquí es que la
 * plata salga de donde el usuario dijo, y que no salga de ningún lado cuando
 * dijo que vino de fuera.
 */
class PagoConOrigenTest {

    private val credito = Instrumento(
        id = 7,
        tipo = TipoInstrumento.CREDITO,
        alias = "Libre inversión",
        last4 = "9012",
    )

    private val ahorros = Instrumento(
        id = 1,
        tipo = TipoInstrumento.CUENTA,
        alias = "Ahorros",
        last4 = "7462",
    )

    @Test
    fun `pagar desde una cuenta genera el abono y la salida`() {
        val movimientos = PagoConOrigen.movimientos(credito, ahorros, 467_188.0, AHORA)

        assertEquals(2, movimientos.size)

        val abono = movimientos[0]
        assertEquals(credito.id, abono.instrumentoId)
        assertEquals(TipoMovimiento.ABONO, abono.tipo)
        assertEquals(FuenteMovimiento.MANUAL, abono.fuente)

        val salida = movimientos[1]
        assertEquals(ahorros.id, salida.instrumentoId)
        assertEquals(TipoMovimiento.TRANSFERENCIA_SALIDA, salida.tipo)
    }

    @Test
    fun `las dos patas valen lo mismo y se restan cada una de su producto`() {
        val (abono, salida) = PagoConOrigen.movimientos(credito, ahorros, 467_188.0, AHORA)

        assertEquals(467_188.0, abono.valor, 0.001)
        assertEquals(467_188.0, salida.valor, 0.001)
        // En el crédito baja la deuda; en la cuenta baja el disponible.
        assertEquals(-1, abono.tipo.signo)
        assertEquals(-1, salida.tipo.signo)
    }

    @Test
    fun `un pago de fuera de Fime no descuenta de ninguna cuenta`() {
        val movimientos = PagoConOrigen.movimientos(credito, origen = null, 467_188.0, AHORA)

        assertEquals(1, movimientos.size)
        assertEquals(credito.id, movimientos.single().instrumentoId)
    }

    @Test
    fun `cada linea dice contra que producto fue el pago`() {
        val (abono, salida) = PagoConOrigen.movimientos(credito, ahorros, 467_188.0, AHORA)

        assertEquals("Pago desde Ahorros", abono.contraparte)
        assertEquals("Pago Libre inversión", salida.contraparte)
    }

    @Test
    fun `ambas patas comparten la fecha para poder emparejarlas`() {
        val movimientos = PagoConOrigen.movimientos(credito, ahorros, 467_188.0, AHORA)

        assertEquals(1, movimientos.map { it.fechaHora }.distinct().size)
        assertEquals(AHORA, movimientos.first().fechaHora)
    }
}
