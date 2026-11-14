package com.fime.reloj

import android.content.Context
import android.net.Uri
import android.util.Log
import com.fime.protocolo.Protocolo
import com.fime.protocolo.ResumenDto
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Lo que el teléfono le dejó al reloj.
 *
 * El resumen vive en la capa de datos de Wear OS, que lo conserva en el reloj:
 * se puede consultar aunque el teléfono esté fuera de alcance, con las cifras de
 * la última vez que se sincronizó.
 */
class RepositorioReloj(context: Context) {

    private val contexto = context.applicationContext

    private val uri: Uri = Uri.Builder()
        .scheme(PutDataRequest.WEAR_URI_SCHEME)
        .path(Protocolo.RUTA_RESUMEN)
        .build()

    /** El resumen vigente, y cada vez que el teléfono publica uno nuevo. */
    fun resumen(): Flow<ResumenDto?> = callbackFlow {
        val cliente = Wearable.getDataClient(contexto)

        val oyente = DataClient.OnDataChangedListener { eventos ->
            val toca = eventos.any { it.dataItem.uri.path == Protocolo.RUTA_RESUMEN }
            if (toca) launch { trySend(leer()) }
        }
        cliente.addListener(oyente)
        trySend(leer())

        awaitClose { cliente.removeListener(oyente) }
    }

    /** El último resumen que dejó el teléfono, o null si todavía no hay ninguno. */
    suspend fun ultimoResumen(): ResumenDto? = leer()

    private suspend fun leer(): ResumenDto? = try {
        val items = Wearable.getDataClient(contexto).getDataItems(uri).await()
        try {
            items.firstOrNull()
                ?.let { DataMapItem.fromDataItem(it).dataMap.getString(Protocolo.CLAVE_JSON) }
                ?.let(ResumenDto::desdeJson)
        } finally {
            items.release()
        }
    } catch (e: Exception) {
        Log.w(TAG, "No se pudo leer el resumen: ${e.message}")
        null
    }

    /** Le pide al teléfono un resumen fresco; llega por [resumen] cuando lo publique. */
    suspend fun pedirAlTelefono() {
        try {
            val nodos = Wearable.getNodeClient(contexto).connectedNodes.await()
            val mensajes = Wearable.getMessageClient(contexto)
            nodos.forEach { mensajes.sendMessage(it.id, Protocolo.RUTA_PEDIR_RESUMEN, ByteArray(0)).await() }
        } catch (e: Exception) {
            Log.d(TAG, "Teléfono fuera de alcance: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "FimeReloj"
    }
}
