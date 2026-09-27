package com.fime.ubicacion

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Pregunta al teléfono dónde está, para anotar dónde se hizo un gasto.
 *
 * Usa el `LocationManager` del sistema y no los servicios de Google: así funciona
 * con GPS puro y sin sumar otra dependencia. Todo es de mejor esfuerzo —sin permiso,
 * sin señal o sin tiempo se devuelve null— y **nunca** puede impedir que el
 * movimiento se registre: quien llama guarda el movimiento primero y la ubicación
 * después.
 */
object LocalizadorDeGasto {

    private const val TAG = "FimeUbicacion"

    /** Un fix más viejo que esto ya no dice dónde está el usuario: se pidió otro. */
    private const val EDAD_MAXIMA_MS = 90_000L

    /** Con un fix tan fino no vale la pena esperar a otro. */
    private const val PRECISION_SUFICIENTE_M = 15f

    /** Más impreciso que esto no distingue un local de otro: es mejor no guardarlo. */
    private const val PRECISION_MAXIMA_M = 150f

    fun tienePermisoPreciso(contexto: Context): Boolean =
        ContextCompat.checkSelfPermission(contexto, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Android 10+ pide un permiso aparte para leer la ubicación con la app cerrada. */
    fun tienePermisoEnSegundoPlano(contexto: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                contexto, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    /**
     * La mejor ubicación disponible ahora mismo, o null.
     *
     * Primero mira lo que el sistema ya sabe (instantáneo); solo si eso es viejo o
     * burdo pide un fix nuevo, esperando como máximo [esperaMs].
     */
    @SuppressLint("MissingPermission")
    suspend fun capturar(contexto: Context, esperaMs: Long = 4_000L): Ubicacion? {
        if (!tienePermisoPreciso(contexto)) return null
        val gestor = contexto.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null

        return try {
            var mejor = mejorConocida(gestor)
            if (mejor == null || mejor.accuracy > PRECISION_SUFICIENTE_M) {
                val nueva = withTimeoutOrNull(esperaMs) { pedirFixNuevo(gestor) }
                if (nueva != null && (mejor == null || nueva.accuracy < mejor.accuracy)) mejor = nueva
            }
            mejor
                ?.takeIf { it.hasAccuracy() && it.accuracy <= PRECISION_MAXIMA_M }
                ?.let { Ubicacion(it.latitude, it.longitude, it.accuracy.toDouble()) }
        } catch (e: SecurityException) {
            // Permiso revocado a mitad de camino, o ubicación en segundo plano sin conceder.
            Log.d(TAG, "Sin acceso a la ubicación: ${e.message}")
            null
        } catch (e: Exception) {
            Log.d(TAG, "No se pudo leer la ubicación: ${e.message}")
            null
        }
    }

    /** El fix reciente más preciso entre los proveedores que ya tienen uno guardado. */
    @SuppressLint("MissingPermission")
    private fun mejorConocida(gestor: LocationManager): Location? {
        val ahora = System.currentTimeMillis()
        return gestor.getProviders(true)
            .mapNotNull { runCatching { gestor.getLastKnownLocation(it) }.getOrNull() }
            .filter { ahora - it.time <= EDAD_MAXIMA_MS && it.hasAccuracy() }
            .minByOrNull { it.accuracy }
    }

    /** Pide al GPS (o a lo que haya) un fix nuevo y espera a que llegue. */
    @SuppressLint("MissingPermission")
    private suspend fun pedirFixNuevo(gestor: LocationManager): Location? {
        val proveedor = when {
            gestor.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            gestor.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return null
        }

        return suspendCancellableCoroutine { continuacion ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val cancelar = CancellationSignal()
                continuacion.invokeOnCancellation { cancelar.cancel() }
                gestor.getCurrentLocation(proveedor, cancelar, { it.run() }) { fix ->
                    if (continuacion.isActive) continuacion.resume(fix)
                }
            } else {
                val oyente = object : LocationListener {
                    override fun onLocationChanged(fix: Location) {
                        gestor.removeUpdates(this)
                        if (continuacion.isActive) continuacion.resume(fix)
                    }

                    @Deprecated("Requerido por APIs anteriores a la 29")
                    override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) = Unit
                }
                continuacion.invokeOnCancellation { gestor.removeUpdates(oyente) }
                gestor.requestLocationUpdates(proveedor, 0L, 0f, oyente, Looper.getMainLooper())
            }
        }
    }
}
