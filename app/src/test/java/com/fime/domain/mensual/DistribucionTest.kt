package com.fime.domain.mensual

import com.fime.data.db.entity.Categoria
import com.fime.domain.simulador.ClaseProducto
import com.fime.domain.simulador.CreditoFrances
import com.fime.domain.simulador.DesglosePago
import com.fime.domain.simulador.Obligacion
import com.fime.domain.simulador.Portafolio
import com.fime.domain.simulador.ProductoEnPlan
import com.fime.domain.simulador.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

/**
 * El reparto por categorías responde "en qué se me fue". Lo que hay que
 * proteger es que no se pierda ni se invente un peso por el camino: si las
 * tajadas no suman el total, los porcentajes mienten.
 */
class DistribucionTest {

    private fun compra(
        id: Long,
        descripcion: String,
        cuota: Double,
        restantes: Int,
        categoria: Long,
        tasa: Double = 0.02,
    ) = Obligacion(
        id = id,
        descripcion = descripcion,
        valorOriginal = cuota * restantes,
        instrumentoId = 1,
        cuotaCapital = cuota,
        cuotasRestantes = restantes,
        tasaMensual = tasa,
        cuotasTotales = restantes,
        categoriaId = categoria,
    )

    private val mercado = compra(1, "EXITO", 100_000.0, 10, Categoria.ALIMENTACION)
    private val llantas = compra(2, "LLANTAS", 50_000.0, 4, Categoria.TRANSPORTE)

    private val tarjeta = ProductoEnPlan(
        instrumentoId = 1,
        nombre = "Visa",
        clase = ClaseProducto.TARJETA,
        cargosFijos = 15_000.0,
    )

    private fun plan() = CalendarioMensual.mes(
        portafolio = Portafolio(
            snapshot = Snapshot(obligaciones = listOf(mercado, llantas)),
            desglose = DesglosePago.VACIO,
            deudaTotal = 1_200_000.0,
            faltaDeEsteCorte = 0.0,
            productos = listOf(tarjeta),
        ),
        desplazamiento = 0,
        hoy = YearMonth.of(2026, 8),
        zona = ZoneId.of("America/Bogota"),
    )

    @Test
    fun `las tajadas del mes suman exactamente la cuota del mes`() {
        val mes = plan()
        val distribucion = Distribucion.delMes(mes)

        assertEquals(mes.total, distribucion.total, 0.01)
        assertEquals(1f, distribucion.tajadas.sumOf { distribucion.fraccion(it).toDouble() }
            .toFloat(), 0.001f)
    }

    /**
     * El interés de una compra va con la compra. Sacarlo a un cajón aparte haría
     * que Alimentación pareciera más barata de lo que de verdad cuesta.
     */
    @Test
    fun `el interes de una compra pesa en su propia categoria`() {
        val distribucion = Distribucion.delMes(plan())
        val alimentacion = distribucion.tajadas.single {
            it.categoriaId == Categoria.ALIMENTACION
        }

        // $100.000 de capital + 2 % sobre el millón que queda vivo.
        assertEquals(120_000.0, alimentacion.monto, 0.01)
        assertEquals(20_000.0, alimentacion.costoFinanciero, 0.01)
        assertEquals(100_000.0, alimentacion.capital, 0.01)
    }

    /** La cuota de manejo no viene de ningún comercio: cae en Varios. */
    @Test
    fun `los cargos sin comercio caen en varios`() {
        val varios = Distribucion.delMes(plan()).tajadas.single {
            it.categoriaId == Categoria.VARIOS
        }

        assertEquals(15_000.0, varios.monto, 0.01)
        // Un cargo fijo no baja la deuda ni un peso: es costo puro.
        assertEquals(15_000.0, varios.costoFinanciero, 0.01)
        assertEquals(0.0, varios.capital, 0.01)
    }

    @Test
    fun `las tajadas van de mayor a menor`() {
        val montos = Distribucion.delMes(plan()).tajadas.map { it.monto }

        assertEquals(montos.sortedDescending(), montos)
    }

    /**
     * En la vista global el "costo" es el interés que **falta** por causarse:
     * es lo único que todavía se puede evitar abonando.
     */
    @Test
    fun `el reparto global incluye el interes que falta por causarse`() {
        val portafolio = Portafolio(
            snapshot = Snapshot(
                obligaciones = listOf(mercado, llantas),
                creditos = listOf(
                    CreditoFrances(
                        id = 7,
                        descripcion = "Libre inversión",
                        saldoCapital = 5_000_000.0,
                        tasaMensual = 0.015,
                        cuotaTotal = 500_000.0,
                        categoriaId = Categoria.PERSONAL,
                    ),
                ),
            ),
            desglose = DesglosePago.VACIO,
            deudaTotal = 6_200_000.0,
            faltaDeEsteCorte = 0.0,
        )

        val distribucion = Distribucion.deLaDeuda(portafolio)
        val alimentacion = distribucion.tajadas.single {
            it.categoriaId == Categoria.ALIMENTACION
        }

        assertEquals(mercado.saldoPendiente + mercado.interesRemanente, alimentacion.monto, 0.01)
        assertEquals(mercado.interesRemanente, alimentacion.costoFinanciero, 0.01)

        // El crédito lleva su propia etiqueta, no la de las compras.
        assertTrue(distribucion.tajadas.any { it.categoriaId == Categoria.PERSONAL })
    }

    @Test
    fun `una distribucion vacia no rompe los porcentajes`() {
        assertEquals(0.0, Distribucion.VACIA.total, 0.0)
        assertTrue(Distribucion.VACIA.tajadas.isEmpty())
    }
}
