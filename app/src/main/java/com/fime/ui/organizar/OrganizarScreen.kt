package com.fime.ui.organizar

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Categoria
import com.fime.domain.categorias.OrigenCategoria
import com.fime.domain.organizar.MovimientoPorOrganizar
import com.fime.ui.TarjetaBorde
import com.fime.ui.categorias.ObjetoACategorizar
import com.fime.ui.categorias.PuntoDeCategoria
import com.fime.ui.categorias.SelectorCategoriaSheet
import com.fime.ui.categorias.colorDeCategoria
import com.fime.ui.comoPesos
import com.fime.ui.theme.AcentoAccion
import com.fime.ui.theme.SobreAcentoAccion
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ES = Locale.forLanguageTag("es-CO")
private val FECHA = DateTimeFormatter.ofPattern("d MMM", ES)
private val FECHA_HORA = DateTimeFormatter.ofPattern("d MMM · HH:mm", ES)
private val MES = DateTimeFormatter.ofPattern("MMMM yyyy", ES)

/** Lo que la tarjeta de ubicación necesita saber para decir qué falta. */
data class EstadoUbicacion(
    val activada: Boolean = false,
    val permisoPreciso: Boolean = false,
    val permisoSegundoPlano: Boolean = false,
    /** En el sabor sin SMS no hace falta el permiso «todo el tiempo». */
    val requiereSegundoPlano: Boolean = false,
)

/**
 * Organizar los gastos: decidir a qué categoría —y por tanto a qué bolsillo— va
 * cada uno.
 *
 * Dos maneras de hacerlo: la **lista** (se ve todo y se corrige lo que se quiera)
 * y **uno por uno** (la app presenta el siguiente pendiente con su sugerencia y se
 * decide con un toque). Esta última es la rápida cuando hay cientos por revisar.
 */
