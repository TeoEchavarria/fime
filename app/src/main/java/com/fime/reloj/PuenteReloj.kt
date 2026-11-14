package com.fime.reloj

import android.content.Context
import android.util.Log
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.protocolo.Protocolo
import com.fime.protocolo.ResumenDto
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

/**
 * La conexión con el reloj, por la capa de datos de Wear OS.
 *
 * Todo lo que hace puede fallar sin que sea un error de Fime —no hay reloj
 * emparejado, está lejos, el teléfono no tiene los servicios de Google—, así que
 * ningún método propaga excepciones: un reloj ausente no puede tumbar el registro
 * de un movimiento ni la recepción de un SMS.
 */
class PuenteReloj(context: Context) {

    private val contexto = context.applicationContext

    /**
     * ¿Hay un reloj al alcance con Fime instalada?
     *
     * Se pregunta por la capacidad y no por «hay un reloj emparejado»: un reloj
     * sin la app no recibiría el aviso, y el teléfono tiene que seguir
     * notificando por su cuenta en ese caso.
     */
    suspend fun nodosConFime(): List<String> = try {
        Wearable.getCapabilityClient(contexto)
            .getCapability(Protocolo.CAPACIDAD_RELOJ, CapabilityClient.FILTER_REACHABLE)
            .await()
            .nodes
            .map { it.id }
    } catch (e: Exception) {
        Log.d(TAG, "Sin reloj al alcance: ${e.message}")
        emptyList()
    }

    /**
     * Deja el resumen en la capa de datos. Persiste: el reloj lo lee aunque en
     * ese momento el teléfono esté fuera de alcance.
     */
    suspend fun publicarResumen(resumen: ResumenDto): Boolean = try {
        val peticion = PutDataMapRequest.create(Protocolo.RUTA_RESUMEN).apply {
            dataMap.putString(Protocolo.CLAVE_JSON, resumen.toJson())
            dataMap.putLong(Protocolo.CLAVE_GENERADO, resumen.generadoEn)
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(contexto).putDataItem(peticion).await()
        true
    } catch (e: Exception) {
        Log.d(TAG, "No se pudo publicar el resumen: ${e.message}")
        false
    }

    /**
     * Manda el aviso de un movimiento al reloj.
     *
     * @return true si al menos un reloj lo recibió. Quien llama lo usa para
     *   decidir si la notificación del teléfono debe quedarse solo en el
     *   teléfono: si el reloj ya mostró la suya, la copia puenteada sería doble.
     */
    suspend fun enviarAviso(aviso: AvisoMovimientoDto): Boolean {
        val destinos = nodosConFime()
        if (destinos.isEmpty()) return false

        val cliente = Wearable.getMessageClient(contexto)
        val cuerpo = aviso.toJson().toByteArray(Charsets.UTF_8)
        var entregado = false
        for (nodo in destinos) {
            try {
                cliente.sendMessage(nodo, Protocolo.RUTA_MOVIMIENTO, cuerpo).await()
                entregado = true
            } catch (e: Exception) {
                Log.d(TAG, "No llegó al reloj $nodo: ${e.message}")
            }
        }
        return entregado
    }

    private companion object {
        const val TAG = "FimeReloj"
    }
}
