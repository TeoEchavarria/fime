package com.fime.ui.exportar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fime.ui.TarjetaBorde

/**
 * El acceso a la exportación.
 *
 * El texto no dice "exporta tus datos" sino qué se puede hacer con el archivo:
 * un Excel de cifras muertas y uno donde cambiar una tasa recalcula el plan son
 * cosas distintas, y si no se dice, nadie lo descubre.
 */
@Composable
fun ExportarExcelCard(
    estado: EstadoExportar,
    onExportar: () -> Unit,
    onCompartir: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TarjetaBorde(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    text = "Llevarte esto en un Excel",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text(
                text = "Un libro con todo lo que ves aquí, pero en fórmulas: cambia una tasa, " +
                    "alarga unas cuotas o añade una deuda y el plan, los escenarios y los " +
                    "totales se recalculan solos.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (estado.hayAlgoQueExportar) {
                Text(
                    text = resumenDeContenido(estado),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val listo = estado.hayAlgoQueExportar && !estado.generando

            if (!estado.hayAlgoQueExportar) {
                Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Text("Importa un extracto para poder exportar")
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onExportar,
                        enabled = listo,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (estado.generando) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("Descargar")
                        }
                    }

                    OutlinedButton(
                        onClick = onCompartir,
                        enabled = listo,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Filled.Share,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text("Compartir")
                    }
                }
            }

            // El aviso es distinto para cada botón, y la diferencia importa:
            // Fime no tiene permiso de internet, pero la app que se elija al
            // compartir sí lo tiene. Decir "nada sale a internet" a secas sería
            // falso en cuanto se toca Compartir.
            Text(
                text = "El archivo se arma aquí, en el teléfono. «Descargar» lo guarda donde " +
                    "tú digas; «Compartir» se lo pasa a la app que escojas, y esa sí " +
                    "puede mandarlo fuera del teléfono.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Qué lleva el libro, en cifras, para que se note que no va vacío. */
private fun resumenDeContenido(estado: EstadoExportar): String = listOfNotNull(
    "${estado.productos} ${plural(estado.productos, "producto", "productos")}",
    "${estado.deudas} ${plural(estado.deudas, "deuda", "deudas")}".takeIf { estado.deudas > 0 },
    "${estado.movimientos} ${plural(estado.movimientos, "movimiento", "movimientos")}"
        .takeIf { estado.movimientos > 0 },
).joinToString(" · ")

private fun plural(cuantos: Int, singular: String, plural: String) =
    if (cuantos == 1) singular else plural
