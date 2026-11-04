package com.fime.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Un chip que se nota si está elegido.
 *
 * El tema pinta los contenedores de negro (ver `FimeTheme`), así que el
 * `FilterChip` de serie dejaba el chip elegido **sin borde** sobre fondo negro y
 * el apagado con borde gris: se leía justo al revés. Aquí, como en el resto de la
 * app, la jerarquía va por borde: el elegido lleva borde de [color] y un check;
 * el apagado, borde gris y texto atenuado.
 *
 * @param punto color de un punto delante del texto, para chips que representan
 *   un producto. Cuando está elegido, el check reemplaza al punto.
 */
@Composable
fun ChipElegible(
    elegido: Boolean,
    onClick: () -> Unit,
    texto: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    punto: Color? = null,
) {
    FilterChip(
        selected = elegido,
        onClick = onClick,
        label = { Text(texto) },
        modifier = modifier,
        leadingIcon = when {
            elegido -> {
                { Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(18.dp)) }
            }
            punto != null -> {
                { Icon(Icons.Filled.Circle, contentDescription = null, Modifier.size(10.dp), tint = punto) }
            }
            else -> null
        },
        colors = FilterChipDefaults.filterChipColors(
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            selectedContainerColor = color.copy(alpha = 0.16f),
            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
            selectedLeadingIconColor = color,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = elegido,
            borderColor = MaterialTheme.colorScheme.outline,
            selectedBorderColor = color,
            selectedBorderWidth = 1.5.dp,
        ),
    )
}
