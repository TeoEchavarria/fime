package com.fime.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedCard
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fime.ui.theme.BordeNeutro

/**
 * Tarjeta sobre fondo negro delimitada por su borde.
 *
 * Toda la app usa esta forma en vez de rellenos de color: el fondo se mantiene
 * negro y el color solo aparece en el borde, que es lo que identifica a cada
 * producto sin saturar la pantalla.
 */
@Composable
fun TarjetaBorde(
    modifier: Modifier = Modifier,
    color: Color = BordeNeutro,
    grosor: Int = 1,
    onClick: (() -> Unit)? = null,
    contenido: @Composable ColumnScope.() -> Unit,
) {
    val borde = BorderStroke(grosor.dp, color)
    val colores = CardDefaults.outlinedCardColors(containerColor = Color.Transparent)

    if (onClick != null) {
        OutlinedCard(
            onClick = onClick,
            modifier = modifier,
            border = borde,
            colors = colores,
            content = contenido,
        )
    } else {
        OutlinedCard(
            modifier = modifier,
            border = borde,
            colors = colores,
            content = contenido,
        )
    }
}
