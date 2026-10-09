package com.fime.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fime.data.db.FimeDatabase
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.data.repo.MovimientoRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/**
 * El mismo gasto llega por dos caminos: el extracto lo trae con número de
 * autorización y el export de movimientos sin él.
 *
 * La huella primaria es *o* por referencia *o* por fecha, así que por
 * construcción esas dos filas nunca coinciden. En la Gold *5678 eso duplicó las
 * tres compras de MERCADO PAGO en "Deudas activas".
 */
@RunWith(AndroidJUnit4::class)
class DedupEntreFuentesTest {

    private lateinit var db: FimeDatabase
    private lateinit var movimientos: MovimientoRepository

    /** La tarjeta a la que cuelgan los movimientos: sin ella la FK falla. */
    private var tarjetaId: Long = 0

    @Before
    fun preparar() = runTest {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(ctx, FimeDatabase::class.java)
            .allowMainThreadQueries().build()
        movimientos = MovimientoRepository(db.movimientoDao())

        tarjetaId = db.instrumentoDao().insertar(
            Instrumento(
                tipo = TipoInstrumento.TARJETA_CREDITO,
                alias = "Gold *5678",
                last4 = "5678",
                tasaMensual = 0.021285,
            )
        )
    }

    @After
    fun cerrar() = db.close()

    private fun epoch(fecha: String, hora: Int = 0) =
        LocalDate.parse(fecha).atStartOfDay(ZoneId.systemDefault())
            .plusHours(hora.toLong()).toInstant().toEpochMilli()

    private fun compra(
        valor: Double,
        fecha: String,
        autorizacion: String? = null,
        hora: Int = 0,
        descripcion: String = "MERCADO PAGO COLOMBIA",
        tipo: TipoMovimiento = TipoMovimiento.COMPRA,
    ) = Movimiento(
        instrumentoId = tarjetaId,
        tipo = tipo,
        fechaHora = epoch(fecha, hora),
        valor = valor,
        contraparte = descripcion,
        numeroAutorizacion = autorizacion,
        fuente = FuenteMovimiento.EXTRACTO,
    )

    @Test
    fun laMismaCompraConYSinAutorizacionNoSeDuplica() = runTest {
        // Primero el extracto, que sí trae la autorización.
        val extracto = movimientos.registrarLote(
            listOf(
                compra(327_900.0, "2026-06-26", autorizacion = "394053"),
                compra(292_000.0, "2026-07-14", autorizacion = "332763"),
                compra(232_960.0, "2026-06-14", autorizacion = "423920"),
            )
        )
        assertEquals(3, extracto.nuevos)

        // Después el export de movimientos, con las mismas compras sin referencia.
        val export = movimientos.registrarLote(
            listOf(
                compra(327_900.0, "2026-06-26"),
                compra(292_000.0, "2026-07-14"),
                compra(232_960.0, "2026-06-14"),
            )
        )

        assertEquals("Ninguna es nueva", 0, export.nuevos)
        assertEquals(3, export.duplicados)
        assertEquals(3, db.movimientoDao().observarRecientes(50).first().size)
    }

    @Test
    fun dosComprasIgualesElMismoDiaSiguenSiendoDos() = runTest {
        // El ordinal es lo que las conserva: son gastos distintos, no un duplicado.
        val r = movimientos.registrarLote(
            listOf(
                compra(15_000.0, "2026-07-10", descripcion = "NEQUI"),
                compra(15_000.0, "2026-07-10", descripcion = "NEQUI"),
            )
        )

        assertEquals(2, r.nuevos)
    }

    @Test
    fun unaEntradaYUnaSalidaDelMismoValorNoSeConfunden() = runTest {
        val r = movimientos.registrarLote(
            listOf(
                compra(50_000.0, "2026-07-09", tipo = TipoMovimiento.TRANSFERENCIA_SALIDA),
                compra(50_000.0, "2026-07-09", tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA),
            )
        )

        assertEquals(2, r.nuevos)
    }

    @Test
    fun reimportarElMismoArchivoSigueSinDuplicar() = runTest {
        val lote = listOf(
            compra(327_900.0, "2026-06-26", autorizacion = "394053"),
            compra(15_000.0, "2026-07-10", descripcion = "NEQUI"),
            compra(15_000.0, "2026-07-10", descripcion = "NEQUI"),
        )

        assertEquals(3, movimientos.registrarLote(lote).nuevos)
        assertEquals(0, movimientos.registrarLote(lote).nuevos)
    }

    @Test
    fun unSmsDelGastoQueYaTraiaElExtractoNoEntraDosVeces() = runTest {
        // El extracto trae la fecha sin hora; el SMS, la hora exacta del día.
        movimientos.registrarLote(
            listOf(compra(85_410.0, "2026-07-15", autorizacion = "551200"))
        )

        val porSms = movimientos.registrar(
            compra(85_410.0, "2026-07-15", hora = 14, descripcion = "TIENDA D1")
                .copy(fuente = FuenteMovimiento.SMS)
        )

        assertNull("Es el mismo gasto", porSms)
    }

