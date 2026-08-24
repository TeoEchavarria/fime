package com.fime.ui.cuentas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Categoria
import com.fime.domain.mensual.CuotaDelMes
import com.fime.domain.mensual.FlujoDeCuenta
import com.fime.domain.mensual.Distribucion
import com.fime.domain.mensual.MesDelPlan
import com.fime.domain.mensual.ProductoDelMes
import com.fime.domain.simulador.ClaseProducto
import com.fime.ui.TarjetaBorde
import com.fime.ui.categorias.ChipCategoria
import com.fime.ui.categorias.PuntoDeCategoria
import com.fime.ui.categorias.colorDeCategoria
import com.fime.ui.categorias.nombreDeCategoria
import com.fime.ui.comoPesos
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LOCALE_ES = Locale.forLanguageTag("es-CO")
private val FORMATO_MES = DateTimeFormatter.ofPattern("LLLL 'de' yyyy", LOCALE_ES)

/** "agosto de 2026", con mayúscula inicial. */
private fun YearMonth.comoTexto(): String =
    format(FORMATO_MES).replaceFirstChar { it.titlecase(LOCALE_ES) }

/**
 * Barra para moverse mes a mes.
 *
 * El mes en curso se nombra "Este mes" y no por su nombre: al abrir la app, lo
 * primero que hay que saber es si se está mirando lo de ahora o se navegó a otro
 * sitio, y un nombre de mes solo no lo dice.
 */
@Composable
fun NavegadorMes(
    mes: YearMonth,
    desplazamiento: Int,
    puedeRetroceder: Boolean,
    puedeAvanzar: Boolean,
    onMover: (Int) -> Unit,
    onHoy: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onMover(-1) }, enabled = puedeRetroceder) {
                Icon(Icons.Filled.ChevronLeft, contentDescription = "Mes anterior")
            }

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = mes.comoTexto(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = when {
                        desplazamiento == 0 -> "Este mes"
                        desplazamiento < 0 -> "Ya pasó"
                        else -> "Dentro de ${plural(desplazamiento)}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            IconButton(onClick = { onMover(1) }, enabled = puedeAvanzar) {
                Icon(Icons.Filled.ChevronRight, contentDescription = "Mes siguiente")
            }
        }

        if (desplazamiento != 0) {
            TextButton(
                onClick = onHoy,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("Volver a este mes") }
        }
    }
}

private fun plural(meses: Int) = if (meses == 1) "1 mes" else "$meses meses"

/**
 * Lo que hay que pagar en el mes, y de qué está hecho.
 *
 * Se dice siempre **de dónde sale la cifra**. En un mes ya facturado manda el
 * extracto, que es lo único que el banco certifica; en uno futuro es una
 * proyección y hay que decirlo, porque una estimación presentada como un hecho
 * es la forma más fácil de que alguien planee sobre algo que no existe.
 */
@Composable
fun ResumenDelMes(mes: MesDelPlan) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (mes.esPasado) "Ese mes tenías que pagar" else "Tienes que pagar",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = mes.total.comoPesos(),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = when {
                    mes.todoCertificado -> "El mínimo que exigen tus extractos"
                    mes.certificados > 0 -> "En parte de tus extractos, en parte proyectado"
                    else -> "Proyectado con tus cuotas y tasas"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!mes.hayAlgo) {
                Text(
                    text = "En este mes no hay nada por pagar según lo que la app conoce.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
                return@Column
            }

            HorizontalDivider(Modifier.padding(vertical = 10.dp))

            LineaDato("Baja tu deuda (capital)", mes.capital.comoPesos())
            LineaDato("Intereses", mes.interes.comoPesos())
            if (mes.cargosFijos > 0.005) {
                LineaDato("Manejo y seguros", mes.cargosFijos.comoPesos())
            }

            // Lo abonado es un hecho, no una proyección: aparece aunque el mes
            // sea futuro, porque se puede haber adelantado el pago.
            if (mes.pagado > 0.005) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                LineaDato("Ya abonaste", mes.pagado.comoPesos(), destacado = true)
                val falta = (mes.total - mes.pagado).coerceAtLeast(0.0)
                LineaDato(
                    etiqueta = if (falta > 0.005) "Te falta" else "Quedaste al día",
                    valor = if (falta > 0.005) falta.comoPesos() else "✓",
                    destacado = true,
                )
            }
        }
    }
}

/**
 * Un producto dentro del mes, desplegable hasta cada compra.
 *
 * El desglose interno es el punto de la pantalla: un "$1.163.102" no se puede
 * verificar contra nada ni decide nada, mientras que "la nevera va en la cuota
 * 5 de 36 y aporta $180.000" sí dice qué se está pagando y hasta cuándo.
 */
