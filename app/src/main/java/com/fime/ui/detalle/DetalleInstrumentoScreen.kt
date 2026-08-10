package com.fime.ui.detalle

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.domain.Confianza
import com.fime.domain.SaldoDerivado
import com.fime.domain.simulador.Obligacion
import com.fime.domain.simulador.Obligaciones
import com.fime.data.db.entity.TipoMovimiento
import com.fime.ui.TarjetaBorde
import com.fime.ui.colorDe
import com.fime.ui.comoPesos
import com.fime.ui.cuentas.InstrumentoConSaldo
import com.fime.ui.pagos.RegistrarPagoSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val FORMATO_FECHA = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm")

/**
 * Detalle de una tarjeta, cuenta o crédito: de dónde sale la cifra que se muestra.
 *
 * Los movimientos van con su aporte al saldo (suman o restan) y con el subtotal
 * corrido, para que se pueda seguir el cálculo línea a línea.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetalleInstrumentoScreen(
    item: InstrumentoConSaldo,
    movimientos: List<Movimiento>,
    /** Cuentas que pueden financiar un pago. Vacía si el usuario no tiene ninguna. */
    cuentas: List<Instrumento>,
    onVolver: () -> Unit,
    onEditar: () -> Unit,
    onRegistrarPago: (valor: Double, origen: Instrumento?) -> Unit,
    onLimpiarDatos: () -> Unit,
    onEliminar: () -> Unit,
) {
    var menuAbierto by remember { mutableStateOf(false) }
    var confirmando by remember { mutableStateOf<Confirmacion?>(null) }
    // Los movimientos son el detalle fino: se abren cuando se piden.
    var movimientosVisibles by remember(item.instrumento.id) { mutableStateOf(false) }
    var rediferiendo by remember(item.instrumento.id) { mutableStateOf<Obligacion?>(null) }
    var pagando by remember(item.instrumento.id) { mutableStateOf(false) }

    val color = colorDe(item.instrumento)
    val propios = movimientos.filter { it.instrumentoId == item.instrumento.id }

    val cargos = propios.filter { it.tipo.signo > 0 }.sumOf { it.valor }
    val abonos = propios.filter { it.tipo.signo < 0 }.sumOf { it.valor }

    val tasa = item.instrumento.tasaMensual ?: 0.0
    val deudas = remember(propios, tasa) {
        if (item.esTarjeta) Obligaciones.activas(propios, tasa) else emptyList()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item.instrumento.alias) },
                navigationIcon = {
                    IconButton(onClick = onVolver) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    IconButton(onClick = onEditar) {
                        Icon(Icons.Filled.Edit, contentDescription = "Cambiar nombre y color")
                    }
                    IconButton(onClick = { menuAbierto = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Más opciones")
                    }
                    DropdownMenu(
                        expanded = menuAbierto,
                        onDismissRequest = { menuAbierto = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Limpiar movimientos y extractos") },
                            onClick = {
                                menuAbierto = false
                                confirmando = Confirmacion.LIMPIAR
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Eliminar este producto") },
                            onClick = {
                                menuAbierto = false
                                confirmando = Confirmacion.ELIMINAR
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item {
                TarjetaBorde(modifier = Modifier.fillMaxWidth(), color = color) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (item.esCuenta) "Movimiento neto" else "Debes",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = item.deuda.comoPesos(),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = color,
                        )

                        // La derivación es lo que hace auditable la cifra: el
                        // usuario puede contrastarla contra la app del banco.
                        if (item.derivado.hayAncla) {
                            Text(
                                text = etiquetaConfianza(item.derivado),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (item.derivado.confianza == Confianza.STALE) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )

                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text(
                                "Cómo se calcula",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            item.derivado.terminos.forEach { t ->
                                Linea(
                                    etiqueta = t.concepto,
                                    valor = t.valor.comoPesos(),
                                    nota = t.origen,
                                )
                            }
                            item.derivado.advertencias.forEach { aviso ->
                                Text(
                                    text = "⚠ $aviso",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }

                        HorizontalDivider(Modifier.padding(vertical = 8.dp))

                        Linea(if (item.esCuenta) "Salidas" else "Cargos", cargos.comoPesos())
                        Linea(if (item.esCuenta) "Entradas" else "Abonos", abonos.comoPesos())
                        Linea("Movimientos", "${propios.size}")

                        if (item.esCredito) {
                            Text(
                                text = "En un crédito la deuda viene del extracto, no de la " +
                                    "suma de movimientos: aquí solo se registra la cuota mensual.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
            }

            // Pagar es la acción que se toma después de mirar cuánto se debe,
            // así que va pegada a la cifra. En una cuenta no significa nada.
            if (!item.esCuenta) {
                item {
                    Button(
                        onClick = { pagando = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Registrar pago")
                    }
                }
            }

            if (deudas.isNotEmpty()) {
                item {
                    ResumenDeudasActivas(deudas, color)
                }

                items(deudas, key = { "deuda-${it.id}" }) { deuda ->
                    FilaDeuda(
                        deuda = deuda,
                        color = color,
                        onCambiarCuotas = { rediferiendo = deuda },
                    )
                }
            }

            item {
                Encabezado(
                    texto = "Movimientos (${propios.size})",
                    abierto = movimientosVisibles,
                    onClick = { movimientosVisibles = !movimientosVisibles },
                )
            }

            if (movimientosVisibles) {
                if (propios.isEmpty()) {
                    item {
                        Text(
                            text = "Todavía no hay movimientos de este producto.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                } else {
                    items(propios, key = { it.id }) { movimiento ->
                        FilaDetalle(movimiento, color)
                    }
                }
            }
        }
    }

    if (pagando) {
        RegistrarPagoSheet(
            destino = item.instrumento,
            cuotaDelPeriodo = item.cuotaDelPeriodo,
            cuentas = cuentas,
            onCerrar = { pagando = false },
            onRegistrar = { valor, origen ->
                onRegistrarPago(valor, origen)
                pagando = false
            },
        )
    }

    rediferiendo?.let { deuda ->
        CambiarCuotasDialog(
            deuda = deuda,
            tasaVigente = tasa,
            onCerrar = { rediferiendo = null },
        )
    }

    confirmando?.let { tipo ->
        DialogoConfirmar(
            tipo = tipo,
            nombre = item.instrumento.alias,
            movimientos = propios.size,
            onCancelar = { confirmando = null },
            onConfirmar = {
                confirmando = null
                if (tipo == Confirmacion.LIMPIAR) onLimpiarDatos() else onEliminar()
            },
        )
    }
}

/** Título de sección que se abre y se cierra. */
@Composable
private fun Encabezado(texto: String, abierto: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = texto,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Icon(
            imageVector = if (abierto) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = if (abierto) "Ocultar" else "Mostrar",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Cabecera de las deudas vivas: cuántas son y qué pesan.
 *
 * Es la cifra que hace comparable la tarjeta con la app del banco antes de
 * simular cualquier cambio de cuotas.
 */
@Composable
private fun ResumenDeudasActivas(deudas: List<Obligacion>, color: androidx.compose.ui.graphics.Color) {
    Column(Modifier.padding(top = 16.dp)) {
        Text(
            text = "Deudas activas (${deudas.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Toca el lápiz para simular otro número de cuotas.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        TarjetaBorde(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            color = color,
        ) {
            Column(Modifier.padding(16.dp)) {
                Linea("Capital pendiente", deudas.sumOf { it.saldoPendiente }.comoPesos())
                Linea("Cuota del próximo mes", deudas.sumOf { it.primeraCuota }.comoPesos())
                Linea("Intereses que faltan", deudas.sumOf { it.interesRemanente }.comoPesos())
            }
        }
    }
}

/** Una deuda diferida viva, con su plazo y el lápiz para reprogramarla. */
@Composable
private fun FilaDeuda(
    deuda: Obligacion,
    color: androidx.compose.ui.graphics.Color,
    onCambiarCuotas: () -> Unit,
) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth(), color = color.copy(alpha = 0.45f)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = deuda.descripcion,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                )
                Text(
                    text = buildString {
                        deuda.cuotasTotales?.let { total ->
                            append("Cuota ${deuda.cuotaActual} de $total")
                        } ?: append("${deuda.cuotasRestantes} cuotas")
                        append(" · ${deuda.cuotaCapital.comoPesos()}/mes")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Te faltan ${deuda.cuotasRestantes} · " +
                        "quedan ${deuda.saldoPendiente.comoPesos()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onCambiarCuotas) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = "Cambiar las cuotas de ${deuda.descripcion}",
                    tint = color,
                )
            }
        }
    }
}

/**
 * Simulación de reprogramar una deuda concreta.
 *
 * Muestra deltas y no cifras absolutas: la cuota nueva por sí sola no dice si
 * conviene, la diferencia contra lo que se paga hoy sí. Nada de esto toca los
 * datos: es una proyección.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CambiarCuotasDialog(
    deuda: Obligacion,
    tasaVigente: Double,
    onCerrar: () -> Unit,
) {
    val opciones = listOf(3, 6, 12, 24, 36, 48).filter { it != deuda.cuotasRestantes }
    var plazo by remember(deuda.id) { mutableStateOf(opciones.firstOrNull() ?: 12) }

    val cambio = remember(deuda.id, plazo, tasaVigente) {
        Obligaciones.rediferir(deuda, plazo, tasaVigente)
    }

    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text(deuda.descripcion, maxLines = 2) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Hoy: ${deuda.cuotasRestantes} cuotas de " +
                        "${deuda.cuotaCapital.comoPesos()} + intereses",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text("¿A cuántas cuotas?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    opciones.forEach { n ->
                        FilterChip(
                            selected = n == plazo,
                            onClick = { plazo = n },
                            label = { Text("$n") },
                        )
                    }
                }

                cambio?.let { c ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Linea("Cuota del próximo mes", conSigno(c.deltaCuota))
                    Linea("Intereses que faltan", conSigno(c.deltaInteres))

                    c.costoPorPesoDeAlivio?.let { costo ->
                        Text(
                            text = "Por cada peso que te alivias al mes, pagas " +
                                "%.2f de interés extra".format(costo),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    if (tasaVigente > deuda.tasaMensual) {
                        Text(
                            text = "⚠ Reprogramar re-precia la deuda a la tasa de hoy.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                Text(
                    text = "Es una simulación: el cambio de cuotas se pide en el banco.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCerrar) { Text("Listo") }
        },
    )
}

/** Un delta se lee mejor con el signo explícito. */
private fun conSigno(valor: Double): String =
    (if (valor > 0) "+" else if (valor < 0) "−" else "") + kotlin.math.abs(valor).comoPesos()

/** Acciones destructivas: siempre pasan por confirmación. */
private enum class Confirmacion { LIMPIAR, ELIMINAR }

@Composable
private fun DialogoConfirmar(
    tipo: Confirmacion,
    nombre: String,
    movimientos: Int,
    onCancelar: () -> Unit,
    onConfirmar: () -> Unit,
) {
    val esLimpiar = tipo == Confirmacion.LIMPIAR

    AlertDialog(
        onDismissRequest = onCancelar,
        title = {
            Text(if (esLimpiar) "¿Limpiar los datos?" else "¿Eliminar $nombre?")
        },
        text = {
            Text(
                if (esLimpiar) {
                    "Se borrarán los $movimientos movimientos y los extractos de " +
                        "$nombre. El nombre y el color se conservan. No se puede deshacer."
                } else {
                    "Se borrará $nombre junto con sus $movimientos movimientos y sus " +
                        "extractos. No se puede deshacer."
                }
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirmar) {
                Text(
                    text = if (esLimpiar) "Limpiar" else "Eliminar",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancelar) { Text("Cancelar") }
        },
    )
}

@Composable
private fun Linea(etiqueta: String, valor: String, nota: String? = null) {
    Column(Modifier.padding(vertical = 1.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(etiqueta, style = MaterialTheme.typography.bodyMedium)
            Text(valor, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        nota?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Deja claro a qué fecha corresponde la cifra y con qué respaldo. */
private fun etiquetaConfianza(derivado: SaldoDerivado): String {
    val fecha = derivado.fechaReferencia
        ?.let {
            java.time.Instant.ofEpochMilli(it)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .toString()
        }
        ?: "sin fecha"

    return when (derivado.confianza) {
        Confianza.ALTA -> "Al día · datos hasta $fecha"
        Confianza.MEDIA -> "Del corte del $fecha · sin movimientos posteriores"
        Confianza.STALE -> "Desactualizado · última información del $fecha"
    }
}

@Composable
private fun FilaDetalle(movimiento: Movimiento, color: androidx.compose.ui.graphics.Color) {
    val suma = movimiento.tipo.signo > 0

    TarjetaBorde(modifier = Modifier.fillMaxWidth(), color = color.copy(alpha = 0.45f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(4.dp)
                    .height(70.dp)
                    .background(color),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = movimiento.contraparte,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                    )
                    Text(
                        text = buildString {
                            append(etiqueta(movimiento.tipo))
                            movimiento.cuotaTotal?.takeIf { it > 1 }?.let { total ->
                                append(" · cuota ${movimiento.cuotaActual}/$total")
                            }
                            movimiento.valorCuota?.let {
                                append(" · ${it.comoPesos()}/mes")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = Instant.ofEpochMilli(movimiento.fechaHora)
                            .atZone(ZoneId.systemDefault())
                            .format(FORMATO_FECHA),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = (if (suma) "+" else "−") + movimiento.valor.comoPesos(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (suma) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

private fun etiqueta(tipo: TipoMovimiento) = when (tipo) {
    TipoMovimiento.COMPRA -> "Compra"
    TipoMovimiento.AVANCE -> "Avance"
    TipoMovimiento.ABONO -> "Abono"
    TipoMovimiento.CARGO -> "Cargo"
    TipoMovimiento.TRANSFERENCIA_SALIDA -> "Enviada"
    TipoMovimiento.TRANSFERENCIA_ENTRADA -> "Recibida"
    TipoMovimiento.OTRO -> "Otro"
}
