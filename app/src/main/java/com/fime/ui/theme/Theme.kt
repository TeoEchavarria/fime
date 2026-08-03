package com.fime.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Negro = Color(0xFF000000)
private val GrisBorde = Color(0xFF2E2E2E)
private val GrisTexto = Color(0xFF9E9E9E)
private val Blanco = Color(0xFFF5F5F5)

private val VerdeClaro = Color(0xFF7FD1A8)
private val RojoClaro = Color(0xFFFF8A80)

/**
 * Color del botón de registro manual.
 *
 * Es el único acento saturado de la app: todo lo demás es negro con bordes, así
 * que el naranja deja claro cuál es la acción principal.
 */
val AcentoAccion = Color(0xFFFF6D00)
val SobreAcentoAccion = Color(0xFFFFFFFF)

/** Borde neutro de las tarjetas que no pertenecen a un producto concreto. */
val BordeNeutro = GrisBorde

/**
 * Tema oscuro fijo: fondo negro y jerarquía por bordes, no por rellenos.
 *
 * No se usa color dinámico (Material You) a propósito: tomaba el tono del fondo
 * de pantalla y teñía las tarjetas de colores impredecibles, lo que competía con
 * los colores que identifican cada tarjeta y cuenta.
 */
private val EsquemaOscuro = darkColorScheme(
    primary = VerdeClaro,
    onPrimary = Negro,
    primaryContainer = Negro,
    onPrimaryContainer = Blanco,

    secondary = GrisTexto,
    secondaryContainer = Negro,
    onSecondaryContainer = Blanco,

    tertiaryContainer = Negro,
    onTertiaryContainer = Blanco,

    background = Negro,
    onBackground = Blanco,

    surface = Negro,
    onSurface = Blanco,
    surfaceVariant = Negro,
    onSurfaceVariant = GrisTexto,
    surfaceContainer = Negro,
    surfaceContainerHigh = Negro,
    surfaceContainerHighest = Negro,
    surfaceContainerLow = Negro,
    surfaceContainerLowest = Negro,

    error = RojoClaro,
    onError = Negro,
    errorContainer = Negro,
    onErrorContainer = RojoClaro,

    outline = GrisBorde,
    outlineVariant = GrisBorde,
)

@Composable
fun FimeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EsquemaOscuro,
        content = content,
    )
}
