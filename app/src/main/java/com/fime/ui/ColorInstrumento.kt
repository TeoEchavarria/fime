package com.fime.ui

import androidx.compose.ui.graphics.Color
import com.fime.data.db.entity.Instrumento

/** Nombre visible de cada color, para poder elegirlo por su nombre. */
data class ColorTarjeta(val nombre: String, val color: Color)

/**
 * Paleta de la app.
 *
 * Los nombres importan: las tarjetas se recuerdan como "la dorada" o "la azul",
 * así que el selector muestra el nombre además de la muestra de color.
 */
val PALETA: List<ColorTarjeta> = listOf(
    ColorTarjeta("Verde", Color(0xFF2E9E6B)),
    ColorTarjeta("Azul", Color(0xFF3A8DDE)),
    ColorTarjeta("Dorado", Color(0xFFD4A017)),
    ColorTarjeta("Vino", Color(0xFFB5477A)),
    ColorTarjeta("Morado", Color(0xFF8B6FD4)),
    ColorTarjeta("Naranja", Color(0xFFE07A3F)),
    ColorTarjeta("Turquesa", Color(0xFF2FB5AD)),
    ColorTarjeta("Rojo", Color(0xFFE05252)),
)

/**
 * Color de un instrumento: el que eligió el usuario, o uno derivado del id.
 *
 * Derivarlo del id garantiza que un producto recién creado por un SMS ya salga
 * con un color propio y estable, sin esperar a que se le asigne uno.
 */
fun colorDeInstrumento(instrumentoId: Long, colorIndex: Int? = null): Color =
    PALETA[(colorIndex ?: instrumentoId.toInt()).mod(PALETA.size)].color

fun colorDe(instrumento: Instrumento): Color =
    colorDeInstrumento(instrumento.id, instrumento.colorIndex)
