package com.fime.importer

import com.fime.domain.simulador.Obligaciones
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Movimientos reales de la Gold *5678 tal como los publica la sucursal virtual.
 *
 * El archivo trae el plazo total pero no la cuota que va corriendo: solo dice en
 * qué corte apareció por última vez. Estas pruebas fijan cuántas cuotas se han
 * cobrado ya, que es de donde sale la cuota del mes y el plazo que falta.
 */
class CuotasFacturadasTest {

    private fun millis(fecha: String): Long =
        LocalDate.parse(fecha).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** El corte vigente cuando se exportó la tabla. */
    private val corteJulio = millis("2026-07-15")

    private fun mov(fecha: String, descripcion: String, valor: Double, cuotas: Int?, facturada: Boolean) =
        MovimientoExportado(
            fecha = millis(fecha),
            descripcion = descripcion,
            fechaCorte = if (facturada) corteJulio else null,
            valor = valor,
            moneda = "COP",
            cuotas = cuotas,
        )

    /** La tabla completa de "Tus movimientos" de la Gold *5678. */
    private val tabla = listOf(
        mov("2026-07-30", "TIENDA D1 BELLO AGUA P", 50_660.0, 1, facturada = false),
        mov("2026-07-30", "DOLLARCITY ROBLEDO", 43_000.0, 1, facturada = false),
        mov("2026-07-28", "EXITO ROBLEDO", 25_200.0, 1, facturada = false),
        mov("2026-07-28", "TIENDA D1 BELLO AGUA P", 25_780.0, 1, facturada = false),
        mov("2026-07-25", "AUTOSERVICIO EL BOSQUE", 10_200.0, 1, facturada = false),
        mov("2026-07-24", "DOLLARCITY BELLO", 33_000.0, 1, facturada = false),
        mov("2026-07-23", "TIENDA D1 BELLO AGUA P", 70_310.0, 1, facturada = false),
        mov("2026-07-18", "MEDELLIN 34 CC PLAZA F", 29_700.0, 1, facturada = false),
        mov("2026-07-17", "FIDELINA GROUP", 147_300.0, 1, facturada = false),
        mov("2026-07-15", "TIENDA D1 BELLO AGUA P", 85_410.0, 1, facturada = false),
        mov("2026-07-14", "AUTOSERVICIO EL BOSQUE", 12_800.0, 1, facturada = false),
        mov("2026-06-25", "GOOGLE *Bumble Dating", 29_900.0, 36, facturada = true),
        mov("2026-06-13", "DECATHLON VIVA ENVIGAD", 335_000.0, 13, facturada = true),
        mov("2026-06-13", "HYM VIVA ENVIGADO", 199_800.0, 13, facturada = true),
        mov("2026-06-12", "AEROLINEA 4000000001", 554_400.0, 13, facturada = true),
        mov("2026-06-08", "HOMECENTER BELLO", 194_700.0, 14, facturada = true),
        mov("2026-06-04", "GOOGLE *Bumble Dating", 6_900.0, 3, facturada = true),
        mov("2026-05-23", "RAPPI COLOMBIA*DL", 16_700.0, 3, facturada = true),
        mov("2026-05-21", "RAPPI COLOMBIA*DL", 17_200.0, 3, facturada = true),
        mov("2026-02-04", "BOLD*Punto Vet Clini", 501_000.0, 12, facturada = true),
        mov("2026-02-03", "HOMECENTER", 199_900.0, 12, facturada = true),
        mov("2026-02-02", "BOLD*Punto Vet Clini", 2_929_000.0, 42, facturada = true),
        mov("2026-01-15", "BOLD*MIGAMES", 2_100_000.0, 42, facturada = true),
    )

    private fun de(descripcion: String, valor: Double) =
        tabla.first { it.descripcion == descripcion && it.valor == valor }

    // --- Cuántas cuotas van cobradas ---

    @Test
    fun `una compra sin fecha de corte todavia no ha pagado ninguna cuota`() {
        val d1 = de("TIENDA D1 BELLO AGUA P", 50_660.0)

        assertEquals(0, d1.cuotasFacturadas)
        assertTrue("Sigue siendo modificable", d1.esActiva)
    }

