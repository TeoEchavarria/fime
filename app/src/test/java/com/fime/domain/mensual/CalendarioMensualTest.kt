package com.fime.domain.mensual

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.simulador.ClaseProducto
import com.fime.domain.simulador.CreditoFrances
import com.fime.domain.simulador.DesglosePago
import com.fime.domain.simulador.Obligacion
import com.fime.domain.simulador.Portafolio
import com.fime.domain.simulador.ProductoEnPlan
import com.fime.domain.simulador.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

private val ZONA: ZoneId = ZoneId.of("America/Bogota")
private val HOY: YearMonth = YearMonth.of(2026, 8)

private fun fecha(anio: Int, mes: Int, dia: Int): Long =
    java.time.LocalDate.of(anio, mes, dia).atStartOfDay(ZONA).toInstant().toEpochMilli()

/**
 * La vista mensual sostiene una promesa fuerte: pasado y futuro salen de la
 * misma fórmula. Si se rompiera, el mismo mes daría dos cifras según por dónde
 * se llegara a él.
 */
class CalendarioMensualTest {

    /** Nevera a 36 cuotas de $100.000, hoy en la 5. Le quedan 32 por cobrarse. */
    private val nevera = Obligacion(
        id = 501,
        descripcion = "ALKOSTO NEVERA",
        valorOriginal = 3_600_000.0,
        instrumentoId = 1,
        cuotaCapital = 100_000.0,
        cuotasRestantes = 32,
        tasaMensual = 0.02,
        cuotasTotales = 36,
        categoriaId = Categoria.VARIOS,
    )

    private val movimientoNevera = Movimiento(
        id = 501,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = 0,
        valor = 3_600_000.0,
        contraparte = "ALKOSTO NEVERA",
        fuente = FuenteMovimiento.EXTRACTO,
    )

    private val tarjeta = ProductoEnPlan(
        instrumentoId = 1,
        nombre = "Visa Gold",
        clase = ClaseProducto.TARJETA,
        cargosFijos = 15_000.0,
    )

    private fun portafolio(
        obligaciones: List<Obligacion> = listOf(nevera),
        creditos: List<CreditoFrances> = emptyList(),
        productos: List<ProductoEnPlan> = listOf(tarjeta),
    ) = Portafolio(
        snapshot = Snapshot(obligaciones = obligaciones, creditos = creditos),
        desglose = DesglosePago.VACIO,
        deudaTotal = obligaciones.sumOf { it.saldoPendiente },
        faltaDeEsteCorte = 0.0,
        productos = productos,
    )

    private fun mes(desplazamiento: Int, extractos: List<Statement> = emptyList()) =
        CalendarioMensual.mes(
            portafolio = portafolio(),
            desplazamiento = desplazamiento,
            extractos = extractos,
            movimientos = listOf(movimientoNevera),
            hoy = HOY,
            zona = ZONA,
        )

    @Test
    fun `el mes en curso cobra la cuota que va corriendo`() {
        val cuota = mes(0).productos.single().cuotas.single()

        assertEquals(5, cuota.numeroCuota)
        assertEquals(36, cuota.cuotasTotales)
        assertEquals(100_000.0, cuota.capital, 0.01)
        // 32 cuotas por delante × $100.000 al 2 %.
        assertEquals(64_000.0, cuota.interes, 0.01)
    }

    @Test
    fun `el mes siguiente avanza una cuota y cobra menos interes`() {
        val cuota = mes(1).productos.single().cuotas.single()

        assertEquals(6, cuota.numeroCuota)
        assertEquals(62_000.0, cuota.interes, 0.01)
    }

    /**
     * Hacia atrás sale de la misma fórmula: cuatro meses antes iba en la cuota 1
     * y le quedaban las 36 completas.
     */
    @Test
    fun `hacia atras reconstruye la cuota que tocaba`() {
        val plan = mes(-4)
        val cuota = plan.productos.single().cuotas.single()

        assertEquals(YearMonth.of(2026, 4), plan.mes)
        assertTrue(plan.esPasado)
        assertEquals(1, cuota.numeroCuota)
        assertEquals(72_000.0, cuota.interes, 0.01)
    }

