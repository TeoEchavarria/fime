package com.fime.domain.simulador

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Planes de pago por meta, el resumen por tramos de intereses y el plazo de un
 * subconjunto de deudas.
 *
 * Las cifras imitan las de la Visa *5678 y el Crédito *4321: dos compras
 * diferidas y un crédito de veinte millones que domina el plazo.
 */
class PlanesDePagoTest {

    private val tasa = 0.021285

    private fun obligacion(id: Long, valor: Double, cuotas: Int, restantes: Int) = Obligacion(
        id = id,
        descripcion = "Compra $id",
        valorOriginal = valor,
        instrumentoId = 2,
        cuotaCapital = valor / cuotas,
        cuotasRestantes = restantes,
        tasaMensual = tasa,
    )

    private val credito = CreditoFrances(
        id = 1,
        descripcion = "Crédito",
        saldoCapital = 20_923_332.0,
        tasaMensual = 0.011296,
        cuotaTotal = 467_188.0,
        seguro = 153_448.0,
    )

    private val snapshot = Snapshot(
        obligaciones = listOf(
            obligacion(1, 2_929_000.0, 42, 36),
            obligacion(2, 554_400.0, 13, 12),
            // Una compra a una cuota: va al 0 % y no debe recibir abonos.
            Obligacion(3, "Compras a una cuota", 300_000.0, 2, 300_000.0, 1, 0.0),
        ),
        creditos = listOf(credito),
        cuotaManejo = 25_893.0,
    )

    private fun ok(r: ResultadoPlan) = (r as ResultadoPlan.Ok).plan

    // --- Planes por meta ---

    @Test
    fun `salir en N meses da la cuota mas baja que lo cumple`() {
        val plan = ok(PlanesDePago.armar(snapshot, Meta.SalirEn(24)))

        assertTrue("Cumple el plazo", plan.meses <= 24)
        assertEquals("La cuota es redonda", 0.0, plan.cuotaFija % 10_000.0, 0.001)

        // Diez mil menos ya no alcanza: es la mínima, no una cualquiera.
        val menos = MotorProyeccion.proyectar(snapshot, presupuestoMensual = plan.cuotaFija - 10_000.0)
        assertTrue("Con menos no alcanza", menos.mesesLibreDeDeuda > 24)
    }

    @Test
    fun `salir antes ahorra intereses frente a pagar lo exigido`() {
        val plan = ok(PlanesDePago.armar(snapshot, Meta.SalirEn(36)))

        assertTrue(plan.interesAhorrado > 0.0)
        assertEquals(
            plan.referencia.interesTotalRemanente - plan.intereses,
            plan.interesAhorrado,
            0.01,
        )
        assertTrue(plan.mesesGanados > 0)
    }

    @Test
    fun `una meta que ya se cumple pagando lo exigido no pide cuota`() {
        val referencia = MotorProyeccion.proyectar(snapshot)
        val plan = ok(PlanesDePago.armar(snapshot, Meta.SalirEn(referencia.mesesLibreDeDeuda + 10)))

        assertTrue(plan.esLoExigido)
        assertEquals(referencia.interesTotalRemanente, plan.intereses, 0.01)
    }

    @Test
    fun `el tope de intereses se respeta con la cuota minima`() {
        val tope = 5_000_000.0
        val plan = ok(PlanesDePago.armar(snapshot, Meta.InteresMaximo(tope)))

        assertTrue(plan.intereses <= tope)
        val menos = MotorProyeccion.proyectar(snapshot, presupuestoMensual = plan.cuotaFija - 10_000.0)
        assertTrue(menos.interesTotalRemanente > tope)
    }

    @Test
    fun `un tope de intereses imposible se explica en vez de inventar una cuota`() {
        // El interés del primer mes ya corre: ni pagando todo se baja de un peso.
        val r = PlanesDePago.armar(snapshot, Meta.InteresMaximo(1.0))
        assertTrue(r is ResultadoPlan.Imposible)
    }

