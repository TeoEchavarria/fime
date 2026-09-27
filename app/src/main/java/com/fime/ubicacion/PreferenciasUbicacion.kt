package com.fime.ubicacion

import android.content.Context

/**
 * Si el usuario quiere que Fime guarde dónde se hace cada gasto.
 *
 * Apagado por defecto: es un dato sensible, aunque nunca salga del teléfono, y
 * activarlo es una decisión explícita. Vive en preferencias y no en la base porque
 * el receptor de SMS lo consulta antes de abrir la base.
 */
object PreferenciasUbicacion {
    private const val ARCHIVO = "fime_ubicacion"
    private const val CLAVE = "guardar_ubicacion"

    fun activada(contexto: Context): Boolean =
        contexto.applicationContext.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE)
            .getBoolean(CLAVE, false)

    fun activar(contexto: Context, activa: Boolean) {
        contexto.applicationContext.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE)
            .edit().putBoolean(CLAVE, activa).apply()
    }
}
