package com.fime.ui.bolsillos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Bolsillo
import com.fime.domain.bolsillos.GastoDeBolsillo
import com.fime.ui.PALETA
import com.fime.ui.TarjetaBorde
import com.fime.ui.categorias.PuntoDeCategoria
import com.fime.ui.categorias.colorDeCategoria
import com.fime.ui.comoPesos
import com.fime.ui.theme.AcentoAccion
import com.fime.ui.theme.SobreAcentoAccion

private val ROJO_EXCEDIDO = Color(0xFFFF8A80)

fun colorDeBolsillo(bolsillo: Bolsillo): Color =
    PALETA[bolsillo.colorIndex.mod(PALETA.size)].color

/**
 * Los bolsillos del periodo: cuánto lleva gastado cada uno de su tope.
 *
 * Se navega por periodos hacia atrás para comparar contra lo que se gastó antes.
 */
@Composable
fun BolsillosScreen(
    estado: EstadoBolsillos,
    mensaje: String?,
    onVolver: () -> Unit,
    onMoverPeriodo: (Int) -> Unit,
    onPeriodoActual: () -> Unit,
    onCrear: (nombre: String, tope: Double, periodicidad: com.fime.data.db.entity.Periodicidad, diaInicio: Int, colorIndex: Int, categoriaIds: Set<Long>, mostrarEnReloj: Boolean, mostrarEnTile: Boolean, emoji: String) -> Unit,
    onGuardar: (Bolsillo, Set<Long>) -> Unit,
    onEliminar: (Bolsillo) -> Unit,
    onProbarReloj: () -> Unit,
    onOrganizar: () -> Unit = {},
    onMensajeMostrado: () -> Unit,
) {
    BackHandler(onBack = onVolver)

    var editando by remember { mutableStateOf<Bolsillo?>(null) }
    var creando by remember { mutableStateOf(false) }
    var abierto by remember { mutableStateOf<Long?>(null) }
    val avisos = remember { SnackbarHostState() }

    LaunchedEffect(mensaje) {
        mensaje ?: return@LaunchedEffect
        avisos.showSnackbar(mensaje)
        onMensajeMostrado()
    }

    // Surface y no un Box con fondo: es lo que fija el color del contenido. Sin él
    // el texto sale negro sobre negro.
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
      Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onVolver) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                }
                Text(
                    text = "Bolsillos",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { creando = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("  Nuevo")
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp),
            ) {
                if (estado.gastos.isNotEmpty()) {
                    item {
                        NavegadorDePeriodo(
                            etiqueta = estado.gastos.first().periodo.etiqueta(),
                            esActual = estado.atras == 0,
                            onAnterior = { onMoverPeriodo(-1) },
                            onSiguiente = { onMoverPeriodo(1) },
                            onActual = onPeriodoActual,
                        )
                    }
                }

                item {
                    OutlinedButton(onClick = onOrganizar, modifier = Modifier.fillMaxWidth()) {
                        Text("Organizar movimientos")
                    }
                }

                if (estado.cargado && estado.gastos.isEmpty()) {
                    item { SinBolsillos(onCrear = { creando = true }) }
                }

                items(estado.gastos, key = { it.bolsillo.id }) { gasto ->
                    TarjetaDeBolsillo(
                        gasto = gasto,
                        desplegado = abierto == gasto.bolsillo.id,
                        onClick = {
                            abierto = if (abierto == gasto.bolsillo.id) null else gasto.bolsillo.id
                        },
                        onEditar = { editando = gasto.bolsillo },
                    )
                }

                if (estado.gastos.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text(
                                text = "Un gasto cuenta en el bolsillo de su categoría: si cambias la " +
                                    "categoría de una compra, cambia también de bolsillo. No cuentan los " +
                                    "abonos, los avances ni el pago de tarjetas.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = onProbarReloj, modifier = Modifier.fillMaxWidth()) {
                                Text("Probar aviso en el reloj")
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = avisos,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        )
      }
    }

    if (creando) {
        EditarBolsilloSheet(
            bolsillo = null,
            categorias = estado.categorias,
            onCerrar = { creando = false },
            otrosEnReloj = estado.gastos.count { it.bolsillo.mostrarEnReloj },
            otrosEnTile = estado.gastos.count { it.bolsillo.mostrarEnTile },
            onGuardar = { nombre, tope, periodicidad, dia, color, categoriaIds, enReloj, enTile, emoji ->
                onCrear(nombre, tope, periodicidad, dia, color, categoriaIds, enReloj, enTile, emoji)
                creando = false
            },
            onEliminar = null,
        )
    }

    editando?.let { bolsillo ->
        EditarBolsilloSheet(
            bolsillo = bolsillo,
            categorias = estado.categorias,
            onCerrar = { editando = null },
            otrosEnReloj = estado.gastos.count { it.bolsillo.mostrarEnReloj && it.bolsillo.id != bolsillo.id },
            otrosEnTile = estado.gastos.count { it.bolsillo.mostrarEnTile && it.bolsillo.id != bolsillo.id },
            onGuardar = { nombre, tope, periodicidad, dia, color, categoriaIds, enReloj, enTile, emoji ->
                onGuardar(
                    bolsillo.copy(
                        nombre = nombre,
                        tope = tope,
                        periodicidad = periodicidad,
                        diaInicio = dia,
                        colorIndex = color,
                        mostrarEnReloj = enReloj,
                        mostrarEnTile = enTile,
                        emoji = emoji,
                    ),
                    categoriaIds,
                )
                editando = null
            },
            onEliminar = {
                onEliminar(bolsillo)
                editando = null
            },
        )
    }
}

