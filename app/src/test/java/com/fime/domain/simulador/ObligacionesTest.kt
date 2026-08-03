package com.fime.domain.simulador

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La lista de deudas activas de la tarjeta tiene que coincidir con la que muestra
 * la app del banco en "Tus movimientos". Los casos vienen de la Visa *5678.
 */
class ObligacionesTest {

    private val tasa = 0.021285

    private fun compra(
        id: Long,
        descripcion: String,
        valor: Double,
        cuotaActual: Int?,
        cuotaTotal: Int?,
        valorCuota: Double? = cuotaTotal?.let { valor / it },
    ) = Movimiento(
        id = id,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = 0L,
        valor = valor,
        contraparte = descripcion,
        cuotaActual = cuotaActual,
        cuotaTotal = cuotaTotal,
        valorCuota = valorCuota,
        fuente = FuenteMovimiento.EXTRACTO,
    )

    @Test
    fun `una compra a una cuota no es una deuda activa`() {
        // "AUTOSERVICIO EL BOSQUE · 1 cuota": se paga y se acabó.
        val m = compra(1, "AUTOSERVICIO EL BOSQUE", 12_800.0, cuotaActual = 1, cuotaTotal = 1)
        assertNull(Obligaciones.deMovimiento(m, tasa))
    }

    @Test
    fun `una compra ya terminada de pagar sale de la lista`() {
        val m = compra(1, "RAPPI COLOMBIA*DL", 16_700.0, cuotaActual = 4, cuotaTotal = 3)
        assertNull(Obligaciones.deMovimiento(m, tasa))
    }

    @Test
    fun `un abono sin plan de cuotas no es una deuda`() {
        val m = compra(1, "PAGO PSE", 500_000.0, cuotaActual = null, cuotaTotal = null)
        assertNull(Obligaciones.deMovimiento(m, tasa))
    }

    @Test
    fun `la cuota que va corriendo se conserva`() {
        // DECATHLON a 13 cuotas, va en la 2.
        val m = compra(1, "DECATHLON VIVA ENVIGAD", 335_000.0, cuotaActual = 2, cuotaTotal = 13)
        val o = Obligaciones.deMovimiento(m, tasa)!!

        assertEquals(13, o.cuotasTotales)
        assertEquals(2, o.cuotaActual)
        assertEquals("Le faltan 12 incluyendo la de este mes", 12, o.cuotasRestantes)
    }

    @Test
    fun `las deudas se ordenan por lo que queda pendiente`() {
        val movs = listOf(
            compra(1, "GOOGLE *Bumble Dating", 29_900.0, 1, 36),
            compra(2, "AEROLINEA 4000000001", 554_400.0, 2, 13),
            compra(3, "AUTOSERVICIO EL BOSQUE", 12_800.0, 1, 1),
        )

        val activas = Obligaciones.activas(movs, tasa)

        assertEquals("La de 1 cuota queda fuera", 2, activas.size)
        assertEquals("AEROLINEA 4000000001", activas.first().descripcion)
    }

    @Test
    fun `la cuota del proximo mes es capital mas interes del saldo vivo`() {
        val m = compra(1, "AEROLINEA 4000000001", 554_400.0, 1, 13)
        val o = Obligaciones.deMovimiento(m, tasa)!!

        // 42.646 de capital + 2,1285 % sobre los 554.400 pendientes.
        assertEquals(554_400.0 / 13 + tasa * 554_400.0, o.primeraCuota, 0.01)
    }

    // --- Cambiar el número de cuotas ---

    @Test
    fun `estirar el plazo baja la cuota y sube el interes`() {
        val m = compra(1, "AEROLINEA 4000000001", 554_400.0, 1, 13)
        val o = Obligaciones.deMovimiento(m, tasa)!!

        val c = Obligaciones.rediferir(o, nuevoPlazo = 36)!!

        assertTrue("La cuota baja", c.deltaCuota < 0)
        assertTrue("El interés sube", c.deltaInteres > 0)
        assertEquals("El capital pendiente no cambia", o.saldoPendiente, c.propuesta.saldoPendiente, 0.01)
    }

    @Test
    fun `acortar el plazo sube la cuota y ahorra intereses`() {
        val m = compra(1, "GOOGLE *Bumble Dating", 29_900.0, 1, 36)
        val o = Obligaciones.deMovimiento(m, tasa)!!

        val c = Obligaciones.rediferir(o, nuevoPlazo = 6)!!

        assertTrue(c.deltaCuota > 0)
        assertTrue(c.deltaInteres < 0)
        assertNull("No hay alivio que comprar", c.costoPorPesoDeAlivio)
    }

    @Test
    fun `el costo del alivio se expresa por peso`() {
        val m = compra(1, "AEROLINEA 4000000001", 554_400.0, 1, 13)
        val o = Obligaciones.deMovimiento(m, tasa)!!

        val c = Obligaciones.rediferir(o, nuevoPlazo = 36)!!
        val costo = c.costoPorPesoDeAlivio!!

        assertEquals(c.deltaInteres / -c.deltaCuota, costo, 0.0001)
        assertTrue("Estirar de 13 a 36 cuesta pero no es absurdo", costo in 0.5..20.0)
    }

    @Test
    fun `reprogramar a la tasa de hoy se cobra sobre la nueva tasa`() {
        val m = compra(1, "AEROLINEA 4000000001", 554_400.0, 1, 13)
        val vieja = Obligaciones.deMovimiento(m, tasaMensual = 0.015)!!

        val mismaTasa = Obligaciones.rediferir(vieja, 24)!!
        val reprecio = Obligaciones.rediferir(vieja, 24, tasaNueva = tasa)!!

        assertTrue(
            "Ignorar la re-tarifación subestima el costo",
            reprecio.deltaInteres > mismaTasa.deltaInteres,
        )
    }

    @Test
    fun `un plazo de cero no se simula`() {
        val m = compra(1, "AEROLINEA 4000000001", 554_400.0, 1, 13)
        val o = Obligaciones.deMovimiento(m, tasa)!!

        assertNull(Obligaciones.rediferir(o, nuevoPlazo = 0))
    }
}