    @Test
    fun `antes de la primera cuota la compra no existia`() {
        assertTrue(mes(-5).productos.single().cuotas.isEmpty())
    }

    @Test
    fun `despues de la ultima cuota ya no se cobra nada`() {
        val plan = mes(32)

        assertTrue(plan.productos.single().cuotas.isEmpty())
        assertEquals(0.0, plan.total, 0.01)
    }

    @Test
    fun `la ultima cuota se marca como tal`() {
        val cuota = mes(31).productos.single().cuotas.single()

        assertEquals(36, cuota.numeroCuota)
        assertTrue(cuota.esUltima)
    }

    /**
     * La cuota de manejo se cobra mientras haya algo, pero no en un mes vacío:
     * enseñarla sola sugeriría una deuda que no está.
     */
    @Test
    fun `los cargos fijos no aparecen en un mes sin nada`() {
        assertEquals(15_000.0, mes(0).cargosFijos, 0.01)
        assertEquals(0.0, mes(32).cargosFijos, 0.01)
    }

    /**
     * Lo que el banco ya facturó manda sobre lo reconstruido: es la única cifra
     * que se puede verificar contra un papel.
     */
    @Test
    fun `el extracto del mes le gana a la reconstruccion`() {
        val extracto = Statement(
            id = 1,
            instrumentoId = 1,
            periodoInicio = 0,
            periodoFin = HOY.atDay(15).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagarAntesDe = HOY.plusMonths(1).atDay(3).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagoMinimo = 250_000.0,
            pagoTotal = 900_000.0,
        )

        val producto = mes(0, listOf(extracto)).productos.single()

        assertEquals(250_000.0, producto.certificado!!.exigido, 0.01)
        assertEquals(250_000.0, producto.aPagar, 0.01)
        // El detalle sigue disponible como explicación de cómo se compone.
        assertEquals(179_000.0, producto.totalDelDetalle, 0.01)
    }

    /**
     * El defecto que se vio en pantalla: el titular salía del extracto
     * ($3.393.106) y las tres líneas de debajo del modelo ($1.974.275), así que
     * no sumaban. Un desglose que no cuadra con su titular no se puede
     * verificar, y parece un error de la app en vez de cómo factura el banco.
     */
    @Test
    fun `el desglose de un mes certificado suma exactamente el titular`() {
        val extracto = Statement(
            id = 1,
            instrumentoId = 1,
            periodoInicio = 0,
            periodoFin = HOY.atDay(15).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagarAntesDe = HOY.plusMonths(1).atDay(3).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagoMinimo = 2_511_457.0,
            pagoTotal = 6_306_724.0,
            interesesCorrientes = 78_768.0,
            otrosCargos = 25_893.0,
        )

        val plan = mes(0, listOf(extracto))

        assertEquals(plan.total, plan.capital + plan.interes + plan.cargosFijos, 0.01)
        // Cada línea sale del extracto, no del modelo.
        assertEquals(78_768.0, plan.interes, 0.01)
        assertEquals(25_893.0, plan.cargosFijos, 0.01)
        assertEquals(2_406_796.0, plan.capital, 0.01)
    }

    /**
     * Lo que el mínimo pide por encima de las cuotas conocidas son las compras a
     * una cuota. Se sabe cuánto pero no en qué se fue, así que va a `Varios`:
     * dejarlo fuera haría que los porcentajes sumaran menos de 100.
     */
    @Test
    fun `el reparto de un mes certificado suma el total del mes`() {
        val extracto = Statement(
            id = 1,
            instrumentoId = 1,
            periodoInicio = 0,
            periodoFin = HOY.atDay(15).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagarAntesDe = HOY.plusMonths(1).atDay(3).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagoMinimo = 2_511_457.0,
            pagoTotal = 6_306_724.0,
            interesesCorrientes = 78_768.0,
            otrosCargos = 25_893.0,
        )

        val plan = mes(0, listOf(extracto))

        assertEquals(plan.total, Distribucion.delMes(plan).total, 0.01)
    }

