package com.fime.domain.simulador

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Obligaciones tomadas de la Visa *5678 real, cada una con su plazo propio.
 * Tasa vigente 2.1285 % mensual.
 */
class SimuladoresTest {

    private val tasa = 0.021285

    private fun obligacion(id: Long, valor: Double, cuotas: Int, restantes: Int, i: Double = tasa) =
        Obligacion(
            id = id,
            descripcion = "Compra $id",
            valorOriginal = valor,
            cuotaCapital = valor / cuotas,
            cuotasRestantes = restantes,
            tasaMensual = i,
        )

    private val portafolio = Snapshot(
        obligaciones = listOf(
            obligacion(1, 2_929_000.0, 42, 36),
            obligacion(2, 2_100_000.0, 42, 36),
            obligacion(3, 554_400.0, 13, 12),
            obligacion(4, 335_000.0, 13, 12),
        ),
        cuotaManejo = 25_893.0,
        cupoTotal = 8_600_000.0,
        ingresoBase = 3_094_561.0,
    )

    // --- Fórmulas cerradas contra simulación ---

    @Test
    fun `la formula cerrada del interes coincide con sumar mes a mes`() {
        val o = obligacion(1, 1_200_000.0, 12, 12)

        // I = i·S·(r+1)/2
        val cerrada = o.interesRemanente

        // Sumando el interés de cada mes sobre el saldo decreciente.
        var suma = 0.0
        for (m in 1..o.cuotasRestantes) {
            val saldo = o.cuotaCapital * (o.cuotasRestantes - m + 1)
            suma += o.tasaMensual * saldo
        }

        assertEquals(suma, cerrada, 0.01)
    }

    @Test
    fun `el motor reproduce el interes remanente del portafolio`() {
        val p = MotorProyeccion.proyectar(portafolio)
        val porFormula = portafolio.obligaciones.sumOf { it.interesRemanente }
        assertEquals(porFormula, p.interesTotalRemanente, 1.0)
    }

    @Test
    fun `cada obligacion usa su propia tasa`() {
        // Dos compras iguales con tasas distintas no pueden dar lo mismo.
        val barata = obligacion(1, 1_000_000.0, 12, 12, i = 0.01)
        val cara = obligacion(2, 1_000_000.0, 12, 12, i = 0.03)

        assertTrue(cara.interesRemanente > barata.interesRemanente * 2.5)
    }

    @Test
    fun `una compra a una cuota no genera intereses`() {
        val o = obligacion(1, 25_200.0, 1, 1, i = 0.0)
        assertEquals(0.0, o.interesRemanente, 0.001)
        assertTrue(!o.generaIntereses)
    }

    // --- Motor de proyección ---

    @Test
    fun `el pago decrece a medida que se extinguen las obligaciones`() {
        val p = MotorProyeccion.proyectar(portafolio)

        // Las de 12 cuotas terminan antes que las de 36.
        assertTrue(p.meses[0].pago > p.meses[13].pago)
        assertEquals(4, p.meses[0].obligacionesVivas)
        assertEquals(2, p.meses[13].obligacionesVivas)
    }

    @Test
    fun `la cuota de manejo se cobra aunque no quede deuda`() {
        val p = MotorProyeccion.proyectar(portafolio)
        // Es gasto fijo del producto: mezclarla con la deuda haría creer que
        // desaparece al terminar de pagar.
        assertTrue(p.meses.all { it.fijos >= 25_893.0 })
    }

    @Test
    fun `la carga financiera se mide contra el ingreso`() {
        val p = MotorProyeccion.proyectar(portafolio)
        val (mes, carga) = p.picoDeCarga!!

        assertEquals("El mes más apretado es el primero", 1, mes)
        assertTrue("La carga debe ser una fracción sensata", carga in 0.05..2.0)
    }

    // --- Simulador 1: añadir ---

    @Test
    fun `anadir una compra sube el pago y el interes`() {
        val r = SimuladorAnadir.simular(portafolio, 1_000_000.0, 12, tasa)
        r as ResultadoSimulacion.Ok

        assertTrue(r.comparacion.deltaInteres > 0)
        assertTrue(r.comparacion.deltaPrimerPago > 0)
    }

