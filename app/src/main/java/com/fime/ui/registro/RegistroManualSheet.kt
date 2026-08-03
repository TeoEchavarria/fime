package com.fime.ui.registro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.tieneNumero
import com.fime.data.db.entity.TipoMovimiento

/**
 * Alta manual de un movimiento, para lo que no llegó por SMS ni está en el extracto
 * (efectivo, una compra de la que no llegó el mensaje, un ajuste).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RegistroManualSheet(
    instrumentos: List<Instrumento>,
    onCerrar: () -> Unit,
    onImportarArchivo: () -> Unit,
    onGuardar: (instrumentoId: Long, tipo: TipoMovimiento, valor: Double, descripcion: String) -> Unit,
) {
    val estadoSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Arranca en la cuenta de Ahorros: es lo que se registra a mano con más
    // frecuencia (efectivo, ajustes), no una tarjeta.
    var instrumentoElegido by remember(instrumentos) {
        mutableStateOf(
            instrumentos.firstOrNull { it.esPredeterminada } ?: instrumentos.firstOrNull()
        )
    }
    // El tipo se reinicia al cambiar de producto: un "Compra" no aplica a una
    // cuenta ni un "Entra dinero" a una tarjeta.
    var tipo by remember(instrumentoElegido?.id) {
        mutableStateOf(tiposPara(instrumentoElegido?.tipo).first())
    }
    var valorTexto by remember { mutableStateOf("") }
    var descripcion by remember { mutableStateOf("") }

    val valor = valorTexto.toDoubleOrNull() ?: 0.0
    val puedeGuardar = instrumentoElegido != null && valor > 0 && descripcion.isNotBlank()

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estadoSheet) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Añadir",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            // Importar es la vía principal para meter datos; el alta manual es
            // para lo que no llegó en ningún archivo.
            OutlinedButton(
                onClick = onImportarArchivo,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Adjuntar extracto o movimientos")
            }

            Text(
                text = "Excel, PDF o el JSON de la app del banco.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 4.dp))

            Text(
                "O registra un movimiento a mano",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )

            if (instrumentos.isEmpty()) {
                Text(
                    "Primero necesitas una tarjeta o cuenta. Se crean solas al llegar " +
                        "un SMS del banco, o al importar un extracto.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }

            Text("¿En cuál?", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                instrumentos.forEach { instrumento ->
                    FilterChip(
                        selected = instrumentoElegido?.id == instrumento.id,
                        onClick = { instrumentoElegido = instrumento },
                        label = { Text(if (instrumento.tieneNumero) "${instrumento.alias} ••${instrumento.last4}" else instrumento.alias) },
                    )
                }
            }

            Text("¿Qué tipo?", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tiposPara(instrumentoElegido?.tipo).forEach { opcion ->
                    FilterChip(
                        selected = tipo == opcion,
                        onClick = { tipo = opcion },
                        label = { Text(etiqueta(opcion)) },
                    )
                }
            }

            OutlinedTextField(
                value = valorTexto,
                onValueChange = { valorTexto = it.filter(Char::isDigit) },
                label = { Text("Monto") },
                prefix = { Text("$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = descripcion,
                onValueChange = { descripcion = it },
                label = { Text("Descripción") },
                placeholder = { Text("Comercio o concepto") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = {
                    instrumentoElegido?.let { onGuardar(it.id, tipo, valor, descripcion.trim()) }
                },
                enabled = puedeGuardar,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Guardar")
            }
        }
    }
}

/**
 * Los tipos que tienen sentido según el producto.
 *
 * En una cuenta solo hay dos direcciones posibles —entra o sale— y ofrecer más
 * opciones sería ruido. En un crédito lo único que se registra a mano es un
 * abono: las cuotas las trae el extracto.
 */
private fun tiposPara(tipo: TipoInstrumento?): List<TipoMovimiento> = when (tipo) {
    TipoInstrumento.CUENTA -> listOf(
        TipoMovimiento.TRANSFERENCIA_ENTRADA,
        TipoMovimiento.TRANSFERENCIA_SALIDA,
    )

    TipoInstrumento.CREDITO -> listOf(
        TipoMovimiento.ABONO,
        TipoMovimiento.CARGO,
    )

    else -> listOf(
        TipoMovimiento.COMPRA,
        TipoMovimiento.ABONO,
        TipoMovimiento.AVANCE,
        TipoMovimiento.CARGO,
    )
}

private fun etiqueta(tipo: TipoMovimiento) = when (tipo) {
    TipoMovimiento.COMPRA -> "Compra"
    TipoMovimiento.AVANCE -> "Avance"
    TipoMovimiento.ABONO -> "Abono / pago"
    TipoMovimiento.CARGO -> "Cargo"
    TipoMovimiento.TRANSFERENCIA_SALIDA -> "Sale dinero"
    TipoMovimiento.TRANSFERENCIA_ENTRADA -> "Entra dinero"
    TipoMovimiento.OTRO -> "Otro"
}
