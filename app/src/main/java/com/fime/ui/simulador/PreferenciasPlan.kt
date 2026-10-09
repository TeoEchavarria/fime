package com.fime.ui.simulador

import android.content.Context

/**
 * Lo que el usuario escribe para armar sus planes y no debería tener que volver
 * a escribir: el ingreso mensual y qué parte quiere que le quede libre.
 *
 * Vive en preferencias y no en la base porque no es un dato financiero del
 * banco sino un parámetro de la pantalla.
 */
class PreferenciasPlan(contexto: Context) {
    private val prefs = contexto.applicationContext
        .getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE)

    var ingreso: Double?
        get() = prefs.getLong(CLAVE_INGRESO, 0L).takeIf { it > 0 }?.toDouble()
        set(valor) {
            prefs.edit().putLong(CLAVE_INGRESO, valor?.toLong() ?: 0L).apply()
        }

    var porcentajeLibre: Int
        get() = prefs.getInt(CLAVE_LIBRE, PORCENTAJE_POR_DEFECTO)
        set(valor) {
            prefs.edit().putInt(CLAVE_LIBRE, valor).apply()
        }

    companion object {
        private const val ARCHIVO = "fime_plan"
        private const val CLAVE_INGRESO = "ingreso"
        private const val CLAVE_LIBRE = "porcentaje_libre"
        const val PORCENTAJE_POR_DEFECTO = 50
    }
}