    @Test
    fun `el costo de diferir crece con el plazo`() {
        val corto = SimuladorAnadir.simular(portafolio, 1_000_000.0, 6, tasa)
        val largo = SimuladorAnadir.simular(portafolio, 1_000_000.0, 36, tasa)

        corto as ResultadoSimulacion.Ok
        largo as ResultadoSimulacion.Ok

        // i·(k+1)/2 crece linealmente con k.
        assertTrue(largo.comparacion.deltaInteres > corto.comparacion.deltaInteres * 4)
    }

    @Test
    fun `una compra a una cuota no anade intereses`() {
        val r = SimuladorAnadir.simular(portafolio, 100_000.0, 1, tasa)
        r as ResultadoSimulacion.Ok

        assertEquals(0.0, r.comparacion.deltaInteres, 1.0)
        assertTrue(r.notas.any { it.contains("una cuota") })
    }

    @Test
    fun `sin cupo se bloquea y se dice el maximo`() {
        val r = SimuladorAnadir.simular(portafolio, 50_000_000.0, 12, tasa)
        r as ResultadoSimulacion.NoSePuede

        assertTrue(r.motivo is Infactible.SinCupo)
        assertTrue(r.explicacion.contains("cupo"))
    }

    @Test
    fun `la capacidad maxima respeta el umbral de carga`() {
        val maximo = SimuladorAnadir.capacidadMaxima(
            snapshot = portafolio,
            cuotas = 12,
            tasaMensual = tasa,
            umbralCarga = 0.40,
        )

        val r = SimuladorAnadir.simular(portafolio, maximo, 12, tasa)
        r as ResultadoSimulacion.Ok
        assertTrue(
            "Con el máximo la carga no debe pasar del umbral",
            (r.comparacion.escenario.picoDeCarga?.second ?: 0.0) <= 0.41,
        )
    }

    // --- Simulador 2: abonar ---

    @Test
    fun `el ahorro optimo no siempre coincide con la avalancha`() {
        // Una deuda cara pero corta contra una barata pero larga.
        val corta = obligacion(1, 100_000.0, 2, 2, i = 0.03)
        val larga = obligacion(2, 100_000.0, 36, 36, i = 0.015)

        // Por tasa ganaría la corta; por ahorro por peso, la larga.
        assertTrue(corta.tasaMensual > larga.tasaMensual)
        assertTrue(larga.ahorroPorPeso > corta.ahorroPorPeso)
    }

    @Test
    fun `abonar reduce el interes total`() {
        val r = SimuladorAbono.simular(portafolio, 1_000_000.0)
        r as ResultadoSimulacion.Ok

        assertTrue(r.comparacion.deltaInteres < 0)
    }

    @Test
    fun `reducir plazo ahorra mas que reducir cuota`() {
        val plazo = SimuladorAbono.simular(portafolio, 500_000.0, modo = ModoAbono.REDUCIR_PLAZO)
        val cuota = SimuladorAbono.simular(portafolio, 500_000.0, modo = ModoAbono.REDUCIR_CUOTA)

        plazo as ResultadoSimulacion.Ok
        cuota as ResultadoSimulacion.Ok

        assertTrue(
            "Reducir plazo elimina meses completos, con sus cargos fijos",
            plazo.comparacion.deltaTotal <= cuota.comparacion.deltaTotal,
        )
    }

    @Test
    fun `las deudas al cero por ciento quedan fuera de la cola`() {
        val conGratis = portafolio.copy(
            obligaciones = portafolio.obligaciones + obligacion(9, 200_000.0, 1, 1, i = 0.0),
        )
        val r = SimuladorAbono.simular(conGratis, 150_000.0)
        r as ResultadoSimulacion.Ok

        assertTrue(r.notas.any { it.contains("0 %") })
    }

    @Test
    fun `el piso de liquidez protege el fondo de emergencia`() {
        val r = SimuladorAbono.simular(portafolio, 500_000.0, pisoLiquidez = 600_000.0)
        r as ResultadoSimulacion.NoSePuede

        assertTrue(r.motivo is Infactible.SinLiquidez)
    }

