package com.fime.domain.organizar

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SugeridorPorHistorialTest {

    private val zona = ZoneId.of("America/Bogota")
    private var siguienteId = 1L

    private fun transferencia(
        valor: Double,
        hora: Int,
        minuto: Int = 0,
        categoria: Long? = null,
        destino: String = "TRANSFERENCIAS A NEQUI",
        dia: Int = 10,
    ) = Movimiento(
        id = siguienteId++,
        instrumentoId = 1,
        tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
        fechaHora = LocalDateTime.of(2026, 10, dia, hora, minuto).atZone(zona).toInstant().toEpochMilli(),
        valor = valor,
        contraparte = destino,
        categoriaId = categoria,
        fuente = FuenteMovimiento.SMS,
    )

    /** Un historial como el de Nequi: bus barato de mañana, almuerzo más caro al mediodía. */
    private fun historial() = listOf(
        transferencia(6_000.0, 7, 10, Categoria.TRANSPORTE),
        transferencia(6_500.0, 7, 40, Categoria.TRANSPORTE),
        transferencia(5_900.0, 18, 5, Categoria.TRANSPORTE),
        transferencia(18_000.0, 12, 30, Categoria.ALIMENTACION),
        transferencia(22_000.0, 13, 0, Categoria.ALIMENTACION),
        transferencia(15_000.0, 12, 50, Categoria.ALIMENTACION),
    )

    @Test
    fun `el mismo destino con monto y hora de bus sugiere transporte`() {
        val s = SugeridorPorHistorial.sugerir(transferencia(6_200.0, 7, 20), historial(), zona)
        assertNotNull(s)
        assertEquals(Categoria.TRANSPORTE, s!!.categoriaId)
    }

    @Test
    fun `el mismo destino con monto y hora de almuerzo sugiere alimentacion`() {
        val s = SugeridorPorHistorial.sugerir(transferencia(19_000.0, 12, 40), historial(), zona)
        assertEquals(Categoria.ALIMENTACION, s!!.categoriaId)
    }

    @Test
    fun `sin historia suficiente del destino no sugiere nada`() {
        assertNull(SugeridorPorHistorial.sugerir(transferencia(6_000.0, 7), emptyList(), zona))
        assertNull(
            SugeridorPorHistorial.sugerir(
                transferencia(6_000.0, 7),
                listOf(transferencia(6_000.0, 7, categoria = Categoria.TRANSPORTE)),
                zona,
            )
        )
    }

    @Test
    fun `otro destino no aporta historia`() {
        val ajena = historial().map { it.copy(contraparte = "TRANSF A SANTIAGO") }
        assertNull(SugeridorPorHistorial.sugerir(transferencia(6_200.0, 7, 20), ajena, zona))
    }

    @Test
    fun `si siempre fue la misma categoria la sugiere sin mirar monto ni hora`() {
        val siempreIgual = listOf(
            transferencia(5_000.0, 9, categoria = Categoria.PERSONAL, destino = "Peluqueria Don Jose"),
            transferencia(40_000.0, 15, categoria = Categoria.PERSONAL, destino = "Peluqueria Don Jose"),
            transferencia(8_000.0, 20, categoria = Categoria.PERSONAL, destino = "Peluqueria Don Jose"),
        )
        val s = SugeridorPorHistorial.sugerir(
            transferencia(100_000.0, 3, destino = "Peluqueria Don Jose"), siempreIgual, zona,
        )
        assertEquals(Categoria.PERSONAL, s!!.categoriaId)
    }

    @Test
    fun `no se sugiere a partir de si mismo`() {
        val yo = transferencia(6_000.0, 7, categoria = Categoria.TRANSPORTE)
        val otro = transferencia(6_100.0, 7, 30, Categoria.TRANSPORTE)
        // Con solo un vecino distinto de sí mismo no hay historia suficiente.
        assertNull(SugeridorPorHistorial.sugerir(yo, listOf(yo, otro), zona))
    }

    @Test
    fun `una hora de extracto sin hora real no desempata`() {
        // Todas a las 00:00 (solo se conoce la fecha): manda el monto.
        val sinHora = listOf(
            transferencia(6_000.0, 0, 0, Categoria.TRANSPORTE),
            transferencia(6_400.0, 0, 0, Categoria.TRANSPORTE),
            transferencia(20_000.0, 0, 0, Categoria.ALIMENTACION),
            transferencia(18_000.0, 0, 0, Categoria.ALIMENTACION),
        )
        val s = SugeridorPorHistorial.sugerir(transferencia(19_000.0, 0, 0), sinHora, zona)
        assertEquals(Categoria.ALIMENTACION, s!!.categoriaId)
    }

    @Test
    fun `las 23 30 y las 00 30 estan a una hora de distancia`() {
        val a = transferencia(10_000.0, 23, 30)
        val b = transferencia(10_000.0, 0, 30)
        val c = transferencia(10_000.0, 12, 30)
        val cerca = SugeridorPorHistorial.distancia(a, b, zona)
        val lejos = SugeridorPorHistorial.distancia(a, c, zona)
        assert(cerca < lejos)
    }
}

/** Sugerencias por lugar: lo que se paga en un mismo sitio suele ser lo mismo. */
class SugeridorPorLugarTest {

    private val zona = ZoneId.of("America/Bogota")
    private var siguienteId = 1000L

    // Medellín. 0,0001° de latitud son ~11 m.
    private val lat = 6.2518
    private val lon = -75.5636
    private fun metrosAlNorte(m: Double) = lat + m / 111_000.0

