package com.fime.ui.detalle

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.TipoInstrumento
import kotlin.math.pow
import com.fime.ui.PALETA

/**
 * Edición del nombre y el color de una tarjeta o cuenta.
 *
 * El color no es decorativo: es el identificador que la gente recuerda ("la
 * dorada"), así que se elige explícitamente y no solo se deriva del id.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditarInstrumentoDialog(
    instrumento: Instrumento,
    onCerrar: () -> Unit,
    onGuardar: (alias: String, colorIndex: Int, tasaMensual: Double?) -> Unit,
) {
    // La clave es obligatoria: sin ella el diálogo conserva el texto del producto
    // anterior y aparece con el nombre equivocado (o vacío) al abrir otro.
    var alias by remember(instrumento.id) { mutableStateOf(instrumento.alias) }
    var colorIndex by remember(instrumento.id) {
        mutableStateOf(instrumento.colorIndex ?: instrumento.id.toInt().mod(PALETA.size))
    }

    // Cada tarjeta tiene su propia tasa: una Gold y una Amex no cobran igual.
    var tasaTexto by remember(instrumento.id) {
        mutableStateOf(
            instrumento.tasaMensual?.takeIf { it > 0 }?.let { "%.4f".format(it * 100) }.orEmpty()
        )
    }

    val tasa = tasaTexto.replace(',', '.').toDoubleOrNull()
    val tasaValida = tasaTexto.isBlank() || (tasa != null && tasa > 0 && tasa < 100)

    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text("Nombre y color") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text("Nombre") },
                    placeholder = { Text("Oro, Express, Ahorros…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (instrumento.tipo != TipoInstrumento.CUENTA) {
                    OutlinedTextField(
                        value = tasaTexto,
                        onValueChange = {
                            tasaTexto = it.filter { c -> c.isDigit() || c == '.' || c == ',' }
                        },
                        label = { Text("Tasa mensual") },
                        suffix = { Text("%") },
                        placeholder = { Text("2.1285") },
                        singleLine = true,
                        isError = !tasaValida,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = tasa?.takeIf { tasaValida && tasaTexto.isNotBlank() }
                            ?.let {
                                val anual = ((1 + it / 100).pow(12) - 1) * 100
                                "Equivale a %.2f %% efectivo anual".format(anual)
                            }
                            ?: "Cada tarjeta puede tener una tasa distinta",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Text("Color", style = MaterialTheme.typography.labelLarge)

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PALETA.forEachIndexed { indice, opcion ->
                        MuestraColor(
                            color = opcion.color,
                            nombre = opcion.nombre,
                            elegido = indice == colorIndex,
                            onClick = { colorIndex = indice },
                        )
                    }
                }

                Text(
                    text = PALETA[colorIndex].nombre,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onGuardar(
                        alias.trim(),
                        colorIndex,
                        tasa?.takeIf { tasaTexto.isNotBlank() }?.div(100.0),
                    )
                },
                enabled = alias.isNotBlank() && tasaValida,
            ) {
                Text("Guardar")
            }
        },
        dismissButton = {
            TextButton(onClick = onCerrar) { Text("Cancelar") }
        },
    )
}

@Composable
private fun MuestraColor(
    color: Color,
    nombre: String,
    elegido: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                border = BorderStroke(
                    width = if (elegido) 3.dp else 0.dp,
                    color = if (elegido) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                ),
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (elegido) {
            Icon(
                Icons.Filled.Check,
                contentDescription = "$nombre seleccionado",
                tint = Color.White,
                modifier = Modifier.padding(4.dp),
            )
        }
    }
}
