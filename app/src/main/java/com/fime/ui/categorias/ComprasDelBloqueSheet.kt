package com.fime.ui.categorias

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Categoria
import com.fime.ui.comoPesos
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Una compra suelta dentro de un bloque agregado.
 *
 * Lleva su categoría ya resuelta —regla del usuario, clasificador o `Varios`—
 * para que la fila no tenga que volver a decidirla.
 */
data class CompraDelBloque(
    val movimientoId: Long,
    val comercio: String,
    val valor: Double,
    val fechaHora: Long,
    val categoriaId: Long,
)

private val FORMATO_DIA = DateTimeFormatter.ofPattern("d MMM")

/**
 * Abre "Compras a una cuota" y deja etiquetar cada compra por separado.
 *
 * El bloque existe porque el corte cobra estas compras completas y como una
 * sola línea, pero dentro no son una cosa: el mercado es Alimentación y el cine
 * es Ocio. Sin poder entrar, todas se quedaban en la categoría del bloque y el
 * reparto por categorías mentía sobre en qué se fue el mes.
 *
 * Cada corrección se recuerda para todo el comercio (ver `ReglaCategoria`), así
 * que esto se hace una vez y no todos los meses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComprasDelBloqueSheet(
    titulo: String,
    compras: List<CompraDelBloque>,
    categorias: List<Categoria>,
    onCerrar: () -> Unit,
    onElegirCompra: (CompraDelBloque) -> Unit,
    /** Cómo se llaman las filas. La cuenta no tiene "compras", tiene movimientos. */
    sujeto: String = "compras",
) {
    ModalBottomSheet(
        onDismissRequest = onCerrar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(titulo, style = MaterialTheme.typography.titleMedium)
            Text(
                text = "${compras.size} $sujeto · toca una para cambiar su etiqueta",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // Lista y no Column: un corte puede traer decenas de compras a una
            // cuota y todas juntas desbordarían la hoja sin poder desplazarse.
            LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(compras, key = { it.movimientoId }) { compra ->
                    FilaCompra(
                        compra = compra,
                        categoria = categorias.firstOrNull { it.id == compra.categoriaId },
                        onClick = { onElegirCompra(compra) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilaCompra(
    compra: CompraDelBloque,
    categoria: Categoria?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(compra.comercio, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = fechaCorta(compra.fechaHora),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = compra.valor.comoPesos(),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.End,
            )
            ChipCategoria(categoria)
        }
    }
}

private fun fechaCorta(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(FORMATO_DIA)
