package com.fime.ui.amortizacion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Pide la contraseña de un extracto en PDF.
 *
 * El banco cifra los extractos que envía por correo y WhatsApp con la cédula del
 * titular. Sin esto habría que abrir el archivo aparte y volver a guardarlo sin
 * clave antes de poder importarlo.
 *
 * La contraseña se usa en memoria para descifrar y no se guarda en ningún lado.
 */
@Composable
fun ContrasenaPdfDialog(
    nombreArchivo: String?,
    intentoFallido: Boolean,
    onCancelar: () -> Unit,
    onAbrir: (String) -> Unit,
) {
    var contrasena by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text("El PDF está protegido") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                nombreArchivo?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    text = "Los bancos protegen los extractos con tu número de cédula, " +
                        "sin puntos ni espacios. Es así en Bancolombia y en Nu.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                OutlinedTextField(
                    value = contrasena,
                    onValueChange = { contrasena = it },
                    label = { Text("Contraseña") },
                    singleLine = true,
                    isError = intentoFallido,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (intentoFallido) {
                    Text(
                        text = "Esa contraseña no abre el archivo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Text(
                    text = "Se usa solo para abrir el archivo; no se guarda.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAbrir(contrasena) },
                enabled = contrasena.isNotBlank(),
            ) {
                Text("Abrir")
            }
        },
        dismissButton = {
            TextButton(onClick = onCancelar) { Text("Cancelar") }
        },
    )
}
