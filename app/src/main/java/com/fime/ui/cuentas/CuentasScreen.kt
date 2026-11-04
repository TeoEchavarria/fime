package com.fime.ui.cuentas

import com.fime.BuildConfig
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.tieneNumero
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.Confianza
import com.fime.domain.simulador.ClaseProducto
import com.fime.domain.simulador.Portafolio
import com.fime.ui.ChipElegible
import com.fime.ui.TarjetaBorde
import com.fime.ui.categorias.ObjetoACategorizar
import com.fime.ui.colorDe
import com.fime.ui.colorDeInstrumento
import com.fime.ui.comoPesos
import com.fime.ui.comoPesosCorto
import com.fime.ui.mesesComoTexto
import com.fime.ui.pagos.RegistrarPagoSheet
import com.fime.ui.simulador.ResumenDeIntereses
import com.fime.ui.theme.BordeNeutro
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val FORMATO_FECHA = DateTimeFormatter.ofPattern("dd MMM, HH:mm")

@Composable
fun CuentasScreen(
    estado: EstadoCuentas,
    tienePermiso: Boolean,
    onPedirPermiso: () -> Unit,
    onAbrirDetalle: (InstrumentoConSaldo) -> Unit,
    onVista: (Vista) -> Unit = {},
    onMoverMes: (Int) -> Unit = {},
    onMesActual: () -> Unit = {},
    onRecategorizar: (ObjetoACategorizar) -> Unit = {},
    onAbrirBloque: (List<Long>) -> Unit = {},
    onAbrirFlujo: (titulo: String, ids: List<Long>) -> Unit = { _, _ -> },
    onAbrirDeuda: (obligacionId: Long) -> Unit = {},
    onGestionarCategorias: () -> Unit = {},
    onRegistrarPago: (destino: Instrumento, valor: Double, origen: Instrumento?) -> Unit =
        { _, _, _ -> },
    /** Mete o saca un producto de la cuenta del plazo en la vista global. */
    onAlternarEnPlazo: (instrumentoId: Long) -> Unit = {},
    /** Cuenta para el plazo solo esos productos. */
    onContarSoloEnPlazo: (ids: Set<Long>) -> Unit = {},
    /**
     * Lo que va al final de todo: el resumen de bolsillos, plegado. Arriba
     * empujaba hacia abajo lo que se abre la app a mirar, que es la deuda.
     */
    pie: @Composable () -> Unit = {},
) {
    // Los movimientos arrancan ocultos: el dato que importa al abrir la app es
    // cuánto se debe, no el detalle de cada compra.
    var mostrarMovimientos by remember { mutableStateOf(false) }

    // Qué producto está desplegado dentro del mes. Solo uno a la vez: con todos
    // abiertos la pantalla vuelve a ser una lista de cifras sin jerarquía.
    var abierto by remember { mutableStateOf<Long?>(null) }

    // La tarjeta o crédito cuyo pago del mes se está registrando. Se sube aquí
    // —fuera del LazyColumn— para que el sheet no muera al reciclar la fila.
    var pagando by remember { mutableStateOf<InstrumentoConSaldo?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        // El banner solo tiene sentido cuando el build realmente captura SMS: en
        // los sabores sin captura (play, demo) el botón "Dar permiso" no haría
        // nada, así que se oculta y no ensucia la vitrina.
        if (!tienePermiso && BuildConfig.SMS_HABILITADO) {
            item { TarjetaPermiso(onPedirPermiso) }
        }

        item { SelectorVista(estado.vista, onVista) }

        if (estado.sinReconocer > 0) {
            item { AvisoNoReconocidos(estado.sinReconocer) }
        }

        when (estado.vista) {
            Vista.MES -> vistaMensual(
                estado = estado,
                abierto = abierto,
                onAbrir = { abierto = if (abierto == it) null else it },
                onMoverMes = onMoverMes,
                onMesActual = onMesActual,
                onRecategorizar = onRecategorizar,
                onAbrirBloque = onAbrirBloque,
                onAbrirFlujo = onAbrirFlujo,
                onAbrirDeuda = onAbrirDeuda,
                onGestionarCategorias = onGestionarCategorias,
            )

            Vista.GLOBAL -> vistaGlobal(
                estado = estado,
                tienePermiso = tienePermiso,
                mostrarMovimientos = mostrarMovimientos,
                onAlternarMovimientos = { mostrarMovimientos = !mostrarMovimientos },
                onAbrirDetalle = onAbrirDetalle,
                onPagar = { pagando = it },
                onGestionarCategorias = onGestionarCategorias,
                onAlternarEnPlazo = onAlternarEnPlazo,
                onContarSoloEnPlazo = onContarSoloEnPlazo,
            )
        }

        item(key = "pie") { pie() }
    }

    // El pago del mes: cuánto (mínimo/cuota u otro monto) y de qué cuenta sale.
    // Es el mismo sheet del detalle, para que registrar el pago no obligue a
    // entrar al producto.
    pagando?.let { item ->
        RegistrarPagoSheet(
            destino = item.instrumento,
            cuotaDelPeriodo = item.cuotaDelPeriodo,
            cuentas = estado.cuentas.map { it.instrumento },
            onCerrar = { pagando = null },
            onRegistrar = { valor, origen ->
                onRegistrarPago(item.instrumento, valor, origen)
                pagando = null
            },
        )
    }
}

