package com.fime.ui.categorias

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Categoria
import com.fime.ui.PALETA

/** Color de una categoría. Estable aunque se renombre: manda el índice guardado. */
fun colorDeCategoria(categoria: Categoria?): Color =
    PALETA[(categoria?.colorIndex ?: 0).mod(PALETA.size)].color

/**
 * Nombre de una categoría que puede haber desaparecido.
 *
 * Borrar una categoría reasigna su deuda a `Varios`, pero entre el borrado y el
 * siguiente refresco puede quedar un id huérfano en pantalla: decir "Sin
 * categoría" es mejor que dibujar un hueco.
 */
fun nombreDeCategoria(categoria: Categoria?): String = categoria?.nombre ?: "Sin categoría"

/** Etiqueta compacta con el punto de color de la categoría. */
@Composable
fun ChipCategoria(
    categoria: Categoria?,
    modifier: Modifier = Modifier,
) {
    val color = colorDeCategoria(categoria)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        PuntoDeCategoria(color)
        Text(
            text = nombreDeCategoria(categoria),
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

@Composable
fun PuntoDeCategoria(color: Color, tamano: Int = 7) {
    Box(
        Modifier
            .size(tamano.dp)
            .clip(CircleShape)
            .background(color),
    )
}
