package com.fime.reloj

import android.util.Log
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.protocolo.Protocolo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Recibe del teléfono el aviso de cada movimiento registrado y lo muestra. */
class ServicioDelTelefono : WearableListenerService() {

    override fun onDataChanged(eventos: com.google.android.gms.wearable.DataEventBuffer) {
        if (eventos.any { it.dataItem.uri.path == Protocolo.RUTA_RESUMEN }) {
            TileDeBolsillo.refrescar(applicationContext)
        }
    }

    override fun onMessageReceived(evento: MessageEvent) {
        if (evento.path != Protocolo.RUTA_MOVIMIENTO) return
        try {
            val aviso = AvisoMovimientoDto.desdeJson(String(evento.data, Charsets.UTF_8))
            NotificadorReloj.avisar(applicationContext, aviso)
        } catch (e: Exception) {
            // Un mensaje mal formado no puede tumbar el servicio.
            Log.w("FimeReloj", "Aviso ilegible: ${e.message}")
        }
    }
}