/** Lo que hay que pagar en un mes concreto, abierto producto por producto. */
private fun LazyListScope.vistaMensual(
    estado: EstadoCuentas,
    abierto: Long?,
    onAbrir: (Long) -> Unit,
    onMoverMes: (Int) -> Unit,
    onMesActual: () -> Unit,
    onRecategorizar: (ObjetoACategorizar) -> Unit,
    onAbrirBloque: (List<Long>) -> Unit,
    onAbrirFlujo: (titulo: String, ids: List<Long>) -> Unit,
    onAbrirDeuda: (obligacionId: Long) -> Unit,
    onGestionarCategorias: () -> Unit,
) {
    val mes = estado.mes ?: return

    item {
        NavegadorMes(
            mes = mes.mes,
            desplazamiento = mes.desplazamiento,
            puedeRetroceder = estado.puedeRetroceder,
            puedeAvanzar = estado.puedeAvanzar,
            onMover = onMoverMes,
            onHoy = onMesActual,
        )
    }

    item { ResumenDelMes(mes) }

    items(estado.flujoDeCuentas, key = { "c${it.instrumentoId}" }) { flujo ->
        FlujoDeCuentaCard(
            flujo = flujo,
            color = estado.colorDe(flujo.instrumentoId),
            onAbrirEntradas = { onAbrirFlujo("Entró en ${flujo.nombre}", flujo.entradas) },
            onAbrirSalidas = { onAbrirFlujo("Salió de ${flujo.nombre}", flujo.salidas) },
        )
    }

    if (mes.hayAlgo) {
        item { Encabezado("Cómo se llega a ese monto") }

        items(mes.productos, key = { "m${it.instrumentoId}" }) { producto ->
            ProductoDelMesCard(
                producto = producto,
                color = estado.colorDe(producto.instrumentoId),
                categorias = estado.categorias,
                expandido = abierto == producto.instrumentoId,
                onExpandir = { onAbrir(producto.instrumentoId) },
                onRecategorizarCompra = { cuota ->
                    val id = cuota.movimientoId ?: return@ProductoDelMesCard
                    onRecategorizar(
                        ObjetoACategorizar.Compra(
                            movimientoId = id,
                            comercio = cuota.comercio ?: cuota.descripcion,
                            categoriaActual = cuota.categoriaId,
                        )
                    )
                },
                onAbrirBloque = { cuota -> onAbrirBloque(cuota.componentes) },
                onAbrirComprasDelCorte = onAbrirBloque,
                onAbrirDeuda = { cuota -> onAbrirDeuda(cuota.obligacionId) },
                onCategorizarProducto = {
                    onRecategorizar(
                        ObjetoACategorizar.Producto(
                            instrumentoId = producto.instrumentoId,
                            nombre = producto.nombre,
                            categoriaActual = producto.categoriaId,
                        )
                    )
                },
            )
        }
    }

    item {
        TarjetaDistribucion(
            titulo = "En qué se te va este mes",
            nota = "Los intereses de cada compra van con ella: diferir el mercado " +
                "sigue siendo costo del mercado.",
            distribucion = estado.distribucionDelMes,
            categorias = estado.categorias,
            onGestionar = onGestionarCategorias,
        )
    }
}