@Composable
fun OrganizarScreen(
    estado: EstadoOrganizar,
    mensaje: String?,
    onVolver: () -> Unit,
    onMoverMes: (Int) -> Unit,
    onTodoElHistorial: (Boolean) -> Unit,
    onSoloPendientes: (Boolean) -> Unit,
    onUnoPorUno: (Boolean) -> Unit,
    onSaltar: (Long) -> Unit,
    onAsignar: (movimientoId: Long, comercio: String, categoriaId: Long, recordar: Boolean) -> Unit,
    onConfirmarReconocidas: () -> Unit,
    onCrearCategoria: (nombre: String, colorIndex: Int) -> Unit,
    onMensajeMostrado: () -> Unit,
    ubicacion: EstadoUbicacion = EstadoUbicacion(),
    onActivarUbicacion: () -> Unit = {},
    onDesactivarUbicacion: () -> Unit = {},
    onAjustesUbicacion: () -> Unit = {},
    onProbarUbicacion: () -> Unit = {},
    onBorrarUbicaciones: () -> Unit = {},
) {
    // Atrás sale del modo uno por uno antes de salir de la pantalla.
    BackHandler { if (estado.unoPorUno) onUnoPorUno(false) else onVolver() }

    var abierto by remember { mutableStateOf<MovimientoPorOrganizar?>(null) }
    val avisos = remember { SnackbarHostState() }
    LaunchedEffect(mensaje) {
        mensaje ?: return@LaunchedEffect
        avisos.showSnackbar(mensaje)
        onMensajeMostrado()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { if (estado.unoPorUno) onUnoPorUno(false) else onVolver() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                    Text(
                        text = "Organizar",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                }

                Encabezado(estado, onMoverMes, onTodoElHistorial)

                if (estado.unoPorUno) {
                    UnoPorUno(
                        estado = estado,
                        onSaltar = onSaltar,
                        onAsignar = onAsignar,
                        onOtra = { abierto = it },
                        onTerminar = { onUnoPorUno(false) },
                    )
                } else {
                    Lista(
                        estado = estado,
                        onSoloPendientes = onSoloPendientes,
                        onUnoPorUno = { onUnoPorUno(true) },
                        onConfirmarReconocidas = onConfirmarReconocidas,
                        onAbrir = { abierto = it },
                        ubicacion = ubicacion,
                        onActivarUbicacion = onActivarUbicacion,
                        onDesactivarUbicacion = onDesactivarUbicacion,
                        onAjustesUbicacion = onAjustesUbicacion,
                        onProbarUbicacion = onProbarUbicacion,
                        onBorrarUbicaciones = onBorrarUbicaciones,
                    )
                }
            }

            SnackbarHost(
                hostState = avisos,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }

    abierto?.let { item ->
        SelectorCategoriaSheet(
            objeto = ObjetoACategorizar.Compra(
                movimientoId = item.movimiento.id,
                comercio = item.movimiento.contraparte,
                categoriaActual = item.categoria?.id ?: Categoria.VARIOS,
            ),
            categorias = estado.categorias,
            onCerrar = { abierto = null },
            onElegir = { categoriaId, recordar ->
                onAsignar(item.movimiento.id, item.movimiento.contraparte, categoriaId, recordar)
            },
            onCrearCategoria = onCrearCategoria,
            recordarPorDefecto = item.aplicaRegla,
            sugerida = item.sugerencia?.categoriaId,
            motivoSugerencia = item.sugerencia?.motivo,
        )
    }
}

// ---------------------------------------------------------------------------------

@Composable
private fun Encabezado(
    estado: EstadoOrganizar,
    onMoverMes: (Int) -> Unit,
    onTodoElHistorial: (Boolean) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val mes = estado.mes
            IconButton(onClick = { onMoverMes(-1) }, enabled = mes != null) {
                Icon(Icons.Filled.ChevronLeft, contentDescription = "Mes anterior")
            }
            Text(
                text = mes?.let { MES.format(it).replaceFirstChar(Char::uppercase) } ?: "Todo el historial",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            IconButton(onClick = { onMoverMes(1) }, enabled = mes != null && mes < YearMonth.now()) {
                Icon(Icons.Filled.ChevronRight, contentDescription = "Mes siguiente")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            FilterChip(
                selected = estado.mes == null,
                onClick = { onTodoElHistorial(estado.mes != null) },
                label = { Text("Todo el historial") },
            )
        }
        Text(
            text = if (estado.pendientes == 0) {
                "Todo organizado (${estado.organizados})."
            } else {
                "${estado.pendientes} por organizar · ${estado.totalPendiente.comoPesos()}   ·   ${estado.organizados} listos"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun Lista(
    estado: EstadoOrganizar,
    onSoloPendientes: (Boolean) -> Unit,
    onUnoPorUno: () -> Unit,
    onConfirmarReconocidas: () -> Unit,
    onAbrir: (MovimientoPorOrganizar) -> Unit,
    ubicacion: EstadoUbicacion,
    onActivarUbicacion: () -> Unit,
    onDesactivarUbicacion: () -> Unit,
    onAjustesUbicacion: () -> Unit,
    onProbarUbicacion: () -> Unit,
    onBorrarUbicaciones: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item {
            TarjetaDeUbicacion(
                ubicacion = ubicacion,
                conUbicacion = estado.conUbicacion,
                onActivar = onActivarUbicacion,
                onDesactivar = onDesactivarUbicacion,
                onAjustes = onAjustesUbicacion,
                onProbar = onProbarUbicacion,
                onBorrar = onBorrarUbicaciones,
            )
            Box(Modifier.padding(top = 8.dp))
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = estado.soloPendientes,
                        onClick = { onSoloPendientes(true) },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("Por organizar (${estado.pendientes})") }
                    SegmentedButton(
                        selected = !estado.soloPendientes,
                        onClick = { onSoloPendientes(false) },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("Todos (${estado.pendientes + estado.organizados})") }
                }

                if (estado.pendientes > 0) {
                    Button(
                        onClick = onUnoPorUno,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AcentoAccion,
                            contentColor = SobreAcentoAccion,
                        ),
                    ) { Text("Organizar uno por uno") }
                }
                if (estado.porConfirmar > 0) {
                    OutlinedButton(onClick = onConfirmarReconocidas, modifier = Modifier.fillMaxWidth()) {
                        Text("Confirmar los ${estado.porConfirmar} que la app ya reconoció")
                    }
                }
                HorizontalDivider(Modifier.padding(top = 4.dp))
            }
        }

        if (estado.cargado && estado.items.isEmpty()) {
            item {
                Text(
                    text = if (estado.soloPendientes) "Nada por organizar aquí. 🎉" else "Sin gastos en este periodo.",
                    modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(estado.items, key = { it.movimiento.id }) { item ->
            FilaDeGasto(item, estado.categorias, onClick = { onAbrir(item) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
        }
    }
}

@Composable
private fun FilaDeGasto(
    item: MovimientoPorOrganizar,
    categorias: List<Categoria>,
    onClick: () -> Unit,
) {
    val m = item.movimiento
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                m.contraparte,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                fechaLegible(m.fechaHora) + if (m.tieneUbicacion) "  ·  📍 ±${(m.precisionMetros ?: 0.0).toInt()} m" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            EtiquetaDeDestino(item)
            item.sugerencia?.takeIf { !item.organizado }?.let { s ->
                val nombre = categorias.firstOrNull { it.id == s.categoriaId }?.nombre
                Text(
                    text = "💡 ${s.motivo}" + (nombre?.let { " ($it)" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(m.valor.comoPesos(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            Text(
                text = if (item.organizado) "✓ listo" else "por organizar",
                style = MaterialTheme.typography.labelSmall,
                color = if (item.organizado) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** `🛒 Mercado · Alimentación`, o solo la categoría si no cuenta para ningún bolsillo. */
@Composable
private fun EtiquetaDeDestino(item: MovimientoPorOrganizar) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PuntoDeCategoria(colorDeCategoria(item.categoria), tamano = 8)
        Text(
            text = "  " + buildString {
                item.bolsillo?.let { append(it.emojiVisible).append(' ').append(it.nombre).append(" · ") }
                append(item.categoria?.nombre ?: "Sin categoría")
                if (item.origen == OrigenCategoria.SIN_CLASIFICAR) append(" (sin clasificar)")
            },
            style = MaterialTheme.typography.bodySmall,
            color = colorDeCategoria(item.categoria),
        )
    }
}

// ---------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnoPorUno(
    estado: EstadoOrganizar,
    onSaltar: (Long) -> Unit,
    onAsignar: (Long, String, Long, Boolean) -> Unit,
    onOtra: (MovimientoPorOrganizar) -> Unit,
    onTerminar: () -> Unit,
) {
    val item = estado.siguiente
    if (item == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("🎉", style = MaterialTheme.typography.displayMedium)
            Text("No queda nada por organizar aquí", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onTerminar) { Text("Volver a la lista") }
        }
        return
    }

    val m = item.movimiento
    // Una compra suele repetirse en el mismo comercio y se recuerda; una
    // transferencia no: el mismo Nequi es el bus o el almuerzo según el día.
    var recordar by remember(m.id) { mutableStateOf(item.aplicaRegla) }
    val sugerida = item.sugerencia?.let { s -> estado.categorias.firstOrNull { it.id == s.categoriaId } }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val total = estado.pendientes
        Text(
            "${estado.posicion} de $total",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LinearProgressIndicator(
            progress = { if (total > 0) (estado.posicion - 1f) / total else 0f },
            modifier = Modifier.fillMaxWidth(),
            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
        )

        TarjetaBorde(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(m.contraparte, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(m.valor.comoPesos(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    fechaLegible(m.fechaHora),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (m.tieneUbicacion) {
                    Text(
                        "📍 Ubicación guardada (±${(m.precisionMetros ?: 0.0).toInt()} m)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (sugerida != null) {
            Text(
                "💡 ${item.sugerencia.motivo}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { onAsignar(m.id, m.contraparte, sugerida.id, recordar) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AcentoAccion, contentColor = SobreAcentoAccion),
            ) { Text("Sí: ${etiquetaDeCategoria(sugerida, estado)}") }
            Text("O elige otra:", style = MaterialTheme.typography.labelMedium)
        } else {
            Text("¿En qué se fue?", style = MaterialTheme.typography.labelLarge)
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            estado.categorias.filter { it.id != sugerida?.id }.forEach { categoria ->
                // Con borde del color de la categoría: en el tema oscuro un botón tonal
                // queda negro sobre negro y no se distingue del texto.
                OutlinedButton(
                    onClick = { onAsignar(m.id, m.contraparte, categoria.id, recordar) },
                    border = androidx.compose.foundation.BorderStroke(1.dp, colorDeCategoria(categoria)),
                ) {
                    PuntoDeCategoria(colorDeCategoria(categoria), tamano = 8)
                    Text("  ${etiquetaDeCategoria(categoria, estado)}")
                }
            }
            OutlinedButton(onClick = { onOtra(item) }) { Text("＋ Otra…") }
        }

        if (item.aplicaRegla) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = recordar, onCheckedChange = { recordar = it })
                Text(
                    "Recordarlo para todo lo de “${m.contraparte}”",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Text(
                "Las transferencias se organizan una por una: el mismo destino puede ser distinto cada vez.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { onSaltar(m.id) }) { Text("Saltar") }
            TextButton(onClick = onTerminar) { Text("Terminar") }
        }
    }
}

/** `Alimentación → 🛒 Mercado`, o solo el nombre si la categoría no cuenta para un bolsillo. */
private fun etiquetaDeCategoria(categoria: Categoria, estado: EstadoOrganizar): String {
    val bolsillo = estado.bolsillos.firstOrNull { it.id == categoria.bolsilloId }
    return if (bolsillo != null) "${categoria.nombre} → ${bolsillo.emojiVisible} ${bolsillo.nombre}" else categoria.nombre
}

/** `5 oct · 14:30`, o solo `5 oct` cuando la fila viene de un extracto que no trae hora. */
private fun fechaLegible(epochMillis: Long): String {
    val t = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
    return if (t.hour == 0 && t.minute == 0) FECHA.format(t) else FECHA_HORA.format(t)
}

// ---------------------------------------------------------------------------------

/**
 * Activar y vigilar la ubicación de los gastos.
 *
 * Dice con claridad qué falta (permiso, ajustes) en vez de fallar en silencio: sin el
 * permiso «todo el tiempo» los SMS que llegan con la app cerrada se registran igual,
 * pero sin lugar.
 */
@Composable
private fun TarjetaDeUbicacion(
    ubicacion: EstadoUbicacion,
    conUbicacion: Int,
    onActivar: () -> Unit,
    onDesactivar: () -> Unit,
    onAjustes: () -> Unit,
    onProbar: () -> Unit,
    onBorrar: () -> Unit,
) {
    var confirmandoBorrado by remember { mutableStateOf(false) }

    TarjetaBorde(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("📍 Lugar de los gastos", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (ubicacion.activada) "$conUbicacion gastos con ubicación" else "Apagado",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.Switch(
                    checked = ubicacion.activada,
                    onCheckedChange = { if (it) onActivar() else onDesactivar() },
                )
            }

            if (!ubicacion.activada) {
                Text(
                    "Fime puede anotar dónde haces cada gasto y sugerir la categoría por el lugar: lo que " +
                        "pagas en un mismo sitio suele ser lo mismo. Se queda en tu teléfono —Fime no tiene " +
                        "internet— y no va en el Excel.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                when {
                    !ubicacion.permisoPreciso -> {
                        Text(
                            "Falta el permiso de ubicación precisa. La aproximada, de cientos de metros, no " +
                                "distingue un local de otro.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Button(onClick = onActivar) { Text("Dar permiso") }
                    }

                    ubicacion.requiereSegundoPlano && !ubicacion.permisoSegundoPlano -> {
                        Text(
                            "Para anotar el lugar de los gastos que llegan por SMS con la app cerrada, en " +
                                "Ajustes → Permisos → Ubicación elige «Permitir todo el tiempo» y activa " +
                                "«Usar ubicación precisa». Lo que registres a mano ya la guarda.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onAjustes) { Text("Abrir ajustes") }
                    }

                    else -> Text(
                        "Listo: cada gasto nuevo guarda su lugar. El radio con el que se comparan es el menor " +
                            "que permite la precisión del GPS de cada uno, con mínimo de ${com.fime.domain.organizar.SugeridorPorHistorial.RADIO_MINIMO_M.toInt()} m.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ubicacion.permisoPreciso) {
                        OutlinedButton(onClick = onProbar) { Text("Probar ahora") }
                    }
                    if (conUbicacion > 0) {
                        OutlinedButton(onClick = { confirmandoBorrado = true }) { Text("Borrar guardadas") }
                    }
                }
                if (confirmandoBorrado) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("¿Borrar $conUbicacion ubicaciones?", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { confirmandoBorrado = false }) { Text("No") }
                        TextButton(onClick = { onBorrar(); confirmandoBorrado = false }) {
                            Text("Borrar", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
