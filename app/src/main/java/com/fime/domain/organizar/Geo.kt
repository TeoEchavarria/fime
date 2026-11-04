package com.fime.domain.organizar

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val RADIO_TIERRA_M = 6_371_000.0

    /** Distancia en metros entre dos puntos (haversine). A escala de ciudad el error es de centímetros. */
    fun distanciaMetros(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val f1 = Math.toRadians(lat1)
        val f2 = Math.toRadians(lat2)
        val df = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(df / 2).pow(2) + cos(f1) * cos(f2) * sin(dl / 2).pow(2)
        return 2 * RADIO_TIERRA_M * asin(sqrt(a))
    }
}
