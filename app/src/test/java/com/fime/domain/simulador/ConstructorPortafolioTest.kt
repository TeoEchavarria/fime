package com.fime.domain.simulador

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cifras reales de la Visa *5678 y del Crédito *4321.
 *
 * Este test existe porque el panel principal y el simulador calculaban la misma
 * deuda con motores distintos y daban 125 y 124 meses. Ahora los dos salen de
 * [ConstructorPortafolio], así que cualquier divergencia futura rompe aquí.
 */
class ConstructorPortafolioTest {

    private val corte = 1_750_000_000_000L
    private val despuesDelCorte = corte + 5 * 24 * 60 * 60 * 1000L

    private val visa = Instrumento(
        id = 2,
        tipo = TipoInstrumento.TARJETA_CREDITO,
        alias = "Visa *5678",
        last4 = "5678",
        cupoTotal = 8_600_000.0,
        tasaMensual = 0.021285,
    )

    private val credito = Instrumento(
        id = 1,
        tipo = TipoInstrumento.CREDITO,
        alias = "Crédito *4321",
        last4 = "4321",
        tasaEfectivaAnual = 0.1443,
    )

    private fun extractoVisa(
        pagoMinimo: Double = 695_914.0,
        interesesCorrientes: Double = 78_768.46,
    ) = Statement(
        id = 1,
        instrumentoId = visa.id,
        periodoInicio = corte - 30L * 24 * 60 * 60 * 1000,
        periodoFin = corte,
        pagarAntesDe = corte + 15L * 24 * 60 * 60 * 1000,
        pagoMinimo = pagoMinimo,
        pagoTotal = 4_234_967.0,
        saldoTotal = 4_234_967.0,
        interesesCorrientes = interesesCorrientes,
        otrosCargos = 25_893.0,
    )

    private val extractoCredito = Statement(
        id = 2,
        instrumentoId = credito.id,
        periodoInicio = corte - 30L * 24 * 60 * 60 * 1000,
        periodoFin = corte,
        pagarAntesDe = corte + 15L * 24 * 60 * 60 * 1000,
        pagoMinimo = 467_188.0,
        pagoTotal = 467_188.0,
        saldoTotal = 20_923_332.0,
        saldoCapital = 20_923_332.0,
        otrosCargos = 153_448.0,
    )

    private fun compra(
        id: Long,
        valor: Double,
        cuotaActual: Int,
        cuotaTotal: Int,
        conciliado: Boolean = true,
    ) = Movimiento(
        id = id,
        instrumentoId = visa.id,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = corte - 10L * 24 * 60 * 60 * 1000,
        valor = valor,
        contraparte = "Compra $id",
        cuotaActual = cuotaActual,
        cuotaTotal = cuotaTotal,
        valorCuota = valor / cuotaTotal,
        fuente = FuenteMovimiento.EXTRACTO,
        conciliado = conciliado,
    )

    private fun abono(instrumentoId: Long, valor: Double) = Movimiento(
        id = 900 + instrumentoId,
        instrumentoId = instrumentoId,
        tipo = TipoMovimiento.ABONO,
        fechaHora = despuesDelCorte,
        valor = valor,
        contraparte = "Pago",
        fuente = FuenteMovimiento.EXTRACTO,
        conciliado = true,
    )

    // --- Defecto 1: la cuota tiene que descontar lo ya pagado ---

    @Test
    fun `lo que falta del corte descuenta los abonos posteriores`() {
        val sinPagar = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = emptyList(),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )
        assertEquals(695_914.0, sinPagar.faltaDeEsteCorte, 0.01)