    @Test
    fun `cancelar una obligacion libera su cuota para siempre`() {
        // Alcanza para cerrar la de 554.400 completa.
        val r = SimuladorAbono.simular(
            portafolio,
            600_000.0,
            estrategia = Estrategia.BOLA_DE_NIEVE,
        )
        r as ResultadoSimulacion.Ok

        assertTrue(r.notas.any { it.contains("Cancelas por completo") })
        assertTrue(r.notas.any { it.contains("al mes de forma permanente") })
    }

    // --- Simulador 3: sostener un pago mensual ---

    /** El mismo portafolio, más el crédito real: es donde vive la mayor parte del plazo. */
    private val conCredito = portafolio.copy(
        creditos = listOf(
            CreditoFrances(
                id = 10,
                descripcion = "Crédito *4321",
                saldoCapital = 20_923_332.0,
                tasaMensual = 0.011297,
                cuotaTotal = 467_188.0,
                seguro = 92_046.0,
                otrosConceptos = 61_402.0,
            ),
        ),
    )

    @Test
    fun `un monto por debajo de la cuota exigida no es un escenario`() {
        val exigido = MotorProyeccion.proyectar(conCredito).pagoDelPrimerMes
        val r = SimuladorSostener.simular(conCredito, exigido * 0.5)
        r as ResultadoSimulacion.NoSePuede

        assertTrue(r.motivo is Infactible.PorDebajoDeLaCuota)
        // No basta con negarse: hay que decir cuál es la cifra a superar.
        assertTrue(r.explicacion.contains(exigido.toLong().toString()))
    }

    @Test
    fun `sostener un pago fijo adelanta la fecha de salida`() {
        val exigido = MotorProyeccion.proyectar(conCredito).pagoDelPrimerMes
        val r = SimuladorSostener.simular(conCredito, exigido + 500_000.0)
        r as ResultadoSimulacion.Ok

        assertTrue("Quedas libre antes", r.comparacion.deltaMeses < 0)
        assertTrue("Y pagas menos intereses", r.comparacion.deltaInteres < 0)
    }

    @Test
    fun `pagar mas cada mes adelanta mas`() {
        val exigido = MotorProyeccion.proyectar(conCredito).pagoDelPrimerMes

        val poco = SimuladorSostener.simular(conCredito, exigido + 200_000.0)
        val mucho = SimuladorSostener.simular(conCredito, exigido + 800_000.0)

        poco as ResultadoSimulacion.Ok
        mucho as ResultadoSimulacion.Ok

        assertTrue(mucho.comparacion.deltaMeses < poco.comparacion.deltaMeses)
        assertTrue(mucho.comparacion.deltaInteres < poco.comparacion.deltaInteres)
    }

    @Test
    fun `el excedente crece solo cuando una deuda se acaba`() {
        val exigido = MotorProyeccion.proyectar(conCredito).pagoDelPrimerMes
        val p = MotorProyeccion.proyectar(conCredito, presupuestoMensual = exigido)

        // Sin poner un peso de más, el compromiso de sostener la cuota de hoy ya
        // acorta el plan: lo que el banco deja de exigir se reinvierte.
        assertTrue(p.mesesLibreDeDeuda < MotorProyeccion.proyectar(conCredito).mesesLibreDeDeuda)
        assertTrue("Hay prepago desde que baja lo exigido", p.meses.any { it.prepago > 0 })
    }

    @Test
    fun `el pago del mes nunca baja del compromiso mientras haya deuda`() {
        val exigido = MotorProyeccion.proyectar(conCredito).pagoDelPrimerMes
        val comprometido = exigido + 300_000.0
        val p = MotorProyeccion.proyectar(conCredito, presupuestoMensual = comprometido)

        // Salvo el último mes, que solo cobra lo que falta.
        p.meses.dropLast(1).forEach {
            assertTrue(
                "El mes ${it.numero} pagó ${it.pago}, menos que el compromiso",
                it.pago >= comprometido - 1.0,
            )
        }
    }

    @Test
    fun `prepagar no adelanta mas cuotas de las que existen`() {
        // Un monto absurdo no puede dejar el plan en negativo ni ciclar.
        val p = MotorProyeccion.proyectar(conCredito, presupuestoMensual = 100_000_000.0)

        assertEquals("Se salda de una", 1, p.mesesLibreDeDeuda)
        assertTrue(p.meses.last().saldoAlCierre < 1.0)
    }