/** Toda la deuda de golpe: cuánto es, cuánto tarda y cuánto cuesta. */
private fun LazyListScope.vistaGlobal(
    estado: EstadoCuentas,
    tienePermiso: Boolean,
    mostrarMovimientos: Boolean,
    onAlternarMovimientos: () -> Unit,
    onAbrirDetalle: (InstrumentoConSaldo) -> Unit,
    onPagar: (InstrumentoConSaldo) -> Unit,
    onGestionarCategorias: () -> Unit,
    onAlternarEnPlazo: (Long) -> Unit,
    onContarSoloEnPlazo: (Set<Long>) -> Unit,
) {
    item { ResumenGeneral(estado.resumen) }

    if (estado.resumen.hayDeudas) {
        item {
            PlazoPorDeudas(
                estado = estado,
                onAlternar = onAlternarEnPlazo,
                onContarSolo = onContarSoloEnPlazo,
            )
        }
    }

    item {
        TarjetaDistribucion(
            titulo = "Cómo está repartida toda tu deuda",
            nota = "Incluye los intereses que faltan por causarse hasta terminar " +
                "de pagar cada deuda.",
            distribucion = estado.distribucionGlobal,
            categorias = estado.categorias,
            onGestionar = onGestionarCategorias,
        )
    }

    if (estado.tarjetas.isNotEmpty()) {
        item { Encabezado("Tarjetas de crédito") }
        items(estado.tarjetas, key = { "t${it.instrumento.id}" }) {
            DeudaCard(it, onAbrirDetalle, onPagar)
        }
    }

    if (estado.creditos.isNotEmpty()) {
        item { Encabezado("Créditos") }
        items(estado.creditos, key = { "cr${it.instrumento.id}" }) {
            DeudaCard(it, onAbrirDetalle, onPagar)
        }
    }

    if (estado.cuentas.isNotEmpty()) {
        item { Encabezado("Cuentas") }
        items(estado.cuentas, key = { "c${it.instrumento.id}" }) { CuentaCard(it, onAbrirDetalle) }
    }

    item {
        BotonMovimientos(
            cantidad = estado.movimientos.size,
            expandido = mostrarMovimientos,
            onClick = onAlternarMovimientos,
        )
    }

    if (mostrarMovimientos) {
        if (estado.movimientos.isEmpty()) {
            item { SinMovimientos(tienePermiso) }
        } else {
            items(estado.movimientos, key = { it.id }) { movimiento ->
                FilaMovimiento(
                    movimiento = movimiento,
                    color = estado.colorDe(movimiento.instrumentoId),
                    alias = estado.aliasDe(movimiento.instrumentoId),
                )
            }
        }
    }
}

/**
 * Las dos maneras de mirar la misma deuda.
 *
 * Arranca en **Mes** porque es la pregunta que se hace a diario —cuánto sale
 * este mes— mientras que el total es una cifra que casi nunca cambia de un día
 * para otro y sirve para decidir, no para operar.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SelectorVista(actual: Vista, onVista: (Vista) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        Vista.entries.forEachIndexed { indice, vista ->
            SegmentedButton(
                selected = vista == actual,
                onClick = { onVista(vista) },
                shape = SegmentedButtonDefaults.itemShape(indice, Vista.entries.size),
            ) { Text(vista.etiqueta) }
        }
    }
}

private fun EstadoCuentas.aliasDe(instrumentoId: Long): String? =
    instrumentos.firstOrNull { it.instrumento.id == instrumentoId }?.instrumento?.alias

/** Color del producto al que pertenece un movimiento. */
private fun EstadoCuentas.colorDe(instrumentoId: Long) =
    instrumentos.firstOrNull { it.instrumento.id == instrumentoId }
        ?.instrumento
        ?.let { colorDe(it) }
        ?: colorDeInstrumento(instrumentoId)

/**
 * El panel principal: todo lo que se debe, separado por tipo de producto.
 *
 * El total solo no sirve: un crédito de veinte millones tapa los seis que van en
 * tarjetas, y son las tarjetas las que se mueven mes a mes. Por eso, debajo del
 * total va cuánto es de tarjetas y cuánto de créditos.
 *
 * El plazo y los intereses van aparte, en [PlazoPorDeudas], porque dependen de
 * qué deudas se cuenten.
 */
