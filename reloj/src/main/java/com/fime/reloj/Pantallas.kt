package com.fime.reloj

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import com.fime.protocolo.BolsilloDto
import com.fime.protocolo.ResumenDto

private val ROJO = Color(0xFFFF6B6B)

@Composable
fun TemaFime(contenido: @Composable () -> Unit) {
    MaterialTheme(content = contenido)
}

/** Lo que lleva un bolsillo en el periodo [atras], como fracción de su tope. */
private fun BolsilloDto.gastado(atras: Int): Double = periodos.getOrNull(atras)?.gastado ?: 0.0

private fun BolsilloDto.fraccion(atras: Int): Double =
    if (tope > 0) gastado(atras) / tope else if (gastado(atras) > 0) 1.0 else 0.0

private fun BolsilloDto.colorVisible(atras: Int): Color =
    if (fraccion(atras) > 1.0) ROJO else Color(color)

// ---------------------------------------------------------------------------------
// Resumen: los bolsillos del periodo, en texto
// ---------------------------------------------------------------------------------

/**
 * Pantalla principal: el periodo, el total y una fila por bolsillo con su emoji,
 * su nombre y lo gastado de su tope. Tocar una fila abre su arco a pantalla completa.
 */
@Composable
fun PantallaResumen(
    resumen: ResumenDto?,
    cargado: Boolean,
    atras: Int,
    onAtras: (Int) -> Unit,
    onAbrir: (Long) -> Unit,
) {
    val desplazamiento = rememberScrollState()
    val bolsillos = resumen?.bolsillos.orEmpty()

    Scaffold(positionIndicator = { PositionIndicator(scrollState = desplazamiento) }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(desplazamiento),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (bolsillos.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Mensaje(
                        when {
                            resumen == null && !cargado -> "Cargando…"
                            resumen == null -> "Abre Fime en el teléfono para sincronizar los bolsillos."
                            else -> "Aún no tienes bolsillos. Créalos desde Fime en el teléfono."
                        }
                    )
                }
                return@Column
            }

            // La esfera es redonda: se deja aire arriba para que el mes no quede en la curva.
            Box(Modifier.height(34.dp))

            SelectorDePeriodo(
                etiqueta = bolsillos.first().periodos.getOrNull(atras)?.etiqueta.orEmpty(),
                puedeIrAtras = atras < bolsillos.first().periodos.lastIndex,
                puedeIrAdelante = atras > 0,
                onAtras = onAtras,
                modifier = Modifier.padding(horizontal = 14.dp),
            )

            val gastado = bolsillos.sumOf { it.gastado(atras) }
            val tope = bolsillos.sumOf { it.tope }
            Text(
                "${gastado.comoPesos()} de ${tope.comoPesos()}",
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )

            bolsillos.forEach { bolsillo ->
                FilaDeBolsillo(bolsillo, atras, onClick = { onAbrir(bolsillo.id) })
            }
            Box(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun FilaDeBolsillo(bolsillo: BolsilloDto, atras: Int, onClick: () -> Unit) {
    val color = bolsillo.colorVisible(atras)
    Chip(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(0.92f).padding(bottom = 4.dp),
        colors = ChipDefaults.secondaryChipColors(),
        icon = { Text(bolsillo.emoji, fontSize = 18.sp) },
        label = { Text(bolsillo.nombre, maxLines = 1) },
        secondaryLabel = {
            Text(
                "${bolsillo.gastado(atras).comoPesos()} / ${bolsillo.tope.comoPesos()}",
                maxLines = 1,
                color = if (bolsillo.fraccion(atras) > 1.0) ROJO else MaterialTheme.colors.onSurfaceVariant,
            )
        },
    )
}

// ---------------------------------------------------------------------------------
// Detalle: un arco grande, como en Samsung Health
// ---------------------------------------------------------------------------------

/** Un bolsillo a pantalla completa: solo el arco y sus cifras, sin desplazamiento. */
@Composable
fun PantallaDetalle(
    bolsillo: BolsilloDto?,
    atras: Int,
    onAtras: (Int) -> Unit,
) {
    Scaffold {
        if (bolsillo == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Mensaje("Este bolsillo ya no existe.") }
            return@Scaffold
        }

        val periodo = bolsillo.periodos.getOrNull(atras) ?: bolsillo.periodos.first()
        val color = bolsillo.colorVisible(atras)
        val restante = bolsillo.tope - periodo.gastado

        // La pantalla ES el círculo: sin lista ni desplazamiento debajo.
        Box(
            modifier = Modifier
                .fillMaxSize()
                // El fondo tiñe la pantalla del color del bolsillo, como en la foto.
                .background(
                    Brush.radialGradient(
                        0f to color.copy(alpha = 0.38f),
                        1f to Color.Black,
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val g = 15.dp.toPx()
                val inset = 5.dp.toPx() + g / 2
                val tamano = Size(size.width - 2 * inset, size.height - 2 * inset)
                val origen = Offset(inset, inset)
                // 270° que se abren por abajo: de las 7:30 a las 4:30.
                drawArc(
                    color = color.copy(alpha = 0.32f),
                    startAngle = 135f, sweepAngle = 270f, useCenter = false,
                    topLeft = origen, size = tamano,
                    style = Stroke(width = g, cap = StrokeCap.Round),
                )
                drawArc(
                    color = color,
                    startAngle = 135f,
                    sweepAngle = (bolsillo.fraccion(atras).coerceIn(0.0, 1.0) * 270).toFloat().coerceAtLeast(1f),
                    useCenter = false,
                    topLeft = origen, size = tamano,
                    style = Stroke(width = g, cap = StrokeCap.Round),
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "${bolsillo.emoji} ${bolsillo.nombre}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                )
                SelectorDePeriodo(
                    etiqueta = periodo.etiqueta,
                    puedeIrAtras = atras < bolsillo.periodos.lastIndex,
                    puedeIrAdelante = atras > 0,
                    onAtras = onAtras,
                    compacto = true,
                    modifier = Modifier.padding(horizontal = 34.dp),
                )
                Text(
                    periodo.gastado.comoPesos(),
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                )
                Text(
                    "de ${bolsillo.tope.comoPesos()}",
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                )
                Text(
                    if (restante >= 0) "quedan ${restante.comoPesosCortos()}"
                    else "te pasaste ${(-restante).comoPesosCortos()}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = color,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

    }
}

// ---------------------------------------------------------------------------------
// Piezas comunes
// ---------------------------------------------------------------------------------

@Composable
private fun SelectorDePeriodo(
    etiqueta: String,
    puedeIrAtras: Boolean,
    puedeIrAdelante: Boolean,
    onAtras: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compacto: Boolean = false,
) {
    val tamano = if (compacto) 12.sp else 13.sp
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Flecha("‹", puedeIrAtras) { onAtras(1) }
        Text(
            etiqueta,
            fontSize = tamano,
            textAlign = TextAlign.Center,
            maxLines = 1,
            color = if (compacto) Color.White.copy(alpha = 0.85f) else MaterialTheme.colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        Flecha("›", puedeIrAdelante) { onAtras(-1) }
    }
}

/** Una flecha con zona táctil holgada: en una muñeca el dedo es más grande que el glifo. */
@Composable
private fun Flecha(glifo: String, activa: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .alpha(if (activa) 1f else 0.25f)
            .clip(CircleShape)
            .clickable(enabled = activa, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(glifo, fontSize = 22.sp, color = Color.White) }
}

@Composable
private fun Mensaje(texto: String) {
    Text(
        texto,
        style = MaterialTheme.typography.body2,
        color = MaterialTheme.colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 24.dp),
    )
}