    @Test
    fun `dejar libre una parte del ingreso fija la cuota y nunca se pasa`() {
        val plan = ok(PlanesDePago.armar(snapshot, Meta.DejarLibre(ingreso = 4_000_000.0, fraccionLibre = 0.6)))

        // 40 % de 4 millones, redondeado hacia abajo.
        assertEquals(1_600_000.0, plan.cuotaFija, 0.001)
        assertTrue(plan.meses < plan.referencia.mesesLibreDeDeuda)
    }

    @Test
    fun `cuando el banco exige mas que la cuota el plan lo dice`() {
        val primerMes = MotorProyeccion.proyectar(snapshot).pagoDelPrimerMes
        val plan = ok(
            PlanesDePago.armar(
                snapshot,
                Meta.DejarLibre(ingreso = primerMes / 2, fraccionLibre = 0.0),
            )
        )

        assertTrue(plan.mesesQueExigenMas.isNotEmpty())
        assertEquals(1, plan.mesesQueExigenMas.first().numero)
    }

    @Test
    fun `los sugeridos acortan el plan y van de mas caro a mas barato al mes`() {
        val sugeridos = PlanesDePago.sugeridos(snapshot)

        assertEquals(PlanesDePago.PLAZOS_SUGERIDOS, sugeridos.map { (it.meta as Meta.SalirEn).meses })
        assertTrue(sugeridos.zipWithNext().all { (a, b) -> a.cuotaFija >= b.cuotaFija })
    }

    @Test
    fun `lo que se gira de mas no va a las compras al cero por ciento`() {
        val orden = PlanesDePago.ordenDeAtaque(snapshot)

        assertTrue(orden.none { it.id == 3L })
        // La de 36 cuotas evita más interés por peso que la de 12.
        assertEquals(listOf(1L, 2L), orden.map { it.id })
    }

    // --- Resumen por tramos ---

    @Test
    fun `los tramos cubren todos los meses con intereses y cuadran con el total`() {
        val p = MotorProyeccion.proyectar(snapshot)
        val tramos = TramosDeInteres.de(p)

        assertTrue(tramos.size in 1..TramosDeInteres.MAX_TRAMOS)
        assertEquals(1, tramos.first().desde)
        tramos.zipWithNext().forEach { (a, b) -> assertEquals(a.hasta + 1, b.desde) }

        val ultimoConInteres = p.meses.indexOfLast { it.interes > 0.5 } + 1
        assertEquals(ultimoConInteres, tramos.last().hasta)

        // El promedio por la duración devuelve el interés total: es un resumen,
        // no una cifra nueva.
        assertEquals(
            p.interesTotalRemanente,
            tramos.sumOf { it.interesPromedio * it.meses },
            1.0,
        )
    }

    @Test
    fun `un interes casi constante es un solo tramo`() {
        // Entre 95 y 105 mil todos los meses: partirlo no diría nada nuevo.
        val plano = Proyeccion(
            meses = (1..24).map { m ->
                MesProyectado(
                    numero = m,
                    capital = 50_000.0,
                    interes = if (m % 2 == 0) 95_000.0 else 105_000.0,
                    fijos = 0.0,
                    credito = 0.0,
                    saldoAlCierre = 0.0,
                    obligacionesVivas = 1,
                )
            },
            interesTotalRemanente = 24 * 100_000.0,
            ingresoBase = null,
        )
        val tramos = TramosDeInteres.de(plano)
        assertEquals(1, tramos.size)
        assertEquals(100_000.0, tramos.single().interesPromedio, 0.01)
    }

    @Test
    fun `un escalon claro se parte en dos tramos`() {
        // Una compra cara y corta encima de una barata y larga: 6 meses de
        // interés alto y luego un escalón abajo.
        val escalon = Snapshot(
            obligaciones = listOf(
                Obligacion(1, "Corta", 6_000_000.0, 2, 1_000_000.0, 6, 0.03),
                Obligacion(2, "Larga", 1_200_000.0, 2, 50_000.0, 24, 0.0001),
            ),
        )
        val tramos = TramosDeInteres.de(MotorProyeccion.proyectar(escalon))

        assertTrue(tramos.size >= 2)
        assertTrue(tramos.first().interesPromedio > 10 * tramos.last().interesPromedio)
    }

