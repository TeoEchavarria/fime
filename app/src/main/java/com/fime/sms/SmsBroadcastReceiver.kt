package com.fime.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.fime.FimeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Recibe los SMS entrantes y los manda a persistir.
 *
 * El trabajo real ocurre en [SmsProcessor]; aquí solo se reensambla el mensaje y
 * se sostiene el proceso mientras se escribe en la base de datos.
 */
class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val mensajes = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (mensajes.isEmpty()) return

        // Un SMS largo llega partido en varios PDUs: hay que unirlos antes de parsear,
        // porque la fecha y el monto pueden quedar en fragmentos distintos.
        val remitente = mensajes.first().displayOriginatingAddress.orEmpty()
        val cuerpo = mensajes.joinToString("") { it.displayMessageBody.orEmpty() }
        val recibidoEn = mensajes.first().timestampMillis

        if (cuerpo.isBlank()) return

        val app = context.applicationContext as? FimeApp ?: return
        val procesador = SmsProcessor(
            instrumentos = app.container.instrumentos,
            movimientos = app.container.movimientos,
            noReconocidos = app.container.smsNoReconocidoDao,
            statements = app.container.statements,
            ubicar = { app.container.ubicacionDelGasto() },
        )

        // onReceive corre en el hilo principal y el receptor se destruye al volver:
        // goAsync() mantiene vivo el proceso hasta que termine la escritura en disco.
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // El sistema mata el receptor a los ~10 s; se corta antes para
                // liberar el broadcast de forma ordenada.
                val resultado = withTimeoutOrNull(TIMEOUT_MS) {
                    procesador.procesar(remitente, cuerpo, recibidoEn)
                }
                loguear(resultado)

                // Solo se avisa de lo que efectivamente entró: un duplicado o un
                // SMS no reconocido no cambian nada que el usuario deba mirar ya.
                when (resultado) {
                    is ResultadoSms.Registrado -> avisarRegistro(context, app, resultado)

                    // Un formato que el parser no cubre se avisa igual: es un
                    // movimiento real que no quedó registrado, y enterarse hoy
                    // permite anotarlo a mano en vez de descubrir el hueco al
                    // cuadrar el extracto.
                    ResultadoSms.NoReconocido ->
                        NotificadorSms(context.applicationContext).avisarNoReconocido(cuerpo)

                    else -> Unit
                }
            } catch (e: Exception) {
                // Un SMS mal formado no puede tumbar la recepción de los siguientes.
                Log.e(TAG, "Error procesando SMS", e)
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * Avisa del movimiento en el reloj y en el teléfono.
     *
     * Si el reloj lo recibió, la notificación del teléfono se queda local: Wear
     * OS puentea por defecto las del teléfono al reloj, y se vería dos veces.
     * Si no hay reloj con Fime —o no está al alcance— el teléfono notifica como
     * siempre, y si Wear OS puentea, el título ya lleva el bolsillo.
     *
     * Nada de esto puede impedir el aviso del teléfono: el movimiento ya está
     * guardado y cualquier fallo del reloj se trata como «sin reloj».
     */
    private suspend fun avisarRegistro(
        context: Context,
        app: FimeApp,
        resultado: ResultadoSms.Registrado,
    ) {
        val reloj = app.container.reloj
        val aviso = runCatching { reloj.avisoDe(resultado.movimientoId, resultado.alias) }.getOrNull()

        // Con tope propio: buscar el reloj no puede gastarse el margen que le
        // queda al receptor para publicar la notificación del teléfono.
        val enElReloj = aviso != null && runCatching {
            withTimeoutOrNull(RELOJ_TIMEOUT_MS) { reloj.enviarAlReloj(aviso) } == true
        }.getOrDefault(false)

        NotificadorSms(context.applicationContext).avisar(resultado, aviso, soloTelefono = enElReloj)

        // El gasto nuevo cambió el resumen. Se publica aquí y no solo desde el
        // observador de la app: el proceso del receptor puede morir antes de que
        // su espera termine.
        runCatching { withTimeoutOrNull(RELOJ_TIMEOUT_MS) { reloj.publicarResumen() } }
    }

    private fun loguear(resultado: ResultadoSms?) {
        when (resultado) {
            is ResultadoSms.Registrado ->
                Log.i(TAG, "Movimiento registrado (id=${resultado.movimientoId})")

            ResultadoSms.Duplicado ->
                Log.i(TAG, "Duplicado: ya existía este movimiento")

            ResultadoSms.NoReconocido ->
                Log.w(TAG, "SMS del banco no reconocido, guardado en la bandeja")

            ResultadoSms.Ignorado ->
                Log.d(TAG, "SMS ajeno al banco, ignorado")

            null ->
                Log.e(TAG, "El procesamiento excedió ${TIMEOUT_MS} ms")
        }
    }

    private companion object {
        const val TAG = "FimeSms"
        const val TIMEOUT_MS = 8_000L
        const val RELOJ_TIMEOUT_MS = 3_000L
    }
}
