package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.protocolo.Protocolo
import com.fime.protocolo.ResumenDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ConstructorDeResumenTest {

    private val zona = ZoneId.of("America/Bogota")
    private val hoy = LocalDate.of(2026, 10, 25)
    private val mercado = Bolsillo(id = 1, nombre = "Mercado", tope = 800_000.0, colorIndex = 2)
    private val categorias = Categoria.BASE.map {
        if (it.id == Categoria.ALIMENTACION) it.copy(bolsilloId = 1) else it
    }
    private val color: (Int) -> Int = { 0xFF000000.toInt() or it }

    private fun mov(
        id: Long,
        valor: Double,
        dia: Int,
        mes: Int = 10,
        tipo: TipoMovimiento = TipoMovimiento.COMPRA,
        comercio: String = "NOVAVENTA",
        categoriaId: Long? = Categoria.ALIMENTACION,
    ) = Movimiento(
        id = id,
        instrumentoId = 1,
        tipo = tipo,
        fechaHora = LocalDate.of(2026, mes, dia).atTime(9, 0).atZone(zona).toInstant().toEpochMilli(),
        valor = valor,
        contraparte = comercio,
        categoriaId = categoriaId,
        fuente = FuenteMovimiento.SMS,
    )

    @Test
    fun `el resumen trae seis periodos con el vigente primero`() {
        val r = ConstructorDeResumen.resumen(
            bolsillos = listOf(mercado),
            categorias = categorias,
            reglas = emptyList(),
            movimientos = listOf(mov(1, 100.0, 3), mov(2, 40.0, 20, mes = 9)),
            hoy = hoy,
            ahora = 7L,
            colorArgb = color,
            zona = zona,
        )
        val b = r.bolsillos.single()
        assertEquals(Protocolo.PERIODOS_PUBLICADOS, b.periodos.size)
        assertEquals("Octubre 2026", b.periodos[0].etiqueta)
        assertEquals(100.0, b.periodos[0].gastado, 0.0)
        assertEquals("Septiembre 2026", b.periodos[1].etiqueta)
        assertEquals(40.0, b.periodos[1].gastado, 0.0)
        assertEquals("Alimentación", b.periodos[0].categorias.single().nombre)
    }

    @Test
    fun `el resumen sobrevive al viaje por json`() {
        val original = ConstructorDeResumen.resumen(
            bolsillos = listOf(mercado),
            categorias = categorias,
            reglas = emptyList(),
            movimientos = listOf(mov(1, 100.0, 3)),
            hoy = hoy,
            ahora = 7L,
            colorArgb = color,
            zona = zona,
        )
        assertEquals(original, ResumenDto.desdeJson(original.toJson()))
    }

    @Test
    fun `el aviso de una compra pone el bolsillo de titulo y cuenta lo que lleva`() {
        val nueva = mov(5, 30_000.0, 25)
        val aviso = ConstructorDeResumen.aviso(
            movimiento = nueva,
            producto = "Visa *5678",
            bolsillos = listOf(mercado),
            categorias = categorias,
            reglas = emptyList(),
            movimientos = listOf(mov(1, 100_000.0, 3), nueva),
            hoy = hoy,
            colorArgb = color,
            zona = zona,
        )
        assertEquals("Mercado", aviso.destino)
        assertEquals("Alimentación", aviso.categoria)
        assertTrue(aviso.esBolsillo)
        assertEquals(130_000.0, aviso.gastado!!, 0.0)
        assertEquals(800_000.0, aviso.tope!!, 0.0)
        assertEquals("Compra", aviso.tipo)
        assertEquals(aviso, AvisoMovimientoDto.desdeJson(aviso.toJson()))
    }

    @Test
    fun `sin bolsillo el titulo es la categoria`() {
        val nueva = mov(5, 12_000.0, 25, categoriaId = Categoria.TRANSPORTE, comercio = "UBER")
        val aviso = ConstructorDeResumen.aviso(
            movimiento = nueva,
            producto = "Visa *5678",
            bolsillos = listOf(mercado),
            categorias = categorias,
            reglas = emptyList(),
            movimientos = listOf(nueva),
            hoy = hoy,
            colorArgb = color,
            zona = zona,
        )
        assertEquals("Transporte", aviso.destino)
        assertFalse(aviso.esBolsillo)
        assertNull(aviso.gastado)
        assertNull(aviso.tope)
        assertEquals(aviso, AvisoMovimientoDto.desdeJson(aviso.toJson()))
    }

    @Test
    fun `un ingreso se rotula por lo que es y no se asigna a un bolsillo`() {
        val ingreso = mov(5, 2_000_000.0, 25, tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA, comercio = "Nomina")
        val aviso = ConstructorDeResumen.aviso(
            movimiento = ingreso,
            producto = "Ahorros",
            bolsillos = listOf(mercado),
            categorias = categorias,
            reglas = emptyList(),
            movimientos = listOf(ingreso),
            hoy = hoy,
            colorArgb = color,
            zona = zona,
        )
        assertEquals("Ingreso", aviso.destino)
        assertFalse(aviso.esBolsillo)
        assertNull(aviso.gastado)
    }

    @Test
    fun `solo se publican los bolsillos marcados para el reloj`() {
        val oculto = Bolsillo(id = 2, nombre = "Oculto", tope = 10.0, mostrarEnReloj = false)
        val r = ConstructorDeResumen.resumen(
            bolsillos = listOf(mercado, oculto),
            categorias = categorias,
            reglas = emptyList(),
            movimientos = emptyList(),
            hoy = hoy,
            ahora = 1L,
            colorArgb = color,
            zona = zona,
        )
        assertEquals(listOf("Mercado"), r.bolsillos.map { it.nombre })
    }

    @Test
    fun `el reloj nunca recibe mas de cinco bolsillos`() {
        val siete = (1L..7L).map { Bolsillo(id = it, nombre = "B$it", tope = 100.0) }
        val r = ConstructorDeResumen.resumen(
            bolsillos = siete,
            categorias = categorias,
            reglas = emptyList(),
            movimientos = emptyList(),
            hoy = hoy,
            ahora = 1L,
            colorArgb = color,
            zona = zona,
        )
        assertEquals(Bolsillo.MAXIMO_EN_RELOJ, r.bolsillos.size)
        assertEquals(listOf("B1", "B2", "B3", "B4", "B5"), r.bolsillos.map { it.nombre })
    }
}