@Composable
private fun ResumenGeneral(resumen: Portafolio) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Debes en total", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = resumen.deudaTotal.comoPesos(),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )

            if (!resumen.hayDeudas) {
                Text(
                    text = "Importa un extracto para ver cuánto debes, en cuánto tiempo " +
                        "lo pagas y cuántos intereses te cuesta.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                return@Column
            }

            ClaseProducto.entries
                .filter { resumen.desglose.tiene(it) }
                .forEach { clase ->
                    Dato(
                        etiqueta = "En ${clase.plural.lowercase()}",
                        valor = resumen.deudaEn(clase).comoPesos(),
                        destacado = true,
                    )
                }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

            // Lo pendiente del corte vigente, no la cuota íntegra del extracto:
            // si ya se abonó, aquí no debe quedar nada.
            if (resumen.faltaDeEsteCorte > 0.005) {
                Dato(
                    etiqueta = "Te falta de este corte",
                    valor = resumen.faltaDeEsteCorte.comoPesos(),
                )
            } else {
                Dato(etiqueta = "De este corte", valor = "ya está al día")
            }

            Dato(
                etiqueta = "El próximo mes pagarás",
                valor = resumen.pagoDelProximoMes.comoPesos(),
                nota = "cuotas de tus compras, intereses, seguros y manejo",
            )

            Dato("Intereses ya pagados", resumen.interesesPagados.comoPesos())

            // Una proyección que se apoya en un supuesto tiene que decirlo: si no,
            // la cifra se lee como si el extracto la respaldara.
            resumen.avisos.forEach { aviso ->
                Text(
                    text = "⚠ $aviso",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/**
 * En cuánto se sale de **las deudas que el usuario elija**.
 *
 * Con todo junto, el plazo es el del crédito —diez años— y no dice nada de las
 * tarjetas, que se pagan en tres. Cada producto es un chip: se apagan los que no
 * se quieren contar y el plazo, los intereses y el resumen se recalculan con el
 * mismo motor que el total.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlazoPorDeudas(
    estado: EstadoCuentas,
    onAlternar: (Long) -> Unit,
    onContarSolo: (Set<Long>) -> Unit,
) {
    val resumen = estado.resumen
    val seleccion = estado.seleccion
    val saldoDe = resumen.desglose.lineas.associate { it.instrumentoId to it.saldo }
    val porClase = resumen.productos.groupBy { it.clase }

    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "¿En cuánto sales de…?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Toca una deuda para sacarla o meterla en la cuenta.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                resumen.productos.forEach { producto ->
                    val id = producto.instrumentoId
                    ChipElegible(
                        elegido = id !in estado.excluidosDelPlazo,
                        onClick = { onAlternar(id) },
                        texto = producto.nombre + " · " + (saldoDe[id] ?: 0.0).comoPesosCorto(),
                        color = estado.colorDe(id),
                        punto = estado.colorDe(id),
                    )
                }
            }

            // Atajos para las dos preguntas que más se hacen. Solo tienen
            // sentido si hay de las dos clases.
            if (porClase.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    porClase.forEach { (clase, productos) ->
                        TextButton(
                            onClick = { onContarSolo(productos.map { it.instrumentoId }.toSet()) },
                        ) { Text("Solo ${clase.plural.lowercase()}") }
                    }
                    TextButton(
                        onClick = {
                            onContarSolo(resumen.productos.map { it.instrumentoId }.toSet())
                        },
                    ) { Text("Todas") }
                }
            }

            if (!seleccion.hayDeudas) {
                Text(
                    text = "Elige al menos una deuda.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                return@Column
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            Dato("Debes en estas", seleccion.deudaTotal.comoPesos(), destacado = true)

            Escenario("Si pagas cada mes lo que te exijan")
            Dato("Quedas libre en", mesesComoTexto(seleccion.mesesPagandoLoExigido))
            Dato("Intereses que faltan", seleccion.base.interesTotalRemanente.comoPesos())

            if (seleccion.mesesGanados > 0) {
                Escenario("Si sostienes ${seleccion.pagoDelProximoMes.comoPesos()} cada mes")
                Dato("Quedas libre en", mesesComoTexto(seleccion.mesesSosteniendo))
                Dato(
                    etiqueta = "Intereses que faltan",
                    valor = seleccion.sosteniendo.interesTotalRemanente.comoPesos(),
                )
                Text(
                    text = "Lo que te exigen baja solo cuando tus compras se acaban. " +
                        "Seguir girando la misma cifra te adelanta " +
                        mesesComoTexto(seleccion.mesesGanados) + " y te ahorra " +
                        seleccion.interesAhorrado.comoPesos() + " de intereses.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            ResumenDeIntereses(seleccion.base)
        }
    }
}

/** Encabeza un escenario, para que ningún dato quede sin decir bajo qué supuesto vale. */
@Composable
private fun Escenario(titulo: String) {
    Text(
        text = titulo,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
    )
}

@Composable
private fun BotonMovimientos(cantidad: Int, expandido: Boolean, onClick: () -> Unit) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (cantidad > 0) "Ver movimientos ($cantidad)" else "Ver movimientos",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Icon(
                imageVector = if (expandido) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expandido) "Ocultar" else "Mostrar",
            )
        }
    }
}