    @Test
    fun `las compras al cero por ciento no reciben el abono`() {
        val conGratis = conCredito.copy(
            obligaciones = conCredito.obligaciones + obligacion(9, 200_000.0, 4, 4, i = 0.0),
        )
        val exigido = MotorProyeccion.proyectar(conGratis).pagoDelPrimerMes
        val r = SimuladorSostener.simular(conGratis, exigido + 300_000.0)
        r as ResultadoSimulacion.Ok

        assertTrue(r.notas.any { it.contains("0 %") })
    }

    // --- Simulador 4: rediferir ---

    @Test
    fun `ampliar el plazo baja la cuota pero sube el interes`() {
        val r = SimuladorRediferir.simular(portafolio, 3, nuevoPlazo = 24, tasaNueva = tasa)
        r as ResultadoSimulacion.Ok

        assertTrue("La cuota baja", r.comparacion.deltaPrimerPago < 0)
        assertTrue("El interés sube", r.comparacion.deltaInteres > 0)
        assertTrue(r.notas.any { it.contains("peso que te alivias") })
    }

    @Test
    fun `reducir el plazo sube la cuota y ahorra intereses`() {
        val r = SimuladorRediferir.simular(portafolio, 1, nuevoPlazo = 12, tasaNueva = tasa)
        r as ResultadoSimulacion.Ok

        assertTrue(r.comparacion.deltaPrimerPago > 0)
        assertTrue(r.comparacion.deltaInteres < 0)
    }

    @Test
    fun `rediferir a una tasa mayor lo advierte primero`() {
        val original = portafolio.obligaciones.first { it.id == 3L }
        val r = SimuladorRediferir.simular(
            portafolio,
            obligacionId = 3,
            nuevoPlazo = 24,
            tasaNueva = original.tasaMensual * 1.5,
        )
        r as ResultadoSimulacion.Ok

        // La re-tarifación encabeza: es lo que no se ve mirando solo la cuota.
        assertTrue(r.notas.first().contains("re-precian"))
    }

    @Test
    fun `el plazo minimo para una cuota objetivo es infactible si no cubre el interes`() {
        val saldo = 1_000_000.0
        val interes = saldo * tasa

        assertNull(SimuladorRediferir.plazoParaCuota(saldo, tasa, interes))
        assertNull(SimuladorRediferir.plazoParaCuota(saldo, tasa, interes * 0.9))

        val viable = SimuladorRediferir.plazoParaCuota(saldo, tasa, interes + 50_000)
        assertTrue(viable != null && viable > 0)
    }

    // --- Crédito francés ---

    @Test
    fun `el credito no se extingue si la cuota no cubre el interes`() {
        val c = CreditoFrances(
            id = 1,
            descripcion = "Crédito",
            saldoCapital = 20_923_332.0,
            tasaMensual = 0.011297,
            cuotaTotal = 200_000.0,
            seguro = 92_046.0,
        )

        assertTrue(!c.esFactible)
        assertNull(c.mesesRestantes)
    }

    @Test
    fun `el credito real se extingue en un plazo razonable`() {
        val c = CreditoFrances(
            id = 1,
            descripcion = "Crédito 4321",
            saldoCapital = 20_923_332.0,
            tasaMensual = 0.011297,
            cuotaTotal = 467_188.0,
            seguro = 92_046.0,
            otrosConceptos = 61_402.0,
        )

        assertTrue(c.esFactible)
        // Con 313.740 disponibles sobre 20,9 millones al 1,13 %.
        val meses = c.mesesRestantes!!
        assertTrue("Debería rondar los 8-12 años", meses in 90..145)
    }

    @Test
    fun `solo lo disponible ataca el capital del credito`() {
        val c = CreditoFrances(
            id = 1,
            descripcion = "Crédito",
            saldoCapital = 1_000_000.0,
            tasaMensual = 0.01,
            cuotaTotal = 100_000.0,
            seguro = 20_000.0,
            otrosConceptos = 10_000.0,
        )

        // 100.000 - 30.000 de cargos que no amortizan.
        assertEquals(70_000.0, c.disponible, 0.01)
    }
}
