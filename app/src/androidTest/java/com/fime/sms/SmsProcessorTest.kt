package com.fime.sms

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fime.data.db.FimeDatabase
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifica el camino completo SMS → base de datos contra una instancia real de
 * Room en memoria: parseo, alta automática del instrumento, de-duplicación y
 * el efecto sobre el saldo.
 */
@RunWith(AndroidJUnit4::class)
class SmsProcessorTest {

    private lateinit var db: FimeDatabase
    private lateinit var procesador: SmsProcessor

    private val smsCompra =
        "Bancolombia: Compraste COP5.600,00 en NOVAVENTA con tu T.Cred *5678, " +
            "el 31/07/2026 a las 15:43. Estamos cerca."

    private val smsSalida =
        "Bancolombia: Transferiste \$4,500 desde tu cuenta *1234 a la cuenta " +
            "*00600001111 el 27/07/2026 a las 16:20. Estamos cerca."

    private val smsEntrada =
        "Bancolombia: Juan, recibiste una transferencia de CARLOS PEREZ RAMIREZ " +
            "por \$40,000.00 en tu cuenta *1234 conectada a la llave 1000000001 " +
            "el 31/07/26 a las 17:08."

    @Before
    fun preparar() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, FimeDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        procesador = SmsProcessor(
            instrumentos = InstrumentoRepository(db.instrumentoDao()),
            movimientos = MovimientoRepository(db.movimientoDao()),
            noReconocidos = db.smsNoReconocidoDao(),
        )
    }

    @After
    fun cerrar() = db.close()

    @Test
    fun unaCompraSeGuardaYCreaLaTarjeta() = runTest {
        val resultado = procesador.procesar("890255", smsCompra)
        assertTrue(resultado is ResultadoSms.Registrado)

        val tarjetas = db.instrumentoDao()
            .observarPorTipo(TipoInstrumento.TARJETA_CREDITO).first()
        assertEquals(1, tarjetas.size)
        assertEquals("5678", tarjetas[0].last4)
        // Se creó sola a partir del SMS, así que queda marcada para que el usuario la nombre.
        assertTrue(tarjetas[0].pendienteDeNombrar)

        val movimientos = db.movimientoDao().observarPorInstrumento(tarjetas[0].id).first()
        assertEquals(1, movimientos.size)
        assertEquals(5600.0, movimientos[0].valor, 0.001)
        assertEquals(TipoMovimiento.COMPRA, movimientos[0].tipo)
        assertEquals("NOVAVENTA", movimientos[0].contraparte)
    }

    @Test
    fun elMismoSmsDosVecesNoDuplicaLaDeuda() = runTest {
        assertTrue(procesador.procesar("890255", smsCompra) is ResultadoSms.Registrado)
        // El banco reenvía, o el receptor se dispara dos veces: no debe contar doble.
        assertEquals(ResultadoSms.Duplicado, procesador.procesar("890255", smsCompra))

        val tarjeta = db.instrumentoDao()
            .observarPorTipo(TipoInstrumento.TARJETA_CREDITO).first().single()
        assertEquals(1, db.movimientoDao().observarPorInstrumento(tarjeta.id).first().size)
        assertEquals(5600.0, db.movimientoDao().observarSaldo(tarjeta.id).first(), 0.001)
    }

    @Test
    fun entradasYSalidasSeCompensanEnElSaldoDeLaCuenta() = runTest {
        procesador.procesar("890255", smsSalida)
        procesador.procesar("890255", smsEntrada)

        val cuenta = db.instrumentoDao()
            .observarPorTipo(TipoInstrumento.CUENTA).first().single()
        assertEquals("1234", cuenta.last4)

        // Ambos mensajes son de la misma cuenta: 40.000 entran, 4.500 salen.
        assertEquals(35500.0, db.movimientoDao().observarSaldo(cuenta.id).first(), 0.001)
    }

    @Test
    fun unMensajeDelBancoSinFormatoConocidoQuedaEnLaBandeja() = runTest {
        val resultado = procesador.procesar(
            "890255",
            "Bancolombia: Tu clave dinamica es 483920. No la compartas.",
        )
        assertEquals(ResultadoSms.NoReconocido, resultado)

        val pendientes = db.smsNoReconocidoDao().observarPendientes().first()
        assertEquals(1, pendientes.size)
    }

    @Test
    fun unMensajePersonalNoSeGuardaEnNingunLado() = runTest {
        val resultado = procesador.procesar("+573001234567", "Hola, llego tarde")
        assertEquals(ResultadoSms.Ignorado, resultado)

        // Ni como movimiento ni en la bandeja: los SMS ajenos al banco no se almacenan.
        assertTrue(db.smsNoReconocidoDao().observarPendientes().first().isEmpty())
        assertTrue(db.movimientoDao().observarRecientes().first().isEmpty())
    }
}
