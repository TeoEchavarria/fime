package com.fime.domain.simulador

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * La reconstrucción hacia atrás no se apoya en ningún recibo: el banco reporta
 * un abono por corte, no cuánto de él fue a cada compra. Lo que la hace
 * defendible es que las dos mitades cierren contra el total de la vida de la
 * deuda; si no cerraran, sería una cifra inventada con aire de dato.
 */
class DetalleObligacionTest {

    /** Nevera: 36 cuotas de $100.000 al 2 %, hoy entrando en la 5. */
    private val nevera = Obligacion(
        id = 1,
        descripcion = "ALKOSTO NEVERA",
        valorOriginal = 3_600_000.0,
        instrumentoId = 1,
        cuotaCapital = 100_000.0,
        cuotasRestantes = 32,
        tasaMensual = 0.02,
        cuotasTotales = 36,
    )

    private val detalle = DetalleObligacion(nevera)

    @Test
    fun `sabe cuantas cuotas quedaron atras`() {
        assertEquals(4, detalle.cuotasPagadas)
        assertEquals(5, detalle.cuotaEnCurso)
        assertEquals(400_000.0, detalle.capitalPagado, 0.01)
    }

    /**
     * Las cuatro cuotas ya cobradas causaron interés sobre saldos de 36, 35, 34
     * y 33 cuotas de capital: 138 × $100.000 × 2 %.
     */
    @Test
    fun `reconstruye el interes ya causado con la formula del plan`() {
        assertEquals(276_000.0, detalle.interesPagado, 0.01)
    }

    /**
     * La prueba que hace verificable la reconstrucción: lo pagado más lo
     * pendiente tiene que dar el interés de toda la vida de la compra,
     * `i · c · N(N+1)/2`.
     */
    @Test
    fun `lo pagado y lo pendiente suman el interes de toda la vida`() {
        val vidaCompleta = 0.02 * 100_000.0 * 36 * 37 / 2

        assertEquals(
            vidaCompleta,
            detalle.interesPagado + detalle.interesPendiente,
            0.01,
        )
    }

    @Test
    fun `dice lo que falta y lo que termina costando`() {
        assertEquals(3_200_000.0, detalle.capitalPendiente, 0.01)
        assertEquals(
            detalle.capitalPendiente + detalle.interesPendiente,
            detalle.faltaPorPagar,
            0.01,
        )
        // La compra costaba $3.600.000; con intereses termina en $4.932.000.
        assertEquals(3_600_000.0, detalle.capitalTotal, 0.01)
        assertEquals(4_932_000.0, detalle.costoTotal, 0.01)
        assertEquals(0.37, detalle.sobrecosto, 0.005)
    }

    /** Sin plazo conocido no hay pasado que reconstruir, y no se inventa uno. */
    @Test
    fun `sin plazo no reconstruye nada hacia atras`() {
        val sinPlazo = DetalleObligacion(nevera.copy(cuotasTotales = null))

        assertEquals(0, sinPlazo.cuotasPagadas)
        assertEquals(0.0, sinPlazo.interesPagado, 0.01)
        assertNull(sinPlazo.plazo)
    }

    /**
     * Pagar más al mes acorta el plazo y baja el interés. El signo importa: la
     * cuota sube (negativo sería alivio) y el interés cae.
     */
    @Test
    fun `pagar mas al mes acorta el plazo y ahorra intereses`() {
        val cambio = detalle.siPagara(400_000.0)!!

        assertTrue(cambio.propuesta.cuotasRestantes < nevera.cuotasRestantes)
        assertTrue(cambio.deltaInteres < 0)
        assertTrue(cambio.deltaCuota > 0)
        // El capital pendiente no cambia: se reparte distinto.
        assertEquals(
            nevera.saldoPendiente,
            cambio.propuesta.saldoPendiente,
            0.01,
        )
    }

    /**
     * Con una cuota que no cubre ni el interés del mes la deuda es perpetua.
     * Devolver un plazo enorme lo disfrazaría de plan.
     */
    @Test
    fun `una cuota que no cubre el interes no es un plan`() {
        assertEquals(64_000.0, detalle.montoMinimoUtil, 0.01)
        assertNull(detalle.siPagara(64_000.0))
        assertNull(detalle.siPagara(50_000.0))
        assertNull(detalle.siPagara(0.0))
    }

    /**
     * El plazo se redondea hacia arriba, así que la cuota resultante queda por
     * **debajo** del monto ofrecido, nunca por encima: proponer girar más de lo
     * que el usuario dijo que podía es la forma de que el plan no se cumpla.
     * La holgura no pasa de una cuota de capital.
     */
    @Test
    fun `el plan propuesto nunca pide mas de lo que se ofrecio`() {
        listOf(150_000.0, 300_000.0, 500_000.0, 1_000_000.0).forEach { ofrecido ->
            val propuesta = detalle.siPagara(ofrecido)!!.propuesta

            assertTrue(
                "Con $ofrecido pedía ${propuesta.primeraCuota}",
                propuesta.primeraCuota <= ofrecido + 0.01,
            )
            assertTrue(
                "Con $ofrecido se quedaba en ${propuesta.primeraCuota}",
                propuesta.primeraCuota > ofrecido - propuesta.cuotaCapital,
            )
        }
    }
}