    @Test
    fun unGastoNuevoSiEntraAunqueYaHayaOtrosEseDia() = runTest {
        movimientos.registrarLote(
            listOf(compra(85_410.0, "2026-07-15", autorizacion = "551200"))
        )

        val otro = movimientos.registrar(compra(12_800.0, "2026-07-15", hora = 18))

        assertEquals(true, otro != null)
    }

    // --- Lo anotado a mano, que el banco fecha distinto -----------------------

    private fun aMano(valor: Double, fecha: String, hora: Int = 17) = compra(
        valor = valor,
        fecha = fecha,
        hora = hora,
        descripcion = "Pago Credito",
        tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
    ).copy(fuente = FuenteMovimiento.MANUAL)

    private fun delBanco(valor: Double, fecha: String, hora: Int = 4) = compra(
        valor = valor,
        fecha = fecha,
        hora = hora,
        descripcion = "PAGO CREDITO SUC VIRTUAL",
        tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
    )

    @Test
    fun loAnotadoAManoUnDiaAntesNoSeDuplicaConElExtracto() = runTest {
        // El caso real: el pago del crédito se anotó el 3 y el banco lo asentó
        // el 2. Antes entraba dos veces y la cuenta se iba $467.188 al rojo.
        movimientos.registrar(aMano(467_188.0, "2026-08-03"))

        val extracto = movimientos.registrarLote(listOf(delBanco(467_188.0, "2026-08-02")))

        assertEquals("Es el mismo pago", 0, extracto.nuevos)
        assertEquals(1, extracto.duplicados)

        val guardados = db.movimientoDao().observarRecientes(50).first()
        assertEquals(1, guardados.size)
        assertEquals(467_188.0, guardados.single().valor, 0.01)
        // Gana lo guardado, pero queda marcado como confirmado por el banco.
        assertEquals(FuenteMovimiento.MANUAL, guardados.single().fuente)
        assertEquals(true, guardados.single().conciliado)
    }

    @Test
    fun tambienCuandoElBancoLoAsientaUnDiaDespues() = runTest {
        movimientos.registrar(aMano(467_188.0, "2026-08-02"))

        val extracto = movimientos.registrarLote(listOf(delBanco(467_188.0, "2026-08-03")))

        assertEquals(0, extracto.nuevos)
        assertEquals(1, db.movimientoDao().observarRecientes(50).first().size)
    }

    @Test
    fun dosDiasDeDiferenciaYaSonDosMovimientos() = runTest {
        // El margen es de un día. Más allá son pagos distintos y juntarlos
        // escondería dinero que sí salió.
        movimientos.registrar(aMano(467_188.0, "2026-08-04"))

        val extracto = movimientos.registrarLote(listOf(delBanco(467_188.0, "2026-08-02")))

        assertEquals(1, extracto.nuevos)
        assertEquals(2, db.movimientoDao().observarRecientes(50).first().size)
    }

    @Test
    fun laCoincidenciaExactaGanaSobreLaDelDiaVecino() = runTest {
        // Dos pagos iguales en días seguidos, los dos anotados a mano. El
        // extracto trae los dos: cada uno tiene que casar con el suyo, no los
        // dos con el primero.
        movimientos.registrar(aMano(467_188.0, "2026-08-02"))
        movimientos.registrar(aMano(467_188.0, "2026-08-03"))

        val extracto = movimientos.registrarLote(
            listOf(delBanco(467_188.0, "2026-08-02"), delBanco(467_188.0, "2026-08-03"))
        )

        assertEquals(0, extracto.nuevos)
        assertEquals(2, db.movimientoDao().observarRecientes(50).first().size)
    }

    @Test
    fun elMargenNoAplicaAlSms() = runTest {
        // El SMS lleva la fecha del banco, así que un día de diferencia sí es
        // otro movimiento. Ensanchar el margen aquí borraría gastos reales.
        movimientos.registrar(
            compra(50_000.0, "2026-08-02", tipo = TipoMovimiento.TRANSFERENCIA_SALIDA)
                .copy(fuente = FuenteMovimiento.SMS)
        )

        val extracto = movimientos.registrarLote(
            listOf(delBanco(50_000.0, "2026-08-03"))
        )

        assertEquals(1, extracto.nuevos)
        assertEquals(2, db.movimientoDao().observarRecientes(50).first().size)
    }

    @Test
    fun unaEntradaAManoNoCasaConUnaSalidaDelBanco() = runTest {
        movimientos.registrar(
            aMano(467_188.0, "2026-08-03").copy(tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA)
        )

        val extracto = movimientos.registrarLote(listOf(delBanco(467_188.0, "2026-08-02")))

        assertEquals(1, extracto.nuevos)
    }
}
