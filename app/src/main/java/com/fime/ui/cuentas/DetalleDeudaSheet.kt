package com.fime.ui.cuentas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Categoria
import com.fime.domain.simulador.CambioDeCuotas
import com.fime.domain.simulador.DetalleObligacion
import com.fime.ui.TarjetaBorde
import com.fime.ui.categorias.ChipCategoria
import com.fime.ui.comoPesos
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * La vida de una compra diferida: lo que ya se pagó, lo que falta, lo que
 * termina costando y qué cambiaría girando otra cifra.
 *
 * **Todo lo del pasado es reconstruido, no son recibos.** El banco reporta un
 * abono por corte, nunca cuánto de él fue a cada compra, así que la pantalla lo
 * dice en vez de presentar cifras derivadas como hechos. Lo que la sostiene es
 * que lo pagado y lo pendiente cierran contra el interés de toda la vida de la
 * deuda.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetalleDeudaSheet(
    detalle: DetalleObligacion,
    categoria: Categoria?,
    onCerrar: () -> Unit,
    onCambiarCategoria: () -> Unit,
) {
    val estado = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var texto by remember { mutableStateOf("") }

    val propuesta: CambioDeCuotas? = texto
        .filter { it.isDigit() }
        .takeIf { it.isNotEmpty() }
        ?.toDoubleOrNull()
        ?.let { detalle.siPagara(it) }

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estado) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                // Holgura para que el campo y la comparación queden por encima
                // del botón de registro manual, que flota sobre la barra
                // inferior: con el padding normal caían debajo y el toque abría
                // el registro manual en vez de enfocar el campo.
                .padding(bottom = 140.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = detalle.obligacion.descripcion,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = detalle.plazo?.let { "Cuota ${detalle.cuotaEnCurso} de $it" }
                        ?: "Sin plan de cuotas",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // La etiqueta se corrige aquí mismo: es donde se está mirando la
                // compra, y volver a buscarla en la lista para reclasificarla
                // sobra.
                TextButton(onClick = onCambiarCategoria) { ChipCategoria(categoria) }
            }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

            Dato("Te falta por pagar", detalle.faltaPorPagar.comoPesos(), destacado = true)
            Dato("  de eso, capital", detalle.capitalPendiente.comoPesos())
            Dato("  de eso, intereses", detalle.interesPendiente.comoPesos())

            if (detalle.plazo != null) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp))

                Dato("Ya abonaste a capital", detalle.capitalPagado.comoPesos())
                Dato("Intereses ya causados", detalle.interesPagado.comoPesos())
                Dato(
                    etiqueta = "Terminarás pagando",
                    valor = detalle.costoTotal.comoPesos(),
                    destacado = true,
                )
                Text(
                    text = "Los intereses encarecen esta compra un " +
                        "${(detalle.sobrecosto * 100).roundToLong()} %.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = "Lo del pasado está reconstruido con tu plan de cuotas y tu " +
                        "tasa: el banco reporta un solo pago por corte, no cuánto de él " +
                        "fue a esta compra.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            Text(
                text = "¿Y si le giras otra cifra al mes?",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Hoy esta compra te cobra " +
                    detalle.obligacion.primeraCuota.comoPesos() + " el próximo corte.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )

            OutlinedTextField(
                value = texto,
                onValueChange = { texto = it.filter(Char::isDigit).take(12) },
                label = { Text("Cuánto le girarías al mes") },
                prefix = { Text("$ ") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            when {
                texto.isBlank() -> Unit

                propuesta == null -> Text(
                    text = "Con menos de " + detalle.montoMinimoUtil.comoPesos() +
                        " no alcanzas a cubrir el interés del mes: la deuda no bajaría " +
                        "nunca.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 10.dp),
                )

                else -> Comparacion(propuesta)
            }
        }
    }
}

/**
 * El efecto del cambio, en deltas.
 *
 * El valor absoluto de la cuota nueva no dice si conviene; la diferencia contra
 * lo que se paga hoy, sí.
 */
@Composable
private fun Comparacion(cambio: CambioDeCuotas) {
    val mesesGanados = cambio.original.cuotasRestantes - cambio.propuesta.cuotasRestantes

    TarjetaBorde(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Dato(
                etiqueta = "La saldarías en",
                valor = meses(cambio.propuesta.cuotasRestantes),
                destacado = true,
            )
            Dato("Hoy vas para", meses(cambio.original.cuotasRestantes))

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            Dato(
                etiqueta = if (cambio.deltaCuota >= 0) "Girarías de más" else "Girarías de menos",
                valor = abs(cambio.deltaCuota).comoPesos(),
            )
            Dato(
                etiqueta = if (cambio.deltaInteres <= 0) "Te ahorras en intereses" else
                    "Te cuesta en intereses",
                valor = abs(cambio.deltaInteres).comoPesos(),
                destacado = true,
            )

            if (mesesGanados > 0) {
                Text(
                    text = "Te quitas ${meses(mesesGanados)} de encima.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            // Estirar el plazo alivia el mes y cuesta intereses. Es una decisión
            // legítima, pero el precio tiene que estar a la vista.
            cambio.costoPorPesoDeAlivio?.let { costo ->
                Text(
                    text = "Cada peso de alivio mensual te cuesta " +
                        "${costo.comoPesos()} de intereses.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

private fun meses(n: Int) = when {
    n <= 0 -> "—"
    n == 1 -> "1 mes"
    n % 12 == 0 && n >= 12 -> if (n == 12) "1 año" else "${n / 12} años"
    else -> "$n meses"
}

@Composable
private fun Dato(etiqueta: String, valor: String, destacado: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = etiqueta,
            style = if (destacado) {
                MaterialTheme.typography.titleSmall
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = if (destacado) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(
            text = valor,
            style = if (destacado) {
                MaterialTheme.typography.titleMedium
            } else {
                MaterialTheme.typography.bodyMedium
            },
            fontWeight = FontWeight.Bold,
        )
    }
}
