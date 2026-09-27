package com.fime.ubicacion

/** Un punto del mapa y qué tan seguro es. */
data class Ubicacion(
    val latitud: Double,
    val longitud: Double,
    /** «Estoy a menos de esto de aquí», en metros (el radio de confianza del GPS). */
    val precisionMetros: Double,
)
