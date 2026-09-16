package com.fime.importer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.di.AppContainer
import com.fime.sms.LectorSmsRecientes
import com.fime.sms.ResultadoSms
import com.fime.sms.SmsProcessor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Aplica a la base **real** del teléfono los arreglos que trae esta versión, sin
 * perder nada de lo que ya hay.
 *
 * No es una prueba: es la rutina de actualización que se corre a mano cuando un
 * arreglo cambia cómo se interpreta algo ya importado. Hace falta porque las
 * correcciones viven en el camino de importación, así que lo guardado antes se
 * quedó con la lectura vieja.
 *
 * **Nada de esto borra movimientos.** Se vuelven a pasar los mismos archivos por
 * el importador corregido y la huella de de-duplicación descarta lo que ya está;
 * lo único que se elimina son los **cortes** de Nu, que se reconstruyen acto
 * seguido —y borrar un corte solo desvincula sus movimientos, no los borra
 * (`ForeignKey.SET_NULL`)—.
 *
 * **Nunca con `connectedAndroidTest`**, que desinstala la app. Se lanza así:
 *
 * ```
 * ./gradlew :app:installFullDebug :app:installFullDebugAndroidTest
 * adb shell am instrument -w \
 *   -e class com.fime.importer.ActualizarDatos#actualizar \
 *   -e clavePdf <cedula> \
 *   fime.echavarrias.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ActualizarDatos {

    private val clave: String
        get() = InstrumentationRegistry.getArguments().getString("clavePdf").orEmpty()

    private val diasSms: Int
        get() = InstrumentationRegistry.getArguments().getString("diasSms")?.toIntOrNull()
            ?: LectorSmsRecientes.DIAS_POR_DEFECTO

    private fun asset(nombre: String) =
        InstrumentationRegistry.getInstrumentation().context.assets.open(nombre)

    @Test
    fun actualizar() = runTest {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val app = AppContainer(ctx)
        val importer = StatementImporter(app.instrumentos, app.movimientos, app.statements)

        val antes = app.movimientos.observarTodos().first().size
        println("ACTUALIZAR>> movimientos antes: $antes")

        // --- 1. Nu: reconstruir sus cortes ----------------------------------
        //
        // El periodo facturado terminaba guardándose con la fecha de corte (el
        // 20) en vez del último día facturado (el 19). Ese campo separa un corte
        // del siguiente en toda la app, así que hay que rehacer las filas: se
        // borran y se vuelven a importar los mismos PDF.
        val nu = app.instrumentos.observarTarjetas().first()
            .firstOrNull { it.emisor.equals("Nu", ignoreCase = true) }

        if (nu != null) {
            val cortes = app.statements.observarPorInstrumento(nu.id).first()
            cortes.forEach { app.statements.eliminar(it) }
            println("ACTUALIZAR>> cortes de ${nu.alias} eliminados para rehacer: ${cortes.size}")
        }

        // El orden importa: primero julio y después agosto, para que el
        // refinanciado que quede vivo sea el del corte más reciente.
        listOf(
            "extracto_nu_tarjeta_julio.pdf",
            "extracto_nu_tarjeta.pdf",
            "extracto_nu_cuenta.pdf",
            // El corte de septiembre de la Gold, que llegó en PDF.
            "extracto_visa_sep.pdf",
        ).forEach { nombre ->
            val r = asset(nombre).use { importer.importar(it, nombre, clave) }
            println("ACTUALIZAR>> $nombre -> ${resumen(r)}")
        }

        // --- 2. Los pagos de tarjeta que salieron de la cuenta ---------------
        //
        // Ahora el importador los cruza contra la tarjeta de su franquicia. Se
        // vuelven a pasar los informes de la cuenta para que se apliquen.
        listOf("mov_cuenta_sep.pdf" to null, "MovimientosTusCuentasBancolombia18Ago2026.xlsx" to null)
            .forEach { (nombre, pass) ->
                val r = if (nombre.endsWith(".pdf")) {
                    asset(nombre).use { importer.importar(it, nombre, pass) }
                } else {
                    val cuenta = app.instrumentos.observarCuentas().first()
                        .firstOrNull { it.last4 == "7462" } ?: return@forEach
                    val movs = asset(nombre).use { MovimientosCuentaParser.parse(it) }
                    importer.importarMovimientosCuenta(movs, cuenta.id)
                }
                println("ACTUALIZAR>> $nombre -> ${resumen(r)}")
            }

        // --- 3. SMS ----------------------------------------------------------
        val sms = SmsProcessor(
            instrumentos = app.instrumentos,
            movimientos = app.movimientos,
            noReconocidos = app.smsNoReconocidoDao,
            statements = app.statements,
        )
        var deSms = 0
        val mensajes = LectorSmsRecientes.leer(ctx, dias = diasSms)
        mensajes.forEach { m ->
            if (sms.procesar(m.remitente, m.cuerpo, m.recibidoEn) is ResultadoSms.Registrado) deSms++
        }
        println("ACTUALIZAR>> SMS de $diasSms días: ${mensajes.size} leídos, $deSms nuevos")

        // --- 4. Cómo quedó ---------------------------------------------------
        val despues = app.movimientos.observarTodos().first()
        println("ACTUALIZAR>> movimientos después: ${despues.size} (antes $antes)")

        app.instrumentos.observarActivos().first().forEach { p ->
            val corte = app.statements.ultimo(p.id)
            val abonos = despues.count {
                it.instrumentoId == p.id && it.tipo == TipoMovimiento.ABONO &&
                    corte != null && it.fechaHora > corte.periodoFin
            }
            val etiqueta = if (p.tipo == TipoInstrumento.TARJETA_CREDITO) " abonosPostCorte=$abonos" else ""
            println("ACTUALIZAR>> ${p.alias} *${p.last4} corte=${corte?.periodoFin}$etiqueta")
        }
    }

    private fun resumen(r: ResultadoImportacion): String = when (r) {
        is ResultadoImportacion.Ok ->
            "OK nuevos=${r.movimientosNuevos} dup=${r.movimientosDuplicados} avisos=${r.avisos}"
        is ResultadoImportacion.Error -> "ERROR ${r.mensaje}"
        is ResultadoImportacion.RequiereContrasena -> "pide contraseña"
        is ResultadoImportacion.FaltaElegirTarjeta -> "falta elegir tarjeta"
        is ResultadoImportacion.FaltaElegirCuenta -> "falta elegir cuenta"
    }
}
