package com.fime.ui.cuentas

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.tieneNumero
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.Confianza
import com.fime.domain.simulador.Portafolio
import com.fime.ui.TarjetaBorde
import com.fime.ui.colorDe
import com.fime.ui.colorDeInstrumento
import com.fime.ui.comoPesos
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
) {
    // Los movimientos arrancan ocultos: el dato que importa al abrir la app es
    // cuánto se debe, no el detalle de cada compra.
    var mostrarMovimientos by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        if (!tienePermiso) {
            item { TarjetaPermiso(onPedirPermiso) }
        }

        item { ResumenGeneral(estado.resumen) }

        if (estado.sinReconocer > 0) {
            item { AvisoNoReconocidos(estado.sinReconocer) }
        }

        if (estado.tarjetas.isNotEmpty()) {
            item { Encabezado("Tarjetas de crédito") }
            items(estado.tarjetas, key = { "t${it.instrumento.id}" }) { DeudaCard(it, onAbrirDetalle) }
        }

        if (estado.creditos.isNotEmpty()) {
            item { Encabezado("Créditos") }
            items(estado.creditos, key = { "cr${it.instrumento.id}" }) { DeudaCard(it, onAbrirDetalle) }
        }

        if (estado.cuentas.isNotEmpty()) {
            item { Encabezado("Cuentas") }
            items(estado.cuentas, key = { "c${it.instrumento.id}" }) { CuentaCard(it, onAbrirDetalle) }
        }

        item {
            BotonMovimientos(
                cantidad = estado.movimientos.size,
                expandido = mostrarMovimientos,
                onClick = { mostrarMovimientos = !mostrarMovimientos },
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
 * El panel principal: todo lo que se debe, en cuánto tiempo se sale de ello y
 * cuánto cuesta en intereses.
 *
 * Cada escenario dice **bajo qué supuesto vale y con qué monto**. Antes había un
 * solo "pagas al mes / quedas libre en" cuyo monto era el mínimo de este corte
 * pero cuyo plazo era el de sostener ese monto fijo: dos cosas distintas en una
 * línea. Y el monto no descontaba lo ya abonado, así que una tarjeta pagada
 * seguía pidiendo su cuota entera.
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

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

            // Lo pendiente del corte vigente, no la cuota íntegra del extracto:
            // si ya se abonó, aquí no debe quedar nada.
            if (resumen.faltaDeEsteCorte > 0.005) {
                Dato(
                    etiqueta = "Te falta de este corte",
                    valor = resumen.faltaDeEsteCorte.comoPesos(),
                    destacado = true,
                )
            } else {
                Dato(
                    etiqueta = "De este corte",
                    valor = "ya está al día",
                    destacado = true,
                )
            }

            Dato(
                etiqueta = "El próximo mes pagarás",
                valor = resumen.pagoDelProximoMes.comoPesos(),
                nota = "cuotas de tus compras, intereses, seguros y manejo",
            )

            Escenario("Si pagas cada mes lo que te exijan")
            Dato("Quedas libre en", tiempo(resumen.mesesPagandoLoExigido))
            Dato("Intereses que faltan", resumen.base.interesTotalRemanente.comoPesos())
            Dato("Terminarás pagando", resumen.totalPagandoLoExigido.comoPesos())

            if (resumen.mesesGanados > 0) {
                Escenario("Si sostienes ${resumen.pagoDelProximoMes.comoPesos()} cada mes")
                Dato("Quedas libre en", tiempo(resumen.mesesSosteniendo))
                Dato(
                    etiqueta = "Intereses que faltan",
                    valor = resumen.sosteniendo.interesTotalRemanente.comoPesos(),
                )
                Dato(
                    etiqueta = "Terminarás pagando",
                    valor = resumen.totalSosteniendo.comoPesos(),
                    destacado = true,
                )
                Text(
                    text = "Lo que te exigen baja solo cuando tus compras se acaban. " +
                        "Seguir girando la misma cifra te adelanta " +
                        tiempo(resumen.mesesGanados) + " y te ahorra " +
                        resumen.interesAhorrado.comoPesos() + " de intereses.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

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

private fun tiempo(meses: Int): String {
    val anios = meses / 12
    val sueltos = meses % 12
    return when {
        meses <= 0 -> "—"
        anios == 0 -> if (sueltos == 1) "1 mes" else "$sueltos meses"
        sueltos == 0 -> if (anios == 1) "1 año" else "$anios años"
        anios == 1 -> "1 año y $sueltos meses"
        else -> "$anios años y $sueltos meses"
    }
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
private fun DeudaCard(item: InstrumentoConSaldo, onAbrir: (InstrumentoConSaldo) -> Unit) {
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