    @Test
    fun `un extracto de otro mes no certifica este`() {
        val extracto = Statement(
            id = 1,
            instrumentoId = 1,
            periodoInicio = 0,
            periodoFin = HOY.minusMonths(3).atDay(15)
                .atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagarAntesDe = HOY.minusMonths(2).atDay(3)
                .atStartOfDay(ZONA).toInstant().toEpochMilli(),
            pagoMinimo = 250_000.0,
            pagoTotal = 900_000.0,
        )

        assertNull(mes(0, listOf(extracto)).productos.single().certificado)
    }

    @Test
    fun `los abonos del mes se cuentan como pagado`() {
        val abono = Movimiento(
            id = 900,
            instrumentoId = 1,
            tipo = TipoMovimiento.ABONO,
            fechaHora = HOY.atDay(3).atStartOfDay(ZONA).toInstant().toEpochMilli(),
            valor = 200_000.0,
            contraparte = "Pago",
            fuente = FuenteMovimiento.MANUAL,
        )

        fun planDe(desplazamiento: Int) = CalendarioMensual.mes(
            portafolio = portafolio(),
            desplazamiento = desplazamiento,
            movimientos = listOf(movimientoNevera, abono),
            hoy = HOY,
            zona = ZONA,
        )

        assertEquals(200_000.0, planDe(0).pagado, 0.01)
        // El mismo abono no puede aparecer en el mes de al lado.
        assertEquals(0.0, planDe(-1).pagado, 0.01)
        assertEquals(0.0, planDe(1).pagado, 0.01)
    }

    /**
     * El ciclo real: el corte cierra el 15 y se paga el 30 del mismo mes,
     * aunque el banco fecha el vencimiento el 3 del mes siguiente. El corte del
     * 15 de julio, pagado el 31 de julio, es **julio**: anclarlo al vencimiento
     * lo empujaba a agosto, y agosto dejaba de responder cuánto hay que pagar a
     * fin de este mes.
     */
    @Test
    fun `un abono cuenta contra el corte que paga, no contra el vencimiento del banco`() {
        val extracto = Statement(
            id = 1,
            instrumentoId = 1,
            periodoInicio = fecha(2026, 6, 16),
            periodoFin = fecha(2026, 7, 15),
            pagarAntesDe = fecha(2026, 8, 3),
            pagoMinimo = 2_511_457.0,
            pagoTotal = 6_306_724.0,
        )

        val abono = Movimiento(
            id = 900,
            instrumentoId = 1,
            tipo = TipoMovimiento.ABONO,
            fechaHora = fecha(2026, 7, 31),
            valor = 2_511_457.0,
            contraparte = "Pago",
            fuente = FuenteMovimiento.EXTRACTO,
        )

        fun planDe(desplazamiento: Int) = CalendarioMensual.mes(
            portafolio = portafolio(),
            desplazamiento = desplazamiento,
            extractos = listOf(extracto),
            movimientos = listOf(movimientoNevera, abono),
            hoy = HOY,
            zona = ZONA,
        )

        // Julio es el mes del corte: ahí se debía y ahí quedó saldado.
        assertEquals(2_511_457.0, planDe(-1).pagado, 0.01)
        // El mismo abono no puede aparecer en los meses de al lado.
        assertEquals(0.0, planDe(0).pagado, 0.01)
        assertEquals(0.0, planDe(-2).pagado, 0.01)
    }