    @Test
    fun `la compra del mes anterior al corte ya pago dos cuotas`() {
        // 12 jun: entró al corte de junio y al de julio.
        assertEquals(2, de("AEROLINEA 4000000001", 554_400.0).cuotasFacturadas)
        assertEquals(2, de("DECATHLON VIVA ENVIGAD", 335_000.0).cuotasFacturadas)
    }

    @Test
    fun `la compra de junio despues del cierre solo pago una`() {
        // 25 jun ya no alcanzó el corte de junio.
        assertEquals(1, de("GOOGLE *Bumble Dating", 29_900.0).cuotasFacturadas)
    }

    @Test
    fun `las compras de febrero llevan seis cuotas`() {
        // feb, mar, abr, may, jun, jul.
        assertEquals(6, de("BOLD*Punto Vet Clini", 2_929_000.0).cuotasFacturadas)
        assertEquals(6, de("HOMECENTER", 199_900.0).cuotasFacturadas)
    }

    @Test
    fun `comprar el mismo dia del corte empuja la primera cuota al mes siguiente`() {
        // 15 ene con corte el 15: el cierre ya había pasado, así que la primera
        // cuota se cobró en febrero. Son 6, no 7.
        assertEquals(6, de("BOLD*MIGAMES", 2_100_000.0).cuotasFacturadas)
    }

    // --- Lo que ve el usuario en el detalle de la tarjeta ---

    /** Reproduce lo que hace el importador al guardar el movimiento. */
    private fun comoMovimiento(m: MovimientoExportado, id: Long) = Movimiento(
        id = id,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = m.fecha,
        valor = m.valor,
        contraparte = m.descripcion,
        cuotaActual = m.cuotas?.takeIf { it > 1 }?.let { minOf(m.cuotaActual, it) },
        cuotaTotal = m.cuotas?.takeIf { it > 1 },
        valorCuota = m.cuotas?.takeIf { it > 1 }?.let { m.valor / it },
        fuente = FuenteMovimiento.EXTRACTO,
    )

    private val deudas by lazy {
        Obligaciones.activas(
            tabla.mapIndexed { i, m -> comoMovimiento(m, i.toLong()) },
            tasaMensual = 0.021285,
        )
    }

    @Test
    fun `las compras a una cuota no aparecen como deuda activa`() {
        assertEquals("Solo las 12 diferidas", 12, deudas.size)
        assertTrue(deudas.none { it.descripcion == "FIDELINA GROUP" })
    }

    @Test
    fun `la deuda mas grande es la de 42 cuotas de febrero`() {
        val mayor = deudas.first()

        assertEquals("BOLD*Punto Vet Clini", mayor.descripcion)
        assertEquals(42, mayor.cuotasTotales)
        // Seis cobradas, así que la que viene es la séptima y quedan 36 por delante.
        assertEquals(7, mayor.cuotaActual)
        assertEquals(36, mayor.cuotasRestantes)
    }

    @Test
    fun `contar mal las cuotas inflaba el capital pendiente`() {
        val real = deudas.sumOf { it.saldoPendiente }

        // Lo que daba el importador anterior, con todas las diferidas en cuota 1.
        val comoAntes = tabla
            .mapNotNull { m -> m.cuotas?.takeIf { it > 1 }?.let { m.valor } }
            .sum()

        assertTrue("Se sobreestimaba la deuda", comoAntes > real)
        assertEquals(
            "Casi 1,3 millones de más sobre una tarjeta de 4,2",
            1_292_293.0,
            comoAntes - real,
            1.0,
        )
    }

    @Test
    fun `las compras de julio sin facturar explican el hueco de 93 mil`() {
        // El JSON del banco reportaba 93.660 más que la reconstrucción: son las
        // dos compras del 30 de julio, posteriores al archivo de movimientos.
        val del30 = tabla.filter { it.fecha == millis("2026-07-30") }

        assertEquals(2, del30.size)
        assertEquals(93_660.0, del30.sumOf { it.valor }, 0.01)
    }
}