@Composable
private fun NavegadorDePeriodo(
    etiqueta: String,
    esActual: Boolean,
    onAnterior: () -> Unit,
    onSiguiente: () -> Unit,
    onActual: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onAnterior) {
            Icon(Icons.Filled.ChevronLeft, contentDescription = "Periodo anterior")
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(etiqueta, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (!esActual) {
                TextButton(onClick = onActual) { Text("Volver al actual") }
            }
        }
        IconButton(onClick = onSiguiente, enabled = !esActual) {
            Icon(Icons.Filled.ChevronRight, contentDescription = "Periodo siguiente")
        }
    }
}

@Composable
private fun SinBolsillos(onCrear: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Aún no tienes bolsillos", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Un bolsillo es lo que te puedes gastar al mes en algo concreto: " +
                "mercado, salidas, transporte. Fime lo descuenta solo con cada compra.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        androidx.compose.material3.Button(
            onClick = onCrear,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = AcentoAccion,
                contentColor = SobreAcentoAccion,
            ),
        ) { Text("Crear mi primer bolsillo") }
    }
}

@Composable
private fun TarjetaDeBolsillo(
    gasto: GastoDeBolsillo,
    desplegado: Boolean,
    onClick: () -> Unit,
    onEditar: () -> Unit,
) {
    val color = colorDeBolsillo(gasto.bolsillo)
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = if (gasto.excedido) ROJO_EXCEDIDO else color,
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(gasto.bolsillo.emojiVisible, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "  ${gasto.bolsillo.nombre}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = gasto.bolsillo.periodicidad.etiqueta +
                        (if (gasto.bolsillo.mostrarEnReloj) " · ⌚" else "") +
                        (if (gasto.bolsillo.mostrarEnTile) " ▣" else ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = onEditar) {
                    Icon(Icons.Filled.Edit, contentDescription = "Editar ${gasto.bolsillo.nombre}")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = gasto.gastado.comoPesos(),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "de ${gasto.tope.comoPesos()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            BarraDeBolsillo(fraccion = gasto.fraccion, color = if (gasto.excedido) ROJO_EXCEDIDO else color)

            Text(
                text = if (gasto.excedido) {
                    "Te pasaste ${(-gasto.restante).comoPesos()}"
                } else {
                    "Quedan ${gasto.restante.comoPesos()}"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (gasto.excedido) ROJO_EXCEDIDO else MaterialTheme.colorScheme.onSurface,
            )

            if (desplegado) {
                HorizontalDivider()
                if (gasto.porCategoria.isEmpty()) {
                    Text(
                        text = "Nada gastado en este periodo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    gasto.porCategoria.forEach { (categoria, valor) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PuntoDeCategoria(colorDeCategoria(categoria), tamano = 8)
                            Text(
                                text = "  ${categoria.nombre}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(valor.comoPesos(), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BarraDeBolsillo(fraccion: Double, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraccion.toFloat().coerceIn(0f, 1f))
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(color),
        )
    }
}

/**
 * El resumen que se ve desde la pantalla principal, y que lleva a los bolsillos.
 *
 * Va **plegado** y al final de la pantalla: abierto y arriba, con cuatro barras,
 * empujaba la deuda —que es lo que se abre la app a mirar— hasta media pantalla.
 * Plegado dice lo que importa en una línea: cuánto se lleva gastado del total y
 * si algún bolsillo se pasó. Al tocarlo se abren las barras, y de ahí se entra a
 * la pantalla completa.
 */
@Composable
fun ResumenDeBolsillosCard(
    estado: EstadoBolsillos,
    onClick: () -> Unit,
) {
    var abierto by rememberSaveable { mutableStateOf(false) }
    val excedidos = estado.gastos.count { it.excedido }

    TarjetaBorde(modifier = Modifier.fillMaxWidth(), onClick = { abierto = !abierto }) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Bolsillos",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (estado.gastos.isNotEmpty()) {
                        Text(
                            text = buildString {
                                append("${estado.totalGastado.comoPesos()} de ${estado.totalTope.comoPesos()}")
                                when (excedidos) {
                                    0 -> Unit
                                    1 -> append(" · 1 se pasó")
                                    else -> append(" · $excedidos se pasaron")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (excedidos > 0) {
                                ROJO_EXCEDIDO
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                Icon(
                    imageVector = if (abierto) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (abierto) "Plegar" else "Desplegar",
                )
            }

            if (!abierto) return@Column

            if (estado.gastos.isEmpty()) {
                Text(
                    text = "Define cuánto te puedes gastar al mes en mercado, salidas o transporte.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                estado.gastos.forEach { gasto ->
                    val color = if (gasto.excedido) ROJO_EXCEDIDO else colorDeBolsillo(gasto.bolsillo)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row {
                            Text(
                                "${gasto.bolsillo.emojiVisible} ${gasto.bolsillo.nombre}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${gasto.gastado.comoPesos()} / ${gasto.tope.comoPesos()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BarraDeBolsillo(gasto.fraccion, color)
                    }
                }
            }

            TextButton(onClick = onClick, modifier = Modifier.align(Alignment.End)) {
                Text(if (estado.gastos.isEmpty()) "Crear bolsillos" else "Ver y editar")
                Icon(Icons.Filled.ChevronRight, contentDescription = null)
            }
        }
    }
}