    private fun gasto(
        categoria: Long?,
        norteM: Double,
        precision: Double = 8.0,
        destino: String,
        valor: Double = 10_000.0,
        hora: Int = 12,
        conLugar: Boolean = true,
    ) = Movimiento(
        id = siguienteId++,
        instrumentoId = 1,
        tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
        fechaHora = LocalDateTime.of(2026, 10, 10, hora, 0).atZone(zona).toInstant().toEpochMilli(),
        valor = valor,
        contraparte = destino,
        categoriaId = categoria,
        fuente = FuenteMovimiento.SMS,
        latitud = if (conLugar) metrosAlNorte(norteM) else null,
        longitud = if (conLugar) lon else null,
        precisionMetros = if (conLugar) precision else null,
    )

    @Test
    fun `distancia entre puntos`() {
        val d = Geo.distanciaMetros(lat, lon, lat + 0.001, lon)
        assertEquals(111.0, d, 1.5)
    }

    @Test
    fun `un destino nuevo en un lugar conocido sugiere la categoria del lugar`() {
        val historia = listOf(
            gasto(Categoria.TRANSPORTE, 0.0, destino = "Cuenta *111"),
            gasto(Categoria.TRANSPORTE, 6.0, destino = "TRANSF A PEDRO"),
            gasto(Categoria.TRANSPORTE, 3.0, destino = "PAGO QR a llave 9"),
        )
        val nuevo = gasto(null, 5.0, destino = "Cuenta *999")
        val s = SugeridorPorHistorial.sugerir(nuevo, historia, zona)
        assertEquals(Categoria.TRANSPORTE, s!!.categoriaId)
    }

    @Test
    fun `lejos del lugar no sugiere nada`() {
        val historia = listOf(
            gasto(Categoria.TRANSPORTE, 0.0, destino = "A"),
            gasto(Categoria.TRANSPORTE, 4.0, destino = "B"),
            gasto(Categoria.TRANSPORTE, 2.0, destino = "C"),
        )
        assertNull(SugeridorPorHistorial.sugerir(gasto(null, 500.0, destino = "D"), historia, zona))
    }

    @Test
    fun `un lugar donde se mezclan categorias no sugiere nada`() {
        val historia = listOf(
            gasto(Categoria.TRANSPORTE, 0.0, destino = "A"),
            gasto(Categoria.ALIMENTACION, 2.0, destino = "B"),
            gasto(Categoria.TRANSPORTE, 3.0, destino = "C"),
            gasto(Categoria.ALIMENTACION, 1.0, destino = "D"),
        )
        assertNull(SugeridorPorHistorial.sugerir(gasto(null, 1.0, destino = "E"), historia, zona))
    }

    @Test
    fun `sin ubicacion no hay sugerencia por lugar`() {
        val historia = listOf(
            gasto(Categoria.TRANSPORTE, 0.0, destino = "A"),
            gasto(Categoria.TRANSPORTE, 4.0, destino = "B"),
        )
        assertNull(
            SugeridorPorHistorial.sugerir(gasto(null, 1.0, destino = "C", conLugar = false), historia, zona)
        )
    }

    @Test
    fun `el radio es el menor que permite la precision de cada fix`() {
        val a = gasto(null, 0.0, precision = 5.0, destino = "A")
        val b = gasto(null, 40.0, precision = 5.0, destino = "B")
        // Dos fixes de 5 m comparan a 15 m: a 40 m son sitios distintos.
        assertFalse(SugeridorPorHistorial.enElMismoLugar(a, b))

        val c = gasto(null, 0.0, precision = 30.0, destino = "C")
        val d = gasto(null, 40.0, precision = 30.0, destino = "D")
        // Dos fixes de 30 m (interior) caben en 60 m: a 40 m no se puede asegurar que sean distintos.
        assertTrue(SugeridorPorHistorial.enElMismoLugar(c, d))
    }

    @Test
    fun `el lugar desempata un mismo destino con monto y hora iguales`() {
        // Mismo Nequi, mismo monto y hora: solo el sitio distingue el bus del almuerzo.
        val paradero = 0.0
        val restaurante = 300.0
        val historia = listOf(
            gasto(Categoria.TRANSPORTE, paradero, destino = "TRANSFERENCIAS A NEQUI"),
            gasto(Categoria.TRANSPORTE, paradero + 4, destino = "TRANSFERENCIAS A NEQUI"),
            gasto(Categoria.TRANSPORTE, paradero + 2, destino = "TRANSFERENCIAS A NEQUI"),
            gasto(Categoria.ALIMENTACION, restaurante, destino = "TRANSFERENCIAS A NEQUI"),
            gasto(Categoria.ALIMENTACION, restaurante + 3, destino = "TRANSFERENCIAS A NEQUI"),
            gasto(Categoria.ALIMENTACION, restaurante + 5, destino = "TRANSFERENCIAS A NEQUI"),
        )
        val enParadero = SugeridorPorHistorial.sugerir(
            gasto(null, paradero + 1, destino = "TRANSFERENCIAS A NEQUI"), historia, zona,
        )
        val enRestaurante = SugeridorPorHistorial.sugerir(
            gasto(null, restaurante + 1, destino = "TRANSFERENCIAS A NEQUI"), historia, zona,
        )
        assertEquals(Categoria.TRANSPORTE, enParadero!!.categoriaId)
        assertEquals(Categoria.ALIMENTACION, enRestaurante!!.categoriaId)
    }
}
