package com.fime.domain.simulador

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * El capital que queda lo dice el banco, no la etiqueta "n/m".
 *
 * Los casos son de la Gold *3480 en el corte del 15 de septiembre de 2026, donde
 * varias compras rediferidas conservaban su etiqueta pero tenían menos capital
 * vivo del que sugerían: la suma de `saldoPendiente` del extracto más el pago
 * mínimo daba exactamente el pago total, y la de `cuota × restantes` se pasaba en
 * $700.569.
 */
class ObligacionesSaldoDelBancoTest {

    private val tasa = 0.021285

    private fun delExtracto(
        descripcion: String,
        valor: Double,
        cuotaActual: Int,
        cuotaTotal: Int,
        valorCuota: Double,
        saldoPendiente: Double?,
        conciliado: Boolean = true,
        fuente: FuenteMovimiento = FuenteMovimiento.EXTRACTO,
    ) = Movimiento(
        id = 1,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = 0L,
        valor = valor,
        contraparte = descripcion,
        cuotaActual = cuotaActual,
        cuotaTotal = cuotaTotal,
        valorCuota = valorCuota,
        saldoPendiente = saldoPendiente,
        fuente = fuente,
        conciliado = conciliado,
    )

    @Test
    fun `si la etiqueta y el saldo coinciden nada cambia`() {
        // BOLD Punto Vet a 12 cuotas, va en la 8: 4 cuotas de 41.750 = 167.000.
        val m = delExtracto("BOLD*Punto Vet", 501_000.0, 8, 12, 41_750.0, 167_000.0)

        val sinPagar = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 0)!!
        assertEquals(5, sinPagar.cuotasRestantes)
        assertEquals(41_750.0, sinPagar.cuotaCapital, 0.01)

        val pagada = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 1)!!
        assertEquals(4, pagada.cuotasRestantes)
        assertEquals(167_000.0, pagada.saldoPendiente, 0.01)
    }

    @Test
    fun `el saldo del banco manda sobre la etiqueta cuando hay menos capital`() {
        // SATENA 3/13: la etiqueta dice 10 cuotas más, el banco solo 8 de 46.200.
        val m = delExtracto("SATENA", 554_400.0, 3, 13, 46_200.0, 369_600.0)

        val pagada = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 1)!!
        assertEquals(8, pagada.cuotasRestantes)
        assertEquals(369_600.0, pagada.saldoPendiente, 0.01)

        // Sin pagar el corte, la cuota que ese corte facturó todavía se debe.
        val sinPagar = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 0)!!
        assertEquals(9, sinPagar.cuotasRestantes)
        assertEquals(415_800.0, sinPagar.saldoPendiente, 0.01)
    }

    @Test
    fun `un saldo que no es multiplo de la cuota se reparte sin inventar capital`() {
        // BOLD Punto Vet a 42 cuotas: 1.369.578,72 / 47.460,65 = 28,857 cuotas.
        val m = delExtracto("BOLD*Punto Vet", 2_929_000.0, 8, 42, 47_460.65, 1_369_578.72)

        val o = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 1)!!
        assertEquals(29, o.cuotasRestantes)
        // Capital exacto del banco, no 29 × 47.460,65 = 1.376.358.
        assertEquals(1_369_578.72, o.saldoPendiente, 0.01)
    }

    @Test
    fun `la ultima cuota parcial cuenta como una sola`() {
        // HOMECENTER BELLO: queda 21.633 de una cuota de 32.450.
        val m = delExtracto("HOMECENTER BELLO", 194_700.0, 4, 5, 32_450.0, 21_633.33)

        val o = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 1)!!
        assertEquals(1, o.cuotasRestantes)
        assertEquals(21_633.33, o.saldoPendiente, 0.01)
    }

    @Test
    fun `sin saldo del banco se sigue la etiqueta`() {
        // Lo que entra por SMS no trae saldo: no hay nada con qué contrastar.
        val m = delExtracto(
            "UNIV NACIONAL", 283_090.0, 1, 6, 47_181.67, saldoPendiente = null,
            conciliado = false, fuente = FuenteMovimiento.SMS,
        )

        val o = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 0)!!
        assertEquals(6, o.cuotasRestantes)
        assertEquals(47_181.67, o.cuotaCapital, 0.01)
    }

    @Test
    fun `una compra sin capital vivo despues de pagar el corte sale de la lista`() {
        val m = delExtracto("RAPPI", 18_018.0, 3, 3, 6_006.0, 0.0)

        assertNull(Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 1))
        // Sin pagar, esa ultima cuota todavia se debe.
        assertNotNull(Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 0))
    }
    @Test
    fun `una compra aun sin facturar no descuenta el corte que se pago`() {
        // BOLD*HUGGER, 3 cuotas, del 18 de septiembre: el corte del 15 ya estaba cerrado.
        val m = delExtracto(
            "BOLD*HUGGER ISLAND", 133_100.0, 1, 3, 44_366.67, saldoPendiente = null,
            conciliado = false,
        )

        val o = Obligaciones.deMovimiento(m, tasa, cuotasYaPagadas = 1)!!
        assertEquals(3, o.cuotasRestantes)
        assertEquals(133_100.0, o.saldoPendiente, 0.05)
    }
}
