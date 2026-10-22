package com.fime.domain.bolsillos

import java.text.Normalizer
import java.util.Locale

/**
 * El emoji de un bolsillo.
 *
 * En la muñeca no hay sitio para el nombre junto a cada anillo, así que lo que
 * dice «este es el del mercado» es un dibujo. Se sugiere uno a partir del nombre
 * y el usuario puede cambiarlo.
 */
object EmojiDeBolsillo {

    const val POR_DEFECTO = "💰"

    /** Los que ofrece el selector, en el orden en que se muestran. */
    val OPCIONES: List<String> = listOf(
        "🛒", "🍽️", "🍻", "🚌", "⛽", "🏠", "💡", "📱", "💊", "👕", "🧴", "🎬",
        "📚", "🐶", "✈️", "🎁", "🐷", "🚨", "🎮", "☕", "💪", "👶", "🔧", "💰",
    )

    /** Palabras del nombre → emoji. La primera que casa gana; van antes las específicas. */
    private val PISTAS: List<Pair<List<String>, String>> = listOf(
        listOf("mercado", "super", "supermercado", "alimentacion", "plaza", "tienda") to "🛒",
        listOf("restaurante", "comida", "almuerzo", "domicilio", "domicilios", "comer") to "🍽️",
        listOf("salida", "salidas", "rumba", "bar", "fiesta", "trago", "tragos") to "🍻",
        listOf("transporte", "bus", "taxi", "uber", "metro", "pasaje", "pasajes") to "🚌",
        listOf("gasolina", "combustible", "carro", "moto", "parqueadero") to "⛽",
        listOf("arriendo", "casa", "hogar", "vivienda", "alquiler") to "🏠",
        listOf("servicios", "luz", "agua", "gas", "internet") to "💡",
        listOf("celular", "plan", "datos", "telefono") to "📱",
        listOf("salud", "medicina", "medicinas", "farmacia", "medico", "eps") to "💊",
        listOf("ropa", "vestuario", "zapatos") to "👕",
        listOf("personal", "belleza", "peluqueria", "cuidado", "aseo") to "🧴",
        listOf("entretenimiento", "cine", "streaming", "suscripciones", "suscripcion", "ocio") to "🎬",
        listOf("educacion", "estudio", "estudios", "universidad", "curso", "cursos", "libros") to "📚",
        listOf("mascota", "mascotas", "perro", "gato") to "🐶",
        listOf("viaje", "viajes", "vacaciones", "paseo") to "✈️",
        listOf("regalo", "regalos") to "🎁",
        listOf("ahorro", "ahorros", "meta") to "🐷",
        listOf("imprevisto", "imprevistos", "emergencia", "emergencias") to "🚨",
        listOf("juegos", "videojuegos", "gaming") to "🎮",
        listOf("cafe", "desayuno") to "☕",
        listOf("gimnasio", "gym", "deporte", "deportes") to "💪",
        listOf("hijos", "bebe", "colegio", "ninos") to "👶",
    )

    /** Un emoji que le quede al nombre, o [POR_DEFECTO] si no hay pista. */
    fun sugerir(nombre: String): String {
        val palabras = Normalizer.normalize(nombre.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()
        return PISTAS.firstOrNull { (claves, _) -> claves.any { it in palabras } }?.second ?: POR_DEFECTO
    }
}
