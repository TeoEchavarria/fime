package com.fime.ui.registro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Instrumento
import com.fime.sms.LectorSmsRecientes
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.tieneNumero
import com.fime.data.db.entity.TipoMovimiento
import com.fime.ui.categorias.PuntoDeCategoria
import com.fime.ui.categorias.colorDeCategoria
import com.fime.ui.pagos.SelectorOrigen

/**
 * Alta manual de un movimiento, para lo que no llegó por SMS ni está en el extracto
 * (efectivo, una compra de la que no llegó el mensaje, un ajuste).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RegistroManualSheet(
    instrumentos: List<Instrumento>,
    categorias: List<Categoria>,
    onCerrar: () -> Unit,
    onImportarArchivo: () -> Unit,
    /** Relee los SMS recientes. Null en la versión que no puede leerlos. */
    onProcesarSms: (() -> Unit)? = null,
    onGuardar: (
        instrumentoId: Long,
        tipo: TipoMovimiento,
        valor: Double,
        descripcion: String,
        categoriaId: Long,
    ) -> Unit,
    /** Abono a una tarjeta o crédito: además del abono descuenta del origen. */
    onGuardarPago: (destino: Instrumento, valor: Double, origen: Instrumento?) -> Unit,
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

    // Arranca en Varios: es el destino de lo que no se clasifica, así que no
    // obliga a decidir para poder guardar.
    var categoriaId by remember { mutableStateOf(Categoria.VARIOS) }

    val cuentas = instrumentos.filter { it.tipo == TipoInstrumento.CUENTA }
    var origen by remember(cuentas) {
        mutableStateOf(cuentas.firstOrNull { it.esPredeterminada } ?: cuentas.firstOrNull())
    }

    // Un abono a una tarjeta o a un crédito es dinero que salió de algún lado;
    // en una cuenta, "abono" no aplica y no hay nada que preguntar.
    val esPago = tipo == TipoMovimiento.ABONO &&
        instrumentoElegido?.tipo?.let { it != TipoInstrumento.CUENTA } == true

    val valor = valorTexto.toDoubleOrNull() ?: 0.0
    // La descripción dejó de ser obligatoria: sin ella el movimiento se nombra
    // con su fecha y hora, que es más de lo que aporta un texto puesto a la
    // fuerza para poder pulsar Guardar.
    val puedeGuardar = instrumentoElegido != null && valor > 0

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estadoSheet) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Con el teclado abierto el botón de guardar quedaba fuera de
                // pantalla y no había forma de llegar a él. `imePadding` sube el
                // contenido y el scroll deja alcanzar el resto; la holgura de
                // abajo lo despeja del botón flotante de registro.
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 140.dp),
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

            // Segunda vía de rescate: los SMS que el receptor en vivo no alcanzó
            // a entender —porque el formato era nuevo o la app estaba recién
            // instalada— siguen en la bandeja del teléfono y se pueden releer.
            if (onProcesarSms != null) {
                OutlinedButton(
                    onClick = onProcesarSms,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Procesar mensajes recientes")
                }

                Text(
                    text = "Relee los SMS del banco de los últimos " +
                        "${LectorSmsRecientes.DIAS_POR_DEFECTO} días. " +
                        "Lo que ya esté registrado no se duplica.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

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

            // En un pago el concepto lo pone la propia app ("Pago desde Ahorros"):
            // lo que falta saber es de dónde salió el dinero.
            if (esPago) {
                SelectorOrigen(
                    cuentas = cuentas,
                    origen = origen,
                    onOrigen = { origen = it },
                )
            } else {
                OutlinedTextField(
                    value = descripcion,
                    onValueChange = { descripcion = it },
                    label = { Text("Descripción (opcional)") },
                    placeholder = { Text("Comercio o concepto") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("¿En qué se fue?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categorias.forEach { categoria ->
                        FilterChip(
                            selected = categoriaId == categoria.id,
                            onClick = { categoriaId = categoria.id },
                            leadingIcon = {
                                PuntoDeCategoria(colorDeCategoria(categoria), tamano = 8)
                            },
                            label = { Text(categoria.nombre) },
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val destino = instrumentoElegido ?: return@Button
                    if (esPago) {
                        onGuardarPago(destino, valor, origen)
                    } else {
                        onGuardar(destino.id, tipo, valor, descripcion.trim(), categoriaId)
                    }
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