    /**
     * Un abono anterior al corte no puede estar pagándolo: paga el corte
     * anterior, que puede no haberse importado. Sin esta condición, todos los
     * abonos viejos se acumularían en el único corte conocido.
     */
    @Test
    fun `un abono anterior al corte se queda en su propio mes`() {
        val extracto = Statement(
            id = 1,
            instrumentoId = 1,
            periodoInicio = fecha(2026, 6, 16),
            periodoFin = fecha(2026, 7, 15),
            pagarAntesDe = fecha(2026, 8, 3),
            pagoMinimo = 2_511_457.0,
            pagoTotal = 6_306_724.0,
        )

        val abonoViejo = Movimiento(
            id = 901,
            instrumentoId = 1,
            tipo = TipoMovimiento.ABONO,
            fechaHora = fecha(2026, 6, 30),
            valor = 1_920_726.0,
            contraparte = "Pago",
            fuente = FuenteMovimiento.EXTRACTO,
        )

        fun planDe(desplazamiento: Int) = CalendarioMensual.mes(
            portafolio = portafolio(),
            desplazamiento = desplazamiento,
            extractos = listOf(extracto),
            movimientos = listOf(movimientoNevera, abonoViejo),
            hoy = HOY,
            zona = ZONA,
        )

        assertEquals(1_920_726.0, planDe(-2).pagado, 0.01)
        assertEquals(0.0, planDe(0).pagado, 0.01)
    }

    /** Sin plazo conocido no se puede afirmar que la deuda existiera antes de hoy. */
    @Test
    fun `una deuda sin plazo no se proyecta hacia atras`() {
        val sinPlazo = nevera.copy(cuotasTotales = null)
        val plan = CalendarioMensual.mes(
            portafolio = portafolio(obligaciones = listOf(sinPlazo)),
            desplazamiento = -1,
            hoy = HOY,
            zona = ZONA,
        )

        assertTrue(plan.productos.single().cuotas.isEmpty())
    }
}

/** El crédito de cuota fija sí recorre la recurrencia, y tiene que ser invertible. */
class CalendarioMensualCreditoTest {

    private val credito = CreditoFrances(
        id = 7,
        descripcion = "Libre inversión",
        saldoCapital = 20_000_000.0,
        tasaMensual = 0.015,
        cuotaTotal = 500_000.0,
        seguro = 30_000.0,
        categoriaId = Categoria.PERSONAL,
        cuotaActual = 10,
    )

    private val producto = ProductoEnPlan(
        instrumentoId = 7,
        nombre = "Libre inversión",
        clase = ClaseProducto.CREDITO,
        cargosFijos = 30_000.0,
        categoriaId = Categoria.PERSONAL,
    )

    private fun mes(desplazamiento: Int) = CalendarioMensual.mes(
        portafolio = Portafolio(
            snapshot = Snapshot(creditos = listOf(credito)),
            desglose = DesglosePago.VACIO,
            deudaTotal = credito.saldoCapital,
            faltaDeEsteCorte = 0.0,
            productos = listOf(producto),
        ),
        desplazamiento = desplazamiento,
        hoy = HOY,
        zona = ZONA,
    )

    @Test
    fun `la cuota del mes reparte capital e interes sobre el saldo vivo`() {
        val cuota = mes(0).productos.single().cuotas.single()

        assertEquals(300_000.0, cuota.interes, 0.01)
        // Solo lo disponible amortiza: $500.000 − $30.000 de seguro − interés.
        assertEquals(170_000.0, cuota.capital, 0.01)
        assertEquals(10, cuota.numeroCuota)
    }

    /**
     * Ir un mes atrás y volver adelante tiene que devolver el mismo saldo: es lo
     * que garantiza que el pasado y el futuro sean el mismo modelo.
     */
    @Test
    fun `caminar hacia atras es la inversa de caminar hacia adelante`() {
        val anterior = mes(-1).productos.single().cuotas.single()
        val saldoAnterior = anterior.interes / credito.tasaMensual

        // S(t) = S(t−1)·(1+i) − D, con D = cuota − seguro.
        val reconstruido = saldoAnterior * 1.015 - 470_000.0

        assertEquals(credito.saldoCapital, reconstruido, 1.0)
        assertEquals(9, anterior.numeroCuota)
    }

    @Test
    fun `antes de la primera cuota el credito no existia`() {
        assertTrue(mes(-10).productos.single().cuotas.isEmpty())
        assertNotNull(mes(-9).productos.single().cuotas.singleOrNull())
    }
}
