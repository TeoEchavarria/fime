package com.fime.ui.pagos

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fime.data.db.entity.Instrumento
import com.fime.importer.MovimientoCuenta
import com.fime.ui.colorDe
import com.fime.ui.comoPesos
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val FORMATO = DateTimeFormatter.ofPattern("dd MMM yyyy")

/** Fondo de la tarjeta que se desliza. Es opaco a propósito, para que el monto se lea. */
private val FONDO_TARJETA = Color(0xFF161616)

/**
 * Asigna los pagos de tarjeta deslizando a izquierda o derecha.
 *
 * Los movimientos de la cuenta dicen que salió dinero a "PAGO SUC VIRT TC" pero
 * no a qué tarjeta. Con solo dos tarjetas, deslizar es más rápido que abrir un
 * menú por cada pago.
 */
@Composable
fun AsignarPagosScreen(
    pagos: List<MovimientoCuenta>,
    izquierda: Instrumento,
    derecha: Instrumento,
    onAsignar: (pago: MovimientoCuenta, tarjetaId: Long, recordar: Boolean) -> Unit,
    onTerminar: () -> Unit,
) {
    var indice by remember { mutableIntStateOf(0) }
    val restante = pagos.drop(indice)

    if (restante.isEmpty()) {
        LaunchedEffect(Unit) { onTerminar() }
        return
    }

    val pago = restante.first()
    val alcance = rememberCoroutineScope()
    val desplazamiento = remember { Animatable(0f) }
    val umbral = with(LocalDensity.current) { 110.dp.toPx() }

    // Cada pago arranca centrado y sin la casilla marcada del anterior.
    var recordar by remember(indice) { mutableStateOf(false) }
    LaunchedEffect(indice) { desplazamiento.snapTo(0f) }

    fun asignar(aLaDerecha: Boolean) {
        val destino = if (aLaDerecha) derecha else izquierda
        alcance.launch {
            desplazamiento.animateTo(
                targetValue = if (aLaDerecha) umbral * 6 else -umbral * 6,
                animationSpec = tween(180),
            )
            onAsignar(pago, destino.id, recordar)
            indice++
        }
    }

    // Surface opaca: sin ella la pantalla se dibuja encima de lo que hubiera
    // detrás y el monto queda ilegible.
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "¿A cuál tarjeta fue este pago?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Quedan ${restante.size} por asignar",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Destino(izquierda, Icons.AutoMirrored.Filled.ArrowBack, "Desliza a la izquierda")
                Destino(derecha, Icons.AutoMirrored.Filled.ArrowForward, "Desliza a la derecha")
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp),
                contentAlignment = Alignment.Center,
            ) {
                val progreso = (desplazamiento.value / umbral).coerceIn(-1f, 1f)
                val apuntando = abs(progreso) > 0.35f
                val destacado = if (progreso > 0) derecha else izquierda
                val borde = if (apuntando) colorDe(destacado) else MaterialTheme.colorScheme.outline

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(250.dp)
                        .graphicsLayer {
                            translationX = desplazamiento.value
                            // El giro leve hace evidente que la tarjeta se lanza.
                            rotationZ = progreso * 8f
                        }
                        .clip(RoundedCornerShape(16.dp))
                        .background(FONDO_TARJETA)
                        .border(
                            BorderStroke(if (apuntando) 2.dp else 1.dp, borde),
                            RoundedCornerShape(16.dp),
                        )
                        .pointerInput(indice) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (abs(desplazamiento.value) > umbral) {
                                        asignar(desplazamiento.value > 0)
                                    } else {
                                        alcance.launch {
                                            desplazamiento.animateTo(0f, tween(180))
                                        }
                                    }
                                },
                            ) { _, arrastre ->
                                alcance.launch {
                                    desplazamiento.snapTo(desplazamiento.value + arrastre)
                                }
                            }
                        }
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = abs(pago.valor).comoPesos(),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )

                    // El concepto es lo que permite decidir, así que va destacado
                    // y no como texto secundario.
                    Text(
                        text = pago.descripcion,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )

                    Text(
                        text = Instant.ofEpochMilli(pago.fecha)
                            .atZone(ZoneId.systemDefault())
                            .format(FORMATO),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )

                    if (apuntando) {
                        Text(
                            text = "→ ${destacado.alias}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colorDe(destacado),
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }

            // Convierte la decisión en una regla: el mismo concepto se repite
            // cada mes, así que preguntarlo una vez basta.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = recordar, onCheckedChange = { recordar = it })
                Column(Modifier.padding(start = 4.dp)) {
                    Text(
                        text = "Usar siempre esta tarjeta para este concepto",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = pago.descripcion,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Alternativa a deslizar, por accesibilidad y por si el gesto no sale.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TextButton(onClick = { asignar(false) }) { Text(izquierda.alias) }
                TextButton(onClick = { asignar(true) }) { Text(derecha.alias) }
            }

            TextButton(onClick = onTerminar) { Text("Dejarlo para después") }
        }
    }
}

@Composable
private fun Destino(instrumento: Instrumento, icono: ImageVector, descripcion: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(colorDe(instrumento)),
        )
        Text(
            text = instrumento.alias,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp),
        )
        Icon(icono, contentDescription = descripcion, modifier = Modifier.size(18.dp))
    }
}
