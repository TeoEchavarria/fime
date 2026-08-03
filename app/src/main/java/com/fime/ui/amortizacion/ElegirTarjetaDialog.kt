package com.fime.ui.amortizacion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.tieneNumero
import com.fime.ui.colorDe

/**
 * Pregunta a qué tarjeta pertenecen unos movimientos importados.
 *
 * El export de la sucursal virtual no incluye el número de la tarjeta, así que
 * no hay forma de deducirlo del archivo: hay que preguntarlo.
 */
@Composable
fun ElegirTarjetaDialog(
    seleccion: SeleccionTarjeta,
    onElegir: (Long) -> Unit,
    onCancelar: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(if (seleccion.esCuenta) "¿De qué cuenta son?" else "¿De qué tarjeta son?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = buildString {
                        append("El archivo trae ${seleccion.cantidad} movimientos")
                        if (seleccion.sinFacturar > 0) {
                            append(", ${seleccion.sinFacturar} sin facturar todavía")
                        }
                        append(if (seleccion.esCuenta) ". No indica a qué cuenta pertenecen." else ". No indica a qué tarjeta pertenecen.")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (seleccion.candidatos.isEmpty()) {
                    Text(
                        text = if (seleccion.esCuenta) {
                            "Todavía no hay cuentas registradas."
                        } else {
                            "Todavía no hay tarjetas registradas. Importa primero un " +
                                "extracto para crearlas."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    seleccion.candidatos.forEach { tarjeta ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onElegir(tarjeta.id) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(colorDe(tarjeta)),
                            )
                            Column {
                                Text(
                                    text = tarjeta.alias,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (tarjeta.tieneNumero) {
                                    Text(
                                        text = "•••• ${tarjeta.last4}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancelar) { Text("Cancelar") }
        },
    )
}