@Composable
fun ProductoDelMesCard(
    producto: ProductoDelMes,
    /** El color que el usuario le puso al producto, para que Mes y Global coincidan. */
    color: Color,
    categorias: List<Categoria>,
    expandido: Boolean,
    onExpandir: () -> Unit,
    onRecategorizarCompra: (CuotaDelMes) -> Unit,
    onAbrirBloque: (CuotaDelMes) -> Unit,
    /** El residuo del corte no es una cuota del modelo: son sus compras crudas. */
    onAbrirComprasDelCorte: (List<Long>) -> Unit,
    onAbrirDeuda: (CuotaDelMes) -> Unit,
    onCategorizarProducto: () -> Unit,
) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = color,
        onClick = onExpandir,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = producto.nombre,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = detalleDe(producto),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = producto.aPagar.comoPesos(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = color,
                    )
                    Icon(
                        imageVector = if (expandido) {
                            Icons.Filled.ExpandLess
                        } else {
                            Icons.Filled.ExpandMore
                        },
                        contentDescription = if (expandido) "Ocultar" else "Ver detalle",
                    )
                }
            }

            if (!expandido) return@Column

            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            // El crédito no se abre por compras: su cuota es una sola cosa, así
            // que lo accionable es decir a qué categoría pertenece.
            if (producto.clase == ClaseProducto.CREDITO) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Categoría", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onCategorizarProducto) {
                        ChipCategoria(categorias.firstOrNull { it.id == producto.categoriaId })
                    }
                }
            }

            producto.cuotas.forEach { cuota ->
                FilaCuota(
                    cuota = cuota,
                    categoria = categorias.firstOrNull { it.id == cuota.categoriaId },
                    // Solo se abre lo que nació de un movimiento real. Un bloque
                    // agregado —"compras a una cuota"— no es una compra concreta:
                    // no tiene plan que reconstruir ni etiqueta que corregir.
                    // Una compra concreta abre su plan de cuotas; un bloque
                    // agregado abre las compras que resume, que es lo único que
                    // se puede mirar dentro de él.
                    onDetalle = when {
                        cuota.movimientoId != null -> {
                            { onAbrirDeuda(cuota) }
                        }

                        cuota.componentes.isNotEmpty() -> {
                            { onAbrirBloque(cuota) }
                        }

                        else -> null
                    },
                    onCategoria = if (cuota.movimientoId != null) {
                        { onRecategorizarCompra(cuota) }
                    } else {
                        null
                    },
                )
            }

            if (producto.cargosFijos > 0.005) {
                FilaSimple(
                    titulo = "Manejo y seguros",
                    subtitulo = "no baja la deuda",
                    valor = producto.cargosFijos.comoPesos(),
                )
            }

            // La diferencia entre el mínimo del banco y las cuotas conocidas
            // tiene nombre: las compras a una cuota, que el corte cobra
            // completas. Sin decirlo, las filas no suman el total y parece un
            // error de la app en vez de cómo factura la tarjeta.
            val sinExplicar = producto.noExplicadoPorElDetalle
            if (sinExplicar > 0.005) {
                FilaFlujo(
                    titulo = "Compras a una cuota",
                    subtitulo = if (producto.comprasDelCorte.isEmpty()) {
                        "el corte las cobra completas"
                    } else {
                        "${producto.comprasDelCorte.size} compras · el corte las cobra completas"
                    },
                    valor = sinExplicar,
                    onClick = { onAbrirComprasDelCorte(producto.comprasDelCorte) }
                        .takeIf { producto.comprasDelCorte.isNotEmpty() },
                )
            }
        }
    }
}

private fun detalleDe(producto: ProductoDelMes): String = buildString {
    when (producto.clase) {
        ClaseProducto.TARJETA -> {
            val n = producto.cuotas.size
            append(if (n == 1) "1 deuda activa" else "$n deudas activas")
        }

        ClaseProducto.CREDITO -> append("Cuota del crédito")
    }
    if (producto.certificado != null) append(" · de tu extracto")
    if (producto.pagado > 0.005) append(" · abonaste ${producto.pagado.comoPesos()}")
}

/**
 * La cuenta de ahorros dentro del mes: con qué se cuenta y por dónde se movió.
 *
 * Va en la vista del mes y no solo en la global porque la pregunta que se hace
 * aquí es si la plata alcanza: ver "tienes que pagar $2.283.327" sin saber que
 * hay $772.098 en la cuenta deja la mitad de la respuesta.
 *
 * El saldo se rotula "hoy" a propósito. Es el saldo actual, no el del cierre del
 * mes que se esté mirando, y en un mes pasado decir lo contrario sería falso.
 */
