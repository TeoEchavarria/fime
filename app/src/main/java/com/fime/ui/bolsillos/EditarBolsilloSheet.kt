package com.fime.ui.bolsillos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Periodicidad
import com.fime.domain.bolsillos.EmojiDeBolsillo
import com.fime.ui.PALETA
import com.fime.ui.categorias.PuntoDeCategoria
import com.fime.ui.categorias.colorDeCategoria
import com.fime.ui.theme.AcentoAccion
import com.fime.ui.theme.SobreAcentoAccion

/**
 * Crear o editar un bolsillo: nombre, tope, cada cuánto se renueva y qué
 * categorías gastan de él.
 *
 * Una categoría solo puede estar en un bolsillo. Si se marca una que ya era de
 * otro, pasa a este al guardar, y la fila lo avisa para que no sea una sorpresa.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditarBolsilloSheet(
    bolsillo: Bolsillo?,
    categorias: List<Categoria>,
    onCerrar: () -> Unit,
    onGuardar: (
        nombre: String,
        tope: Double,
        periodicidad: Periodicidad,
        diaInicio: Int,
        colorIndex: Int,
        categoriaIds: Set<Long>,
        mostrarEnReloj: Boolean,
        mostrarEnTile: Boolean,
        emoji: String,
    ) -> Unit,
    /** Cuántos otros bolsillos ya se ven en el reloj, para avisar si ya está lleno. */
    otrosEnReloj: Int = 0,
    /** Cuántos otros bolsillos ya están destacados en el tile. */
    otrosEnTile: Int = 0,
    onEliminar: (() -> Unit)?,
) {
    val estado = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var nombre by remember { mutableStateOf(bolsillo?.nombre.orEmpty()) }
    var topeTexto by remember {
        mutableStateOf(bolsillo?.tope?.toLong()?.toString().orEmpty())
    }
    var periodicidad by remember { mutableStateOf(bolsillo?.periodicidad ?: Periodicidad.MENSUAL) }
    var diaTexto by remember { mutableStateOf((bolsillo?.diaInicio ?: 1).toString()) }
    var colorIndex by remember { mutableIntStateOf(bolsillo?.colorIndex ?: 0) }
    var elegidas by remember {
        mutableStateOf(
            bolsillo?.let { b -> categorias.filter { it.bolsilloId == b.id }.map { it.id }.toSet() }
                ?: emptySet()
        )
    }
    var enReloj by remember { mutableStateOf(bolsillo?.mostrarEnReloj ?: true) }
    // Si el usuario no ha tocado el emoji, sigue al nombre: «Mercado» → 🛒.
    var emojiElegido by remember { mutableStateOf(bolsillo?.emoji.orEmpty()) }
    var enTile by remember { mutableStateOf(bolsillo?.mostrarEnTile ?: false) }
    var confirmandoBorrado by remember { mutableStateOf(false) }

    val emojiActual = emojiElegido.ifBlank { EmojiDeBolsillo.sugerir(nombre) }

    // Solo dígitos: el usuario escribe «800000» o «800.000» y ambos valen.
    val tope = topeTexto.filter { it.isDigit() }.toDoubleOrNull() ?: 0.0
    val dia = diaTexto.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, Bolsillo.DIA_INICIO_MAXIMO) ?: 1
    val valido = nombre.isNotBlank() && tope > 0.0

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estado) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (bolsillo == null) "Nuevo bolsillo" else "Editar bolsillo",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            OutlinedTextField(
                value = nombre,
                onValueChange = { nombre = it },
                label = { Text("Nombre (Mercado, Salidas…)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Emoji", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EmojiDeBolsillo.OPCIONES.forEach { opcion ->
                    val activo = opcion == emojiActual
                    TextButton(
                        onClick = { emojiElegido = opcion },
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            containerColor = if (activo) MaterialTheme.colorScheme.outline.copy(alpha = 0.5f) else androidx.compose.ui.graphics.Color.Transparent,
                        ),
                    ) { Text(opcion, style = MaterialTheme.typography.titleLarge) }
                }
            }

            OutlinedTextField(
                value = topeTexto,
                onValueChange = { topeTexto = it },
                label = { Text("Cuánto te puedes gastar") },
                prefix = { Text("$ ") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Se renueva", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Periodicidad.entries.forEachIndexed { indice, opcion ->
                    SegmentedButton(
                        selected = periodicidad == opcion,
                        onClick = { periodicidad = opcion },
                        shape = SegmentedButtonDefaults.itemShape(indice, Periodicidad.entries.size),
                    ) { Text(opcion.etiqueta) }
                }
            }

            if (periodicidad == Periodicidad.MENSUAL) {
                OutlinedTextField(
                    value = diaTexto,
                    onValueChange = { diaTexto = it },
                    label = { Text("Día del mes en que arranca (1 a ${Bolsillo.DIA_INICIO_MAXIMO})") },
                    supportingText = {
                        Text("1 es el mes calendario. Pon 25 si tu mes empieza cuando te pagan.")
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text("Color", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PALETA.forEachIndexed { indice, color ->
                    IconButton(onClick = { colorIndex = indice }) {
                        PuntoDeCategoria(color.color, tamano = if (indice == colorIndex) 22 else 14)
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Mostrar en el reloj", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = if (enReloj && otrosEnReloj >= Bolsillo.MAXIMO_EN_RELOJ) {
                            "Ya hay ${Bolsillo.MAXIMO_EN_RELOJ} en el reloj: este no se verá hasta que quites otro."
                        } else {
                            "El reloj muestra hasta ${Bolsillo.MAXIMO_EN_RELOJ} bolsillos."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.Switch(
                    checked = enReloj,
                    onCheckedChange = {
                        enReloj = it
                        // Sin reloj no hay tile: se apaga también.
                        if (!it) enTile = false
                    },
                )
            }

            if (enReloj) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Destacar en el tile", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = if (enTile && otrosEnTile >= Bolsillo.MAXIMO_EN_TILE) {
                                "Ya hay ${Bolsillo.MAXIMO_EN_TILE} destacados: este no se verá hasta que quites otro."
                            } else {
                                "Cada uno es una pantalla completa en el widget del reloj, que pasas deslizando (hasta ${Bolsillo.MAXIMO_EN_TILE})."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    androidx.compose.material3.Switch(checked = enTile, onCheckedChange = { enTile = it })
                }
            }

            HorizontalDivider()

            Text("Categorías que gastan de este bolsillo", style = MaterialTheme.typography.labelLarge)
            categorias.forEach { categoria ->
                val enOtro = categoria.bolsilloId != null && categoria.bolsilloId != bolsillo?.id
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = categoria.id in elegidas,
                        onCheckedChange = { marcada ->
                            elegidas = if (marcada) elegidas + categoria.id else elegidas - categoria.id
                        },
                    )
                    PuntoDeCategoria(colorDeCategoria(categoria), tamano = 10)
                    Text(
                        text = "  ${categoria.nombre}",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (enOtro && categoria.id in elegidas) {
                        Text(
                            "pasa de otro bolsillo",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = "Una categoría solo puede estar en un bolsillo, para que un mismo gasto no se descuente dos veces.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Button(
                onClick = { onGuardar(nombre.trim(), tope, periodicidad, dia, colorIndex, elegidas, enReloj, enTile, emojiElegido) },
                enabled = valido,
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = AcentoAccion,
                    contentColor = SobreAcentoAccion,
                ),
            ) { Text(if (bolsillo == null) "Crear bolsillo" else "Guardar cambios") }

            if (onEliminar != null) {
                if (confirmandoBorrado) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { confirmandoBorrado = false }) { Text("Cancelar") }
                        TextButton(onClick = onEliminar) {
                            Text("Sí, eliminar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                } else {
                    TextButton(onClick = { confirmandoBorrado = true }) {
                        Text("Eliminar bolsillo", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
