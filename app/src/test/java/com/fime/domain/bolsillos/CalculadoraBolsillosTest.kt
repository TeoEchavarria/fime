package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.categorias.Categorizador
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CalculadoraBolsillosTest {

    private val zona = ZoneId.of("America/Bogota")
    private val hoy = LocalDate.of(2026, 10, 25)

    private val mercado = Bolsillo(id = 1, nombre = "Mercado", tope = 800_000.0)
    private val salidas = Bolsillo(id = 2, nombre = "Salidas", tope = 200_000.0)

    private val categorias = Categoria.BASE.map {
        when (it.id) {
            Categoria.ALIMENTACION -> it.copy(bolsilloId = 1)
            Categoria.PERSONAL -> it.copy(bolsilloId = 2)
            else -> it
        }
    }

    private fun mov(
        id: Long,
        valor: Double,
        dia: Int,
        mes: Int = 10,
        contraparte: String = "D1 POBLADO",
        tipo: TipoMovimiento = TipoMovimiento.COMPRA,
        categoriaId: Long? = null,
    ) = Movimiento(
        id = id,
        instrumentoId = 1,
        tipo = tipo,
        fechaHora = LocalDate.of(2026, mes, dia).atTime(12, 0).atZone(zona).toInstant().toEpochMilli(),
        valor = valor,
        contraparte = contraparte,
        categoriaId = categoriaId,
        fuente = FuenteMovimiento.MANUAL,
    )

    private fun calcular(movs: List<Movimiento>, atras: Int = 0, bolsillos: List<Bolsillo> = listOf(mercado, salidas)) =
        CalculadoraBolsillos.calcular(
            bolsillos = bolsillos,
            categorias = categorias,
            movimientos = movs,
            categorizador = Categorizador(existentes = categorias.map { it.id }.toSet()),
            hoy = hoy,
            atras = atras,
            zona = zona,
        )

    @Test
    fun `suma lo que cae en las categorias del bolsillo dentro del periodo`() {
        val r = calcular(
            listOf(
                mov(1, 100_000.0, 3, categoriaId = Categoria.ALIMENTACION),
                mov(2, 50_000.0, 20, categoriaId = Categoria.ALIMENTACION),
                // Del mes pasado: no cuenta en el vigente.
                mov(3, 999_000.0, 30, mes = 9, categoriaId = Categoria.ALIMENTACION),
                // Categoría sin bolsillo: no cuenta en ninguno.
                mov(4, 70_000.0, 5, categoriaId = Categoria.TRANSPORTE),
            )
        )
        val m = r.single { it.bolsillo.id == 1L }
        assertEquals(150_000.0, m.gastado, 0.0)
        assertEquals(650_000.0, m.restante, 0.0)
        assertFalse(m.excedido)
        assertEquals(0.0, r.single { it.bolsillo.id == 2L }.gastado, 0.0)
    }

    @Test
    fun `atras mide el periodo anterior`() {
        val r = calcular(
            listOf(
                mov(1, 100_000.0, 3, categoriaId = Categoria.ALIMENTACION),
                mov(3, 40_000.0, 30, mes = 9, categoriaId = Categoria.ALIMENTACION),
            ),
            atras = 1,
        )
        assertEquals(40_000.0, r.single { it.bolsillo.id == 1L }.gastado, 0.0)
    }

    @Test
    fun `el ultimo dia del periodo cuenta y el primero del siguiente no`() {
        val r = calcular(
            listOf(
                mov(1, 10.0, 31, categoriaId = Categoria.ALIMENTACION),
                mov(2, 20.0, 1, mes = 11, categoriaId = Categoria.ALIMENTACION),
            ),
            bolsillos = listOf(mercado),
        )
        assertEquals(10.0, r.single().gastado, 0.0)
    }

    @Test
    fun `no cuentan abonos, ingresos, avances ni el pago de una tarjeta`() {
        val r = calcular(
            listOf(
                mov(1, 10.0, 3, tipo = TipoMovimiento.ABONO, categoriaId = Categoria.ALIMENTACION),
                mov(2, 20.0, 3, tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA, categoriaId = Categoria.ALIMENTACION),
                mov(3, 30.0, 3, tipo = TipoMovimiento.AVANCE, categoriaId = Categoria.ALIMENTACION),
                mov(
                    4, 40.0, 3, tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                    contraparte = "PAGO SUC VIRT TC VISA", categoriaId = Categoria.ALIMENTACION,
                ),
                mov(5, 5.0, 3, tipo = TipoMovimiento.TRANSFERENCIA_SALIDA, categoriaId = Categoria.ALIMENTACION),
            ),
            bolsillos = listOf(mercado),
        )
        assertEquals(5.0, r.single().gastado, 0.0)
    }

    @Test
    fun `una salida de cuenta si cuenta como gasto`() {
        assertTrue(
            CalculadoraBolsillos.esGasto(
                mov(1, 1.0, 1, tipo = TipoMovimiento.TRANSFERENCIA_SALIDA, contraparte = "Juliana Ramirez")
            )
        )
    }

    @Test
    fun `corregir la categoria de una compra la mueve de bolsillo`() {
        val r = calcular(
            listOf(mov(1, 60_000.0, 3, contraparte = "D1 POBLADO", categoriaId = Categoria.PERSONAL)),
        )
        assertEquals(0.0, r.single { it.bolsillo.id == 1L }.gastado, 0.0)
        assertEquals(60_000.0, r.single { it.bolsillo.id == 2L }.gastado, 0.0)
    }

    @Test
    fun `una regla de comercio manda sobre el clasificador`() {
        val reglas = listOf(
            ReglaCategoria(ReglaCategoria.normalizar("D1 POBLADO"), Categoria.PERSONAL)
        )
        val r = CalculadoraBolsillos.calcular(
            bolsillos = listOf(mercado, salidas),
            categorias = categorias,
            movimientos = listOf(mov(1, 60_000.0, 3, contraparte = "D1 POBLADO 4471")),
            categorizador = Categorizador(reglas, categorias.map { it.id }.toSet()),
            hoy = hoy,
            zona = zona,
        )
        assertEquals(60_000.0, r.single { it.bolsillo.id == 2L }.gastado, 0.0)
    }

    @Test
    fun `pasarse del tope se reporta sin error`() {
        val r = calcular(
            listOf(mov(1, 900_000.0, 3, categoriaId = Categoria.ALIMENTACION)),
            bolsillos = listOf(mercado),
        ).single()
        assertTrue(r.excedido)
        assertEquals(-100_000.0, r.restante, 0.0)
        assertEquals(1.125, r.fraccion, 1e-9)
    }

    @Test
    fun `reparte lo gastado por categoria de mayor a menor`() {
        val dos = categorias.map { if (it.id == Categoria.TRANSPORTE) it.copy(bolsilloId = 1) else it }
        val r = CalculadoraBolsillos.calcular(
            bolsillos = listOf(mercado),
            categorias = dos,
            movimientos = listOf(
                mov(1, 30.0, 3, categoriaId = Categoria.ALIMENTACION),
                mov(2, 70.0, 4, categoriaId = Categoria.TRANSPORTE),
            ),
            categorizador = Categorizador(existentes = dos.map { it.id }.toSet()),
            hoy = hoy,
            zona = zona,
        ).single()
        assertEquals(listOf("Transporte", "Alimentación"), r.porCategoria.map { it.first.nombre })
        assertEquals(100.0, r.gastado, 0.0)
    }
}