@Composable
fun FlujoDeCuentaCard(
    flujo: FlujoDeCuenta,
    color: Color,
    onAbrirEntradas: () -> Unit,
    onAbrirSalidas: () -> Unit,
) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth(), color = color) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(flujo.nombre, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Tienes hoy",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = flujo.saldo.comoPesos(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = color,
                )
            }

            if (!flujo.hayMovimiento) {
                Text(
                    text = "En este mes no se movió nada en esta cuenta.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }

            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            FilaFlujo(
                titulo = "Entró este mes",
                subtitulo = etiquetaConteo(flujo.entradas.size),
                valor = flujo.totalEntradas,
                onClick = onAbrirEntradas.takeIf { flujo.entradas.isNotEmpty() },
            )
            FilaFlujo(
                titulo = "Salió este mes",
                subtitulo = etiquetaConteo(flujo.salidas.size),
                valor = -flujo.totalSalidas,
                onClick = onAbrirSalidas.takeIf { flujo.salidas.isNotEmpty() },
            )

            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            LineaDato(
                etiqueta = if (flujo.neto >= 0) "Ahorraste" else "Gastaste de más",
                valor = kotlin.math.abs(flujo.neto).comoPesos(),
            )
        }
    }
}

private fun etiquetaConteo(n: Int): String =
    if (n == 1) "1 movimiento · etiquétalo" else "$n movimientos · etiquétalos"

@Composable
private fun FilaFlujo(
    titulo: String,
    subtitulo: String,
    valor: Double,
    onClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titulo, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitulo,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = valor.comoPesos(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun FilaCuota(
    cuota: CuotaDelMes,
    categoria: Categoria?,
    onDetalle: (() -> Unit)?,
    onCategoria: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .then(if (onDetalle != null) Modifier.clickable(onClick = onDetalle) else Modifier)
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = cuota.descripcion,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
            Text(
                text = buildString {
                    if (cuota.numeroCuota != null && (cuota.cuotasTotales ?: 1) > 1) {
                        append("Cuota ${cuota.numeroCuota} de ${cuota.cuotasTotales}")
                    } else {
                        append("A una cuota")
                    }
                    if (cuota.interes > 0.005) {
                        append(" · ${cuota.interes.comoPesos()} de interés")
                    }
                    if (cuota.esUltima) append(" · última")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = cuota.total.comoPesos(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
            )
            if (onCategoria != null) {
                TextButton(
                    onClick = onCategoria,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 4.dp,
                        vertical = 0.dp,
                    ),
                ) { ChipCategoria(categoria) }
            } else {
                ChipCategoria(categoria)
            }
        }
    }
}

@Composable
private fun FilaSimple(titulo: String, subtitulo: String, valor: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(titulo, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitulo,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = valor,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * Cómo se reparte una cifra entre las categorías.
 *
 * La barra apilada va arriba porque la proporción se lee de un vistazo y las
 * cifras no. Debajo, cada categoría con su monto y su porcentaje, que es lo que
 * permite verificarla.
 */
@Composable
fun TarjetaDistribucion(
    titulo: String,
    nota: String,
    distribucion: Distribucion,
    categorias: List<Categoria>,
    onGestionar: () -> Unit,
) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = titulo,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onGestionar) { Text("Categorías") }
            }

            if (!distribucion.hayAlgo) {
                Text(
                    text = "Todavía no hay deuda que repartir.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }

            // El total propio del reparto, para que no se lea contra otra cifra
            // de la pantalla: dos totales sin nombre invitan a restarlos.
            Text(
                text = "Sobre ${distribucion.total.comoPesos()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )

            BarraApilada(distribucion, categorias)

            Text(
                text = nota,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            )

            distribucion.tajadas.forEach { tajada ->
                val categoria = categorias.firstOrNull { it.id == tajada.categoriaId }
                val porcentaje = (distribucion.fraccion(tajada) * 100).toInt()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PuntoDeCategoria(colorDeCategoria(categoria), tamano = 9)
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = nombreDeCategoria(categoria),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (tajada.costoFinanciero > 0.005) {
                            Text(
                                text = "incluye ${tajada.costoFinanciero.comoPesos()} " +
                                    "de intereses y cargos",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = tajada.monto.comoPesos(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "$porcentaje %",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BarraApilada(distribucion: Distribucion, categorias: List<Categoria>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp)),
    ) {
        distribucion.tajadas.forEach { tajada ->
            val categoria = categorias.firstOrNull { it.id == tajada.categoriaId }
            Box(
                Modifier
                    .weight(distribucion.fraccion(tajada).coerceAtLeast(0.001f))
                    .fillMaxWidth()
                    .height(10.dp)
                    .background(colorDeCategoria(categoria)),
            )
        }
    }
}

@Composable
private fun LineaDato(etiqueta: String, valor: String, destacado: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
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
}
