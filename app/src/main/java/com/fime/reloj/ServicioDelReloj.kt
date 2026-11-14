package com.fime.reloj

import com.fime.FimeApp
import com.fime.protocolo.Protocolo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Atiende lo que el reloj le pide al teléfono.
 *
 * Hoy solo hay un pedido: «mándame el resumen». Lo hace el reloj al abrir su
 * app, para no mostrar cifras de hace horas si el teléfono estuvo fuera de
 * alcance cuando cambiaron.
 */
class ServicioDelReloj : WearableListenerService() {

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(evento: MessageEvent) {
        if (evento.path != Protocolo.RUTA_PEDIR_RESUMEN) return
        val app = applicationContext as? FimeApp ?: return
        alcance.launch { app.container.reloj.publicarResumen() }
    }
}
