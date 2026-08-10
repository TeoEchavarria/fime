package com.fime.domain.simulador

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val ZONA: ZoneId = ZoneId.of("America/Bogota")

private fun fecha(anio: Int, mes: Int, dia: Int): Long =
    LocalDate.of(anio, mes, dia).atStartOfDay(ZONA).toInstant().toEpochMilli()

/**
 * El extracto congela `cuotaActual` en la fecha de corte. Si el corte se pagó
 * después, esa cuota ya no se debe, y seguir contándola descuadra el plan.
 *
 * Salió de la Gold real: el corte del 15/07 vencía el 3/08 y se pagó el 31/07.
 * El capital repartido en cuotas daba $4.849.179 contra un saldo derivado de
 * $4.291.667 —más deuda en cuotas que deuda total—, la diferencia se recortaba
 * a cero y los $496.400 de compras sin facturar desaparecían del plan.
 *
 * Aquí se reproduce la **estructura** con cifras redondas para que cada paso se
 * pueda seguir a mano:
 *
 *     Facturado en el corte   700.000  = 500.000 en cuotas + 200.000 a una cuota
 *     Mínimo exigido          300.000  = 100.000 de cuota  + 200.000 a una cuota
 *     Compras sin facturar     60.000
 *     Deuda derivada          460.000  = 700.000 + 60.000 − 300.000
 */
class CorteYaPagadoTest {

    private val gold = Instrumento(
        id = 1,
        tipo = TipoInstrumento.TARJETA_CREDITO,
        alias = "Gold",
        last4 = "0135",
        cupoTotal = 10_000_000.0,
        tasaMensual = 0.021285,
    )

    private val extracto = Statement(
        id = 1,
        instrumentoId = 1,
        periodoInicio = fecha(2026, 6, 16),
        periodoFin = fecha(2026, 7, 15),
        pagarAntesDe = fecha(2026, 8, 3),
        pagoMinimo = 300_000.0,
        pagoTotal = 700_000.0,
        saldoTotal = 700_000.0,
        otrosCargos = 0.0,
    )

    /** A 12 cuotas de $100.000, en la 8 según el corte: le quedan 5 contándola. */
    private val diferida = Movimiento(
        id = 100,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = fecha(2026, 1, 10),
        valor = 1_200_000.0,
        contraparte = "ALKOSTO NEVERA",
        cuotaActual = 8,
        cuotaTotal = 12,
        valorCuota = 100_000.0,
        fuente = FuenteMovimiento.EXTRACTO,
        conciliado = true,
    )

    /** Comprada después del corte: el banco todavía no la ha facturado. */
    private val sinFacturar = Movimiento(
        id = 50,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = fecha(2026, 7, 20),
        valor = 60_000.0,
        contraparte = "EXITO POBLADO",
        fuente = FuenteMovimiento.SMS,
        conciliado = false,
    )

    private val pagoDelCorte = Movimiento(
        id = 60,
        instrumentoId = 1,
        tipo = TipoMovimiento.ABONO,
        fechaHora = fecha(2026, 7, 31),
        valor = 300_000.0,
        contraparte = "Pago",
        fuente = FuenteMovimiento.EXTRACTO,
    )

    private fun portafolio(movimientos: List<Movimiento>) = ConstructorPortafolio.construir(
        productos = listOf(gold),
        movimientos = movimientos,
        extractos = listOf(extracto),
        hoy = fecha(2026, 8, 6),
    )

    private val pagado get() = portafolio(listOf(diferida, sinFacturar, pagoDelCorte))
    private val pendiente get() = portafolio(listOf(diferida, sinFacturar))

    /**
     * El síntoma que se vio en pantalla. Más deuda repartida en cuotas que deuda
     * total no es un redondeo: es una cuota contada dos veces.
     */
    @Test
    fun `pagado el corte, el capital en cuotas no supera la deuda del producto`() {
        val resultado = pagado
        val capitalEnCuotas = resultado.snapshot.obligaciones
            .filter { (it.cuotasTotales ?: 0) > 1 }
            .sumOf { it.saldoPendiente }

        assertEquals(460_000.0, resultado.deudaTotal, 0.01)
        assertEquals(400_000.0, capitalEnCuotas, 0.01)
        assertTrue(capitalEnCuotas <= resultado.deudaTotal + 0.01)
    }

    /**
     * Lo que se perdía: al recortar a cero una diferencia negativa, las compras
     * posteriores al corte desaparecían del plan. Son deuda real que el próximo
     * corte va a cobrar completa.
     */
    @Test
    fun `las compras sin facturar siguen en el plan despues de pagar el corte`() {
        val aUnaCuota = pagado.snapshot.obligaciones
            .filter { it.cuotasRestantes == 1 }
            .sumOf { it.saldoPendiente }

        assertEquals(60_000.0, aUnaCuota, 0.01)
    }

    /** Pagado el corte, la siguiente cuota es la 9, no la 8 otra vez. */
    @Test
    fun `pagado el corte el plan arranca en la cuota siguiente`() {
        val laDiferida = pagado.snapshot.obligaciones.first { it.cuotasTotales == 12 }

        assertEquals(4, laDiferida.cuotasRestantes)
        assertEquals(9, laDiferida.cuotaActual)
    }

    /** Sin pagar el corte nada cambia: la cuota 8 sigue debiéndose. */
    @Test
    fun `sin pagar el corte la cuota vigente sigue pendiente`() {
        val resultado = pendiente
        val laDiferida = resultado.snapshot.obligaciones.first { it.cuotasTotales == 12 }

        assertEquals(5, laDiferida.cuotasRestantes)
        assertEquals(8, laDiferida.cuotaActual)
        // Aquí lo no diferido son los $200.000 facturados más los $60.000 nuevos.
        assertEquals(760_000.0, resultado.deudaTotal, 0.01)
        assertEquals(
            260_000.0,
            resultado.snapshot.obligaciones
                .filter { it.cuotasRestantes == 1 }
                .sumOf { it.saldoPendiente },
            0.01,
        )
    }

    /**
     * El ancla que necesita la vista mensual: con el corte de agosto pagado, la
     * primera cuota que proyecta el modelo es la de septiembre.
     */
    @Test
    fun `el producto recuerda si su corte ya se pago`() {
        val conPago = pagado.productos.single()

        assertTrue(conPago.cortePagado)
        assertEquals(fecha(2026, 7, 15), conPago.ultimoCorte)
        assertFalse(pendiente.productos.single().cortePagado)
    }
}