        val pagadoAMedias = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(abono(visa.id, 400_000.0)),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )
        assertEquals(295_914.0, pagadoAMedias.faltaDeEsteCorte, 0.01)
    }

    @Test
    fun `una tarjeta ya pagada no sigue pidiendo su cuota`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(abono(visa.id, 695_914.0)),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        // Era el bug: el saldo sí restaba el abono, la cuota no, y la pantalla
        // seguía diciendo "tienes que pagar 695.914" sobre algo ya cubierto.
        assertEquals(0.0, p.faltaDeEsteCorte, 0.01)
        // Pagar de más tampoco puede dejarlo en negativo.
        val exceso = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(abono(visa.id, 2_000_000.0)),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )
        assertEquals(0.0, exceso.faltaDeEsteCorte, 0.01)
    }

    // --- Defecto 3: el interés no se cobra sobre el saldo completo ---

    @Test
    fun `el interes se calibra contra el que cobro el banco`() {
        // Sin detalle de compras hay que inferir el plan del mínimo. La tasa
        // efectiva sale del interés real del extracto, no de la nominal: aplicar
        // 2,1285 % al saldo completo lo sobreestimaba un 52 %.
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = emptyList(),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        val interesProyectado = p.desglose.lineas.single().interes
        assertEquals(
            "Debe reproducir el interés del extracto, no el del saldo completo",
            78_768.46,
            interesProyectado,
            1.0,
        )

        val sobreSaldoCompleto = 4_234_967.0 * 0.021285
        assertTrue(sobreSaldoCompleto > interesProyectado * 1.1)
    }

    // --- Defecto 4: una deuda por compra, no una por tarjeta ---

    @Test
    fun `con detalle de cuotas cada compra es una obligacion propia`() {
        val compras = listOf(
            compra(11, 2_929_000.0, cuotaActual = 7, cuotaTotal = 42),
            compra(12, 554_400.0, cuotaActual = 2, cuotaTotal = 13),
            // A una cuota: no genera intereses.
            compra(13, 100_000.0, cuotaActual = 1, cuotaTotal = 1),
        )
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = compras,
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        val diferidas = p.snapshot.obligaciones.filter { it.id > 0 }
        assertEquals("Solo las diferidas a más de una cuota", 2, diferidas.size)
        assertTrue("Todas apuntan a su tarjeta", diferidas.all { it.instrumentoId == visa.id })

        // El plazo lo marca la compra más larga, no una división del saldo total.
        assertEquals(36, diferidas.maxOf { it.cuotasRestantes })
        assertTrue("El plan respeta ese plazo", p.mesesPagandoLoExigido >= 36)
    }

    @Test
    fun `el saldo que no esta diferido se cobra en el proximo corte al cero por ciento`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(compra(11, 1_000_000.0, cuotaActual = 1, cuotaTotal = 10)),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        val sinDiferir = p.snapshot.obligaciones.single { it.id < 0 }
        assertEquals(1, sinDiferir.cuotasRestantes)
        assertEquals(0.0, sinDiferir.tasaMensual, 1e-9)
        // Deuda 4.234.967 menos el millón diferido.
        assertEquals(3_234_967.0, sinDiferir.cuotaCapital, 1.0)
    }

    @Test
    fun `sin detalle de compras el plan se reconstruye del minimo y no dice un mes`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = emptyList(),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        // Si el banco pide 695.914 sobre un saldo de 4.234.967, está financiando
        // el resto. Asumir que se cobra todo de una diría "libre en 1 mes".
        assertTrue("Tiene que durar varios meses", p.mesesPagandoLoExigido > 5)
        assertTrue(p.avisos.isEmpty())
    }

    @Test
    fun `un minimo que no baja el capital se avisa en vez de inventar un plazo`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = emptyList(),
            // Un mínimo que apenas cubre intereses y cuota de manejo.
            extractos = listOf(extractoVisa(pagoMinimo = 90_000.0)),
            hoy = despuesDelCorte,
        )

        assertTrue(p.avisos.any { it.contains("no alcanza a bajar el capital") })
    }

    @Test
    fun `si faltan movimientos el saldo no se pierde, se cobra al proximo corte`() {
        // Es el invariante que protege del error peligroso: con datos incompletos
        // el plan tiene que salir MÁS exigente, nunca más corto que la realidad.
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(compra(11, 120_000.0, cuotaActual = 1, cuotaTotal = 12)),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        val cubierto = p.snapshot.obligaciones.sumOf { it.saldoPendiente }
        assertEquals("Toda la deuda queda repartida en obligaciones", 4_234_967.0, cubierto, 1.0)
        // Lo desconocido se exige ya, así que la cuota del mes sube en vez de bajar.
        assertTrue(p.pagoDelProximoMes > extractoVisa().pagoMinimo)
    }

    @Test
    fun `truncar la lista de movimientos dispara la cuota del mes`() {
        // Este es el fallo que hacía que inicio dijera 4 millones y el simulador
        // 1 millón: truncaban la misma consulta a 200 y a 500. Una compra vieja
        // diferida a 42 cuotas se cae de cualquier tope por recencia, y su saldo
        // pasa a contarse como exigible en el próximo corte.
        val vieja = compra(11, 2_929_000.0, cuotaActual = 7, cuotaTotal = 42)
            .copy(fechaHora = corte - 400L * 24 * 60 * 60 * 1000)
        val reciente = compra(12, 554_400.0, cuotaActual = 2, cuotaTotal = 13)

        val completo = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(vieja, reciente),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )
        val truncado = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(reciente),
            extractos = listOf(extractoVisa()),
            hoy = despuesDelCorte,
        )

        assertTrue(
            "Perder una diferida vieja infla la cuota del mes",
            truncado.pagoDelProximoMes > completo.pagoDelProximoMes * 2,
        )
        // Por eso la proyección se alimenta de observarTodos() y no de
        // observarRecientes(): las dos pantallas tienen que ver lo mismo.
        assertEquals(
            "La deuda no cambia, solo cómo se reparte",
            completo.deudaTotal,
            truncado.deudaTotal,
            0.01,
        )
    }

    // --- Coherencia global ---

    @Test
    fun `el desglose suma exactamente el primer mes del plan`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa, credito),
            movimientos = listOf(
                compra(11, 2_929_000.0, cuotaActual = 7, cuotaTotal = 42),
                compra(12, 554_400.0, cuotaActual = 2, cuotaTotal = 13),
            ),
            extractos = listOf(extractoVisa(), extractoCredito),
            hoy = despuesDelCorte,
        )

        // Si el desglose y la proyección se separan, la pantalla estaría
        // explicando una cifra distinta de la que muestra.
        assertEquals(p.pagoDelProximoMes, p.desglose.total, 1.0)
        assertEquals(2, p.desglose.lineas.size)
    }

    @Test
    fun `los seguros del credito no amortizan y estiran el plazo`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(credito),
            movimientos = emptyList(),
            extractos = listOf(extractoCredito),
            hoy = despuesDelCorte,
        )

        val linea = p.desglose.lineas.single()
        assertEquals(153_448.0, linea.cargosFijos, 0.01)
        // De los 467.188 solo unos 77.369 bajan la deuda.
        assertEquals(77_369.0, linea.capital, 2_000.0)
        assertTrue("El crédito domina el plazo", p.mesesPagandoLoExigido > 100)
    }

    @Test
    fun `sostener la cuota adelanta la salida frente a pagar lo exigido`() {
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa, credito),
            movimientos = listOf(compra(11, 2_929_000.0, cuotaActual = 7, cuotaTotal = 42)),
            extractos = listOf(extractoVisa(), extractoCredito),
            hoy = despuesDelCorte,
        )

        assertTrue(p.mesesSosteniendo <= p.mesesPagandoLoExigido)
        assertTrue("Sostener ahorra intereses", p.interesAhorrado >= 0.0)
        // El monto que se sostiene es el del primer mes, y hay que poder nombrarlo.
        assertEquals(p.base.pagoDelPrimerMes, p.pagoDelProximoMes, 0.01)
    }

    @Test
    fun `una cuenta de ahorros no entra en la deuda`() {
        val ahorros = Instrumento(
            id = 3,
            tipo = TipoInstrumento.CUENTA,
            alias = "Ahorros",
            last4 = "1234",
            saldoInicial = 1_000_000.0,
        )
        val p = ConstructorPortafolio.construir(
            productos = listOf(ahorros),
            movimientos = emptyList(),
            extractos = emptyList(),
            hoy = despuesDelCorte,
        )

        assertEquals(0.0, p.deudaTotal, 0.01)
        assertTrue(!p.hayDeudas)
    }
    @Test
    fun `una compra atada a un extracto anterior ya termino de pagarse`() {
        // El corte vigente lista todas las diferidas vivas. La que sigue atada al
        // extracto 99 no fue refrescada por el 1: el banco ya no la imprime.
        val vigente = compra(21, 600_000.0, cuotaActual = 2, cuotaTotal = 6)
            .copy(statementId = 1)
        val vieja = compra(22, 300_000.0, cuotaActual = 2, cuotaTotal = 3)
            .copy(statementId = 99)

        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(vigente, vieja),
            extractos = listOf(extractoVisa().copy(id = 1)),
            hoy = despuesDelCorte,
        )

        val ids = p.snapshot.obligaciones.filter { it.id > 0 }.map { it.id }
        assertEquals(listOf(21L), ids)
    }

    @Test
    fun `las cuotas nunca suman mas capital que la deuda del producto`() {
        // Detalle desfasado: 6 cuotas de 100.000 (600.000) contra una deuda de 250.000.
        val extracto = extractoVisa().copy(id = 1, pagoTotal = 250_000.0, saldoTotal = 250_000.0)
        val p = ConstructorPortafolio.construir(
            productos = listOf(visa),
            movimientos = listOf(compra(31, 600_000.0, cuotaActual = 1, cuotaTotal = 6)),
            extractos = listOf(extracto),
            hoy = despuesDelCorte - 24L * 60 * 60 * 1000,
        )

        val capital = p.snapshot.obligaciones.sumOf { it.saldoPendiente }
        assertTrue("El capital proyectado ($capital) no puede pasar de la deuda", capital <= 250_000.5)
        assertTrue("Y se avisa", p.avisos.any { "detalle de cuotas" in it })
    }
}