    @Test
    fun `sin intereses no hay tramos`() {
        val sinInteres = Snapshot(
            obligaciones = listOf(Obligacion(1, "A una cuota", 100_000.0, 2, 100_000.0, 1, 0.0)),
        )
        assertTrue(TramosDeInteres.de(MotorProyeccion.proyectar(sinInteres)).isEmpty())
    }

    // --- Plazo de algunas deudas ---

    private val corte = 1_750_000_000_000L
    private val despuesDelCorte = corte + 5 * 24 * 60 * 60 * 1000L
    private val dia = 24 * 60 * 60 * 1000L

    private val visa = Instrumento(
        id = 2,
        tipo = TipoInstrumento.TARJETA_CREDITO,
        alias = "Visa *5678",
        last4 = "5678",
        tasaMensual = tasa,
    )

    private val creditoProducto = Instrumento(
        id = 1,
        tipo = TipoInstrumento.CREDITO,
        alias = "Crédito *4321",
        last4 = "4321",
        tasaEfectivaAnual = 0.1443,
    )

    private fun portafolio() = ConstructorPortafolio.construir(
        productos = listOf(visa, creditoProducto),
        movimientos = listOf(
            Movimiento(
                id = 11,
                instrumentoId = visa.id,
                tipo = TipoMovimiento.COMPRA,
                fechaHora = corte - 10 * dia,
                valor = 2_929_000.0,
                contraparte = "Compra 11",
                cuotaActual = 7,
                cuotaTotal = 42,
                valorCuota = 2_929_000.0 / 42,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            ),
        ),
        extractos = listOf(
            Statement(
                id = 1,
                instrumentoId = visa.id,
                periodoInicio = corte - 30 * dia,
                periodoFin = corte,
                pagarAntesDe = corte + 15 * dia,
                pagoMinimo = 120_000.0,
                pagoTotal = 2_510_000.0,
                saldoTotal = 2_510_000.0,
                otrosCargos = 25_893.0,
            ),
            Statement(
                id = 2,
                instrumentoId = creditoProducto.id,
                periodoInicio = corte - 30 * dia,
                periodoFin = corte,
                pagarAntesDe = corte + 15 * dia,
                pagoMinimo = 467_188.0,
                pagoTotal = 467_188.0,
                saldoTotal = 20_923_332.0,
                saldoCapital = 20_923_332.0,
                otrosCargos = 153_448.0,
            ),
        ),
        hoy = despuesDelCorte,
    )

    @Test
    fun `la deuda se separa entre tarjetas y creditos sin perder un peso`() {
        val p = portafolio()
        assertEquals(
            p.deudaTotal,
            p.deudaEn(ClaseProducto.TARJETA) + p.deudaEn(ClaseProducto.CREDITO),
            0.01,
        )
        assertEquals(20_923_332.0, p.deudaEn(ClaseProducto.CREDITO), 1.0)
    }

    @Test
    fun `solo las tarjetas se pagan mucho antes que todo junto`() {
        val p = portafolio()
        val tarjetas = p.soloDe(setOf(visa.id))

        assertEquals(p.deudaEn(ClaseProducto.TARJETA), tarjetas.deudaTotal, 0.01)
        assertTrue(tarjetas.snapshot.creditos.isEmpty())
        assertTrue(tarjetas.mesesPagandoLoExigido < p.mesesPagandoLoExigido)
        // Lo que aporta cada producto es lo mismo que en el total.
        assertTrue(tarjetas.base.interesTotalRemanente < p.base.interesTotalRemanente)
    }

    @Test
    fun `con todas elegidas es el mismo portafolio`() {
        val p = portafolio()
        assertSame(p, p.soloDe(setOf(visa.id, creditoProducto.id)))
    }

    @Test
    fun `sin ninguna elegida no hay deudas que proyectar`() {
        val ninguna = portafolio().soloDe(emptySet())
        assertTrue(!ninguna.hayDeudas)
        assertEquals(0.0, ninguna.deudaTotal, 0.001)
    }
}
