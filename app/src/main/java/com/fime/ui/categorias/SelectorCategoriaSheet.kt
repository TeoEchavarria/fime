package com.fime.ui.categorias

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Categoria
import com.fime.ui.PALETA
import com.fime.ui.TarjetaBorde

/** Qué se está recategorizando. */
sealed interface ObjetoACategorizar {
    val titulo: String
    val categoriaActual: Long

    /** Una compra concreta. Se puede recordar la decisión para todo el comercio. */
    data class Compra(
        val movimientoId: Long,
        val comercio: String,
        override val categoriaActual: Long,
    ) : ObjetoACategorizar {
        override val titulo: String get() = comercio
    }

    /** Un crédito entero: su cuota no viene de ningún comercio. */
    data class Producto(
        val instrumentoId: Long,
        val nombre: String,
        override val categoriaActual: Long,
    ) : ObjetoACategorizar {
        override val titulo: String get() = nombre
    }
}

/**
 * Elegir en qué categoría cae una deuda.
 *
 * La casilla "aplicar a todas las compras de este comercio" viene marcada porque
 * es lo que casi siempre se quiere: un extracto trae decenas de filas del mismo
 * sitio y corregirlas una por una no es viable. Se puede desmarcar para la
 * excepción —el mercado que se hizo en la tienda de la gasolinera— sin que eso
 * reclasifique el resto de la gasolinera.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectorCategoriaSheet(
    objeto: ObjetoACategorizar,
    categorias: List<Categoria>,
    onCerrar: () -> Unit,
    onElegir: (categoriaId: Long, recordarComercio: Boolean) -> Unit,
    onCrearCategoria: (nombre: String, colorIndex: Int) -> Unit,
    /**
     * Si «recordarlo para todo el comercio» arranca marcada. En las compras sí; en
     * las transferencias no, porque el mismo destino (un Nequi) puede ser el bus o
     * el almuerzo.
     */
    recordarPorDefecto: Boolean = true,
    /** Una categoría que se propone, y por qué: sale resaltada arriba de las demás. */
    sugerida: Long? = null,
    motivoSugerencia: String? = null,
) {
    val estado = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var recordar by remember { mutableStateOf(recordarPorDefecto) }
    var creando by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estado) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "¿En qué se fue?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = objeto.titulo,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )

            // La sugerida va primero para aceptarla con un toque.
            val ordenadas = categorias.sortedByDescending { it.id == sugerida }
            ordenadas.forEach { categoria ->
                FilaCategoria(
                    categoria = categoria,
                    seleccionada = categoria.id == objeto.categoriaActual,
                    nota = if (categoria.id == sugerida) "💡 ${motivoSugerencia ?: "Sugerida"}" else null,
                    onClick = {
                        onElegir(categoria.id, recordar && objeto is ObjetoACategorizar.Compra)
                        onCerrar()
                    },
                )
            }

            if (objeto is ObjetoACategorizar.Compra) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = recordar, onCheckedChange = { recordar = it })
                    Text(
                        text = "Recordarlo para todo lo de “${objeto.comercio}”",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            if (creando) {
                NuevaCategoria(
                    onCancelar = { creando = false },
                    onCrear = { nombre, color ->
                        onCrearCategoria(nombre, color)
                        creando = false
                    },
                )
            } else {
                TextButton(onClick = { creando = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("  Crear otra categoría")
                }
            }
        }
    }
}

@Composable
private fun FilaCategoria(
    categoria: Categoria,
    seleccionada: Boolean,
    onClick: () -> Unit,
    nota: String? = null,
) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = if (seleccionada) {
            colorDeCategoria(categoria)
        } else {
            MaterialTheme.colorScheme.outline
        },
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PuntoDeCategoria(colorDeCategoria(categoria), tamano = 10)
            Column(Modifier.weight(1f)) {
                Text(text = categoria.nombre, style = MaterialTheme.typography.bodyLarge)
                if (nota != null) {
                    Text(
                        text = nota,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (seleccionada) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Actual",
                    tint = colorDeCategoria(categoria),
                )
            }
        }
    }
}

/** Alta de una categoría propia: nombre y color. */
@Composable
private fun NuevaCategoria(
    onCancelar: () -> Unit,
    onCrear: (nombre: String, colorIndex: Int) -> Unit,
) {
    var nombre by remember { mutableStateOf("") }
    var colorIndex by remember { mutableIntStateOf(2) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = nombre,
            onValueChange = { nombre = it },
            label = { Text("Nombre de la categoría") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PALETA.forEachIndexed { indice, color ->
                IconButton(onClick = { colorIndex = indice }) {
                    PuntoDeCategoria(
                        color = color.color,
                        tamano = if (indice == colorIndex) 22 else 14,
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onCancelar) { Text("Cancelar") }
            TextButton(
                onClick = { onCrear(nombre, colorIndex) },
                enabled = nombre.isNotBlank(),
            ) { Text("Crear") }
        }
    }
}

/**
 * Gestión de categorías: crear las propias y borrarlas.
 *
 * Las cuatro base no se pueden borrar. `Varios` es el destino de todo lo que no
 * se sabe clasificar, y sin él habría deuda que no aparecería en ningún reparto.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GestionCategoriasSheet(
    categorias: List<Categoria>,
    onCerrar: () -> Unit,
    onCrear: (nombre: String, colorIndex: Int) -> Unit,
    onEliminar: (Categoria) -> Unit,
) {
    val estado = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var creando by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estado) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Tus categorías",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 6.dp),
            )

            categorias.forEach { categoria ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PuntoDeCategoria(colorDeCategoria(categoria), tamano = 10)
                    Text(
                        text = categoria.nombre,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    if (!categoria.esBase) {
                        IconButton(onClick = { onEliminar(categoria) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Eliminar ${categoria.nombre}",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            Text(
                text = "Lo que borres vuelve a Varios, que es donde cae todo lo que " +
                    "la app no sabe clasificar.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

            if (creando) {
                NuevaCategoria(
                    onCancelar = { creando = false },
                    onCrear = { nombre, color ->
                        onCrear(nombre, color)
                        creando = false
                    },
                )
            } else {
                TextButton(onClick = { creando = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("  Crear categoría")
                }
            }
        }
    }
}
