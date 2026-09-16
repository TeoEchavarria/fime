package com.fime.importer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fime.data.db.entity.TipoInstrumento
import com.fime.di.AppContainer
import com.fime.sms.LectorSmsRecientes
import com.fime.sms.ResultadoSms
import com.fime.sms.SmsProcessor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Herramienta de un solo uso: repone la base de datos **real** del teléfono.
 *
 * No es una prueba. Es la rutina de recuperación que se corre a mano cuando hay
 * que reconstruir lo que se perdió, y por eso escribe en la base de verdad
 * ([AppContainer]) y no en una en memoria.
 *
 * **Nunca la ejecutes con `connectedAndroidTest`:** esa tarea desinstala la app
 * al terminar y se lleva la base entera por delante. Se lanza a mano, que no
 * desinstala nada:
 *
 * ```
 * ./gradlew :app:installFullDebug :app:installFullDebugAndroidTest
 * adb shell am instrument -w \
 *   -e class com.fime.importer.ReponerDatos#reponer \
 *   fime.echavarrias.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 *
 * Los archivos van en `app/src/androidTest/assets/`. Reimportar es seguro: la
 * huella de de-duplicación descarta lo que ya estaba.
 */
@RunWith(AndroidJUnit4::class)
class ReponerDatos {

    /** Los PDF de los bancos vienen cifrados con la cédula del titular. */
    private val clave: String
        get() = InstrumentationRegistry.getArguments().getString("clavePdf").orEmpty()

    /** Cuántos días de SMS releer para tapar el hueco. */
    private val diasSms: Int
        get() = InstrumentationRegistry.getArguments().getString("diasSms")?.toIntOrNull() ?: 50

    private fun asset(nombre: String) =
        InstrumentationRegistry.getInstrumentation().context.assets.open(nombre)

    @Test
    fun reponer() = runTest {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val app = AppContainer(ctx)
        val importer = StatementImporter(app.instrumentos, app.movimientos, app.statements)

        var nuevos = 0

        // Extractos que se identifican solos por los últimos cuatro dígitos.
        val extractos = listOf(
            "Extracto_202608_Amex_Detallado_0135.xlsx" to null,
            "Extracto_202608_Visa_Detallado_3480.xlsx" to null,
            "extracto_nu_tarjeta_julio.pdf" to clave,
            "extracto_nu_tarjeta.pdf" to clave,
            "extracto_nu_cuenta.pdf" to clave,
            // El export de cuentas en PDF (01 ago–11 sept) trae los pagos de
            // tarjeta y crédito que el SMS no reporta; se auto-enruta a la *7462
            // porque el propio PDF trae el número de cuenta.
            "mov_cuenta_sep.pdf" to null,
        )

        for ((nombre, pass) in extractos) {
            val r = asset(nombre).use { importer.importar(it, nombre, pass) }
            println("REPONER>> $nombre -> $r")
            if (r is ResultadoImportacion.Ok) nuevos += r.movimientosNuevos
        }

        // El export de movimientos de cuenta no dice a cuál pertenece: hay que
        // decírselo. Va a la cuenta de Bancolombia, la única que tiene *7462.
        val cuenta = app.instrumentos.observarActivos().first()
            .firstOrNull { it.tipo == TipoInstrumento.CUENTA && it.last4 == "7462" }
        if (cuenta != null) {
            val movs = asset("MovimientosTusCuentasBancolombia18Ago2026.xlsx")
                .use { MovimientosCuentaParser.parse(it) }
            val r = importer.importarMovimientosCuenta(movs, cuenta.id)
            println("REPONER>> movimientos de cuenta (${movs.size}) -> $r")
            if (r is ResultadoImportacion.Ok) nuevos += r.movimientosNuevos
        } else {
            println("REPONER>> no está la cuenta *7462: se omiten sus movimientos")
        }

        // Los SMS tapan el hueco entre el último informe y hoy. Se leen más días
        // que la ventana normal de la app para cubrir un rezago largo.
        val sms = SmsProcessor(
            instrumentos = app.instrumentos,
            movimientos = app.movimientos,
            noReconocidos = app.smsNoReconocidoDao,
            statements = app.statements,
        )
        var deSms = 0
        val mensajes = LectorSmsRecientes.leer(ctx, dias = diasSms)
        for (m in mensajes) {
            if (sms.procesar(m.remitente, m.cuerpo, m.recibidoEn) is ResultadoSms.Registrado) {
                deSms++
            }
        }
        println("REPONER>> $diasSms días de SMS: ${mensajes.size} leídos, $deSms registrados")

        val total = app.movimientos.observarTodos().first().size
        println("REPONER>> movimientos nuevos por extracto: $nuevos")
        println("REPONER>> TOTAL de movimientos en la base: $total")
        app.instrumentos.observarActivos().first().forEach {
            println("REPONER>> producto ${it.alias} *${it.last4} (${it.emisor})")
        }
    }
}
