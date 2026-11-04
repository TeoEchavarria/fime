package com.fime.domain.organizar

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.categorias.OrigenCategoria
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class OrganizadorTest {

    private val zona = ZoneId.of("America/Bogota")
    private val octubre = YearMonth.of(2026, 10)
    private val mercado = Bolsillo(id = 1, nombre = "Mercado", tope = 800_000.0)
    private val categorias = Categoria.BASE.map {
        if (it.id == Categoria.ALIMENTACION) it.copy(bolsilloId = 1) else it
    }

    private fun mov(
        id: Long,
        comercio: String,
        valor: Double = 10_000.0,
        tipo: TipoMovimiento = TipoMovimiento.COMPRA,
        categoria: Long? = null,
        mes: Int = 10,
        dia: Int = 5,
    ) = Movimiento(
        id = id, instrumentoId = 1, tipo = tipo,
        fechaHora = LocalDate.of(2026, mes, dia).atTime(12, 0).atZone(zona).toInstant().toEpochMilli(),
        valor = valor, contraparte = comercio, categoriaId = categoria, fuente = FuenteMovimiento.SMS,
    )

    private fun lista(
        movs: List<Movimiento>,
        reglas: List<ReglaCategoria> = emptyList(),
        mes: YearMonth? = octubre,
        pendientes: Boolean = true,
    ) = Organizador.lista(movs, categorias, reglas, listOf(mercado), mes, pendientes, zona)

    @Test
    fun `solo entran los gastos, no ingresos ni pagos de tarjeta`() {
        val r = lista(
            listOf(
                mov(1, "D1 POBLADO"),
                mov(2, "Nomina", tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA),
                mov(3, "Abono", tipo = TipoMovimiento.ABONO),
                mov(4, "PAGO SUC VIRT TC VISA", tipo = TipoMovimiento.TRANSFERENCIA_SALIDA),
                mov(5, "TRANSFERENCIAS A NEQUI", tipo = TipoMovimiento.TRANSFERENCIA_SALIDA),
            )
        )
        assertEquals(listOf(5L, 1L).toSet(), r.map { it.movimiento.id }.toSet())
    }

    @Test
    fun `por organizar excluye lo que el usuario ya decidio`() {
        val movs = listOf(mov(1, "D1 POBLADO"), mov(2, "TIENDA X", categoria = Categoria.TRANSPORTE))
        assertEquals(listOf(1L), lista(movs).map { it.movimiento.id })
        assertEquals(setOf(1L, 2L), lista(movs, pendientes = false).map { it.movimiento.id }.toSet())
    }

    @Test
    fun `filtra por mes y null es todo el historial`() {
        val movs = listOf(mov(1, "A", mes = 10), mov(2, "B", mes = 9))
        assertEquals(listOf(1L), lista(movs).map { it.movimiento.id })
        assertEquals(setOf(1L, 2L), lista(movs, mes = null).map { it.movimiento.id }.toSet())
    }

    @Test
    fun `lo mas reciente va primero`() {
        val r = lista(listOf(mov(1, "A", dia = 2), mov(2, "B", dia = 20), mov(3, "C", dia = 10)))
        assertEquals(listOf(2L, 3L, 1L), r.map { it.movimiento.id })
    }

    @Test
    fun `indica el origen de la categoria y el bolsillo que consume`() {
        val reglas = listOf(ReglaCategoria(ReglaCategoria.normalizar("TIENDA REGLA"), Categoria.ALIMENTACION))
        val r = lista(
            listOf(
                mov(1, "TIENDA REGLA"),
                mov(2, "COMERCIO DESCONOCIDO XYZ"),
                mov(3, "OTRO", categoria = Categoria.ALIMENTACION),
            ),
            reglas = reglas,
            pendientes = false,
        ).associateBy { it.movimiento.id }
        assertEquals(OrigenCategoria.REGLA, r[1L]!!.origen)
        assertEquals(OrigenCategoria.SIN_CLASIFICAR, r[2L]!!.origen)
        assertEquals(OrigenCategoria.MANUAL, r[3L]!!.origen)
        assertEquals("Mercado", r[1L]!!.bolsillo?.nombre)
        assertEquals(null, r[2L]!!.bolsillo)
        assertTrue(r[3L]!!.organizado)
    }

    @Test
    fun `las transferencias no aplican regla por comercio y las compras si`() {
        val r = lista(
            listOf(
                mov(1, "TRANSFERENCIAS A NEQUI", tipo = TipoMovimiento.TRANSFERENCIA_SALIDA),
                mov(2, "D1 POBLADO"),
            ),
        ).associateBy { it.movimiento.id }
        assertFalse(r[1L]!!.aplicaRegla)
        assertTrue(r[2L]!!.aplicaRegla)
    }

    @Test
    fun `la sugerencia aprende de lo organizado en otros meses`() {
        val historia = listOf(
            mov(10, "TRANSFERENCIAS A NEQUI", 6_000.0, TipoMovimiento.TRANSFERENCIA_SALIDA, Categoria.TRANSPORTE, mes = 8),
            mov(11, "TRANSFERENCIAS A NEQUI", 6_400.0, TipoMovimiento.TRANSFERENCIA_SALIDA, Categoria.TRANSPORTE, mes = 9),
        )
        val nuevo = mov(1, "TRANSFERENCIAS A NEQUI", 6_200.0, TipoMovimiento.TRANSFERENCIA_SALIDA)
        val r = lista(historia + nuevo)
        assertEquals(Categoria.TRANSPORTE, r.single().sugerencia?.categoriaId)
    }
}