@Composable
private fun DeudaCard(
    item: InstrumentoConSaldo,
    onAbrir: (InstrumentoConSaldo) -> Unit,
    onPagar: (InstrumentoConSaldo) -> Unit,
) {
    val color = colorDe(item.instrumento)

    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = color,
        onClick = { onAbrir(item) },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = item.instrumento.alias,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (item.instrumento.tieneNumero) {
                        Text(
                            text = "•••• ${item.instrumento.last4}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Debes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = item.deuda.comoPesos(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = color,
                    )
                }
            }

            item.usoDelCupo?.let { uso ->
                LinearProgressIndicator(
                    progress = { uso },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = color,
                )
                Text(
                    text = "${(uso * 100).toInt()} % de ${(item.instrumento.cupoTotal ?: 0.0).comoPesos()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (item.esCredito) {
                item.instrumento.valorInicial?.let {
                    Text(
                        text = "Desembolsado: ${it.comoPesos()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Una cifra sin respaldo no puede presentarse como si lo tuviera: un
            // "$0" limpio se lee como "no debes nada" cuando en realidad falta
            // el extracto.
            item.derivado.advertencias.firstOrNull()?.let { aviso ->
                Text(
                    text = "⚠ $aviso",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (item.derivado.advertencias.isEmpty() &&
                item.derivado.confianza == Confianza.STALE &&
                item.derivado.hayAncla
            ) {
                Text(
                    text = "⚠ Cifra del último corte, no de hoy",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // Registrar el pago del mes sin entrar al detalle: el sheet decide
            // cuánto (mínimo/cuota u otro monto) y de qué cuenta sale, que casi
            // siempre es la de ahorros.
            FilledTonalButton(
                onClick = { onPagar(item) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            ) {
                Text("Ya pagué este mes")
            }
        }
    }
}

@Composable
private fun CuentaCard(item: InstrumentoConSaldo, onAbrir: (InstrumentoConSaldo) -> Unit) {
    val color = colorDe(item.instrumento)

    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = color,
        onClick = { onAbrir(item) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = item.instrumento.alias,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (item.instrumento.tieneNumero) {
                    Text(
                        text = "•••• ${item.instrumento.last4}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = item.deuda.comoPesos(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = color,
                )
                // Se dice de dónde sale la cifra: el saldo real solo lo da el
                // extracto, porque los SMS únicamente informan movimientos.
                Text(
                    text = when (item.origen) {
                        InstrumentoConSaldo.Origen.EXTRACTO -> "saldo de tu último extracto"
                        InstrumentoConSaldo.Origen.MOVIMIENTOS -> "neto de movimientos leídos"
                        InstrumentoConSaldo.Origen.SIN_DATOS -> "sin datos todavía"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FilaMovimiento(movimiento: Movimiento, color: Color, alias: String?) {
    val esCargo = movimiento.tipo.signo > 0

    TarjetaBorde(modifier = Modifier.fillMaxWidth(), color = color.copy(alpha = 0.45f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Franja de color: identifica de un vistazo a qué producto pertenece.
            Box(
                Modifier
                    .width(5.dp)
                    .height(64.dp)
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
                        maxLines = 1,
                    )
                    Text(
                        text = buildString {
                            append(etiqueta(movimiento.tipo))
                            alias?.let { append(" · $it") }
                            movimiento.cuotaTotal?.takeIf { it > 1 }?.let { total ->
                                append(" · cuota ${movimiento.cuotaActual}/$total")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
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
                    text = (if (esCargo) "+" else "−") + movimiento.valor.comoPesos(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (esCargo) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

@Composable
private fun Dato(
    etiqueta: String,
    valor: String,
    nota: String? = null,
    destacado: Boolean = false,
) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = etiqueta,
                style = if (destacado) {
                    MaterialTheme.typography.titleSmall
                } else {
                    MaterialTheme.typography.bodyMedium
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
        nota?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Encabezado(texto: String) {
    Text(
        text = texto,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun TarjetaPermiso(onPedirPermiso: () -> Unit) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.error,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Falta el permiso de SMS",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Fime lee los mensajes del banco para registrar tus movimientos. " +
                    "Todo queda en este teléfono: la app no tiene acceso a internet.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onPedirPermiso) { Text("Dar permiso") }
        }
    }
}

@Composable
private fun AvisoNoReconocidos(cantidad: Int) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth(), color = BordeNeutro) {
        Text(
            text = if (cantidad == 1) {
                "1 mensaje del banco no se pudo interpretar"
            } else {
                "$cantidad mensajes del banco no se pudieron interpretar"
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun SinMovimientos(tienePermiso: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Todavía no hay movimientos", style = MaterialTheme.typography.titleSmall)
        Text(
            text = if (tienePermiso) {
                "Aparecerán cuando llegue un SMS del banco"
            } else {
                "Da el permiso de SMS para empezar"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
