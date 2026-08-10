package com.fime.ui.pagos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import com.fime.ui.comoPesos
import kotlin.math.roundToLong

/**
 * Registrar el pago de una tarjeta o de un crédito.
 *
 * Repite las dos decisiones que pide la app del banco —cuánto y de dónde— porque
 * son las dos que el usuario ya tiene tomadas cuando abre esto: o paga la cuota
 * del periodo, o paga un monto suyo, y en ambos casos el dinero sale de algún
 * lado. Sin la segunda pregunta el saldo de la cuenta queda inflado en lo que se
 * acaba de pagar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RegistrarPagoSheet(
    destino: Instrumento,
    /** Cuota fija del mes o pago mínimo del corte. Null si no hay extracto. */
    cuotaDelPeriodo: Double?,
    cuentas: List<Instrumento>,
    onCerrar: () -> Unit,
    onRegistrar: (valor: Double, origen: Instrumento?) -> Unit,
) {
    val estadoSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Arranca con la cuota puesta: es el pago que se hace casi siempre. Si no
    // hay extracto no hay cuota que ofrecer y solo queda escribir el monto.
    var montoTexto by remember(destino.id) {
        mutableStateOf(cuotaDelPeriodo?.roundToLong()?.toString().orEmpty())
    }
    var origen by remember(cuentas) { mutableStateOf(origenPorDefecto(cuentas)) }

    val valor = montoTexto.toDoubleOrNull() ?: 0.0
    val esLaCuota = cuotaDelPeriodo != null && valor == cuotaDelPeriodo.roundToLong().toDouble()

    ModalBottomSheet(onDismissRequest = onCerrar, sheetState = estadoSheet) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Pagar ${destino.alias}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )

            if (cuotaDelPeriodo != null) {
                Text("¿Cuánto?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = esLaCuota,
                        onClick = {
                            montoTexto = cuotaDelPeriodo.roundToLong().toString()
                        },
                        label = {
                            Text("${etiquetaCuota(destino)} · ${cuotaDelPeriodo.comoPesos()}")
                        },
                    )
                    FilterChip(
                        selected = !esLaCuota,
                        onClick = { montoTexto = "" },
                        label = { Text("Otro monto") },
                    )
                }
            }

            OutlinedTextField(
                value = montoTexto,
                onValueChange = { montoTexto = it.filter(Char::isDigit) },
                label = { Text("Monto") },
                prefix = { Text("$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            SelectorOrigen(
                cuentas = cuentas,
                origen = origen,
                onOrigen = { origen = it },
            )

            Button(
                onClick = { onRegistrar(valor, origen) },
                enabled = valor > 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Registrar pago")
            }
        }
    }
}

/**
 * De qué cuenta sale el dinero de un pago.
 *
 * "Otra fuente" ([origen] nulo) no es un caso raro: efectivo, otro banco o que
 * pague alguien más. Ahí lo correcto es no tocar ninguna cuenta, no descontarlo
 * de Ahorros por descarte.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelectorOrigen(
    cuentas: List<Instrumento>,
    origen: Instrumento?,
    onOrigen: (Instrumento?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("¿De dónde sale el dinero?", style = MaterialTheme.typography.labelLarge)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cuentas.forEach { cuenta ->
                FilterChip(
                    selected = origen?.id == cuenta.id,
                    onClick = { onOrigen(cuenta) },
                    label = {
                        Text(
                            if (cuenta.tieneNumero) "${cuenta.alias} ••${cuenta.last4}"
                            else cuenta.alias
                        )
                    },
                )
            }

            FilterChip(
                selected = origen == null,
                onClick = { onOrigen(null) },
                label = { Text("Otra fuente") },
            )
        }

        if (origen == null) {
            Text(
                text = "No se descuenta de ninguna cuenta de Fime: solo baja la deuda.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * La cuenta que se propone: la predeterminada, que es de donde sale el pago
 * salvo excepción. Mismo criterio que `InstrumentoRepository.cuentaPrincipal`.
 */
private fun origenPorDefecto(cuentas: List<Instrumento>): Instrumento? =
    cuentas.firstOrNull { it.esPredeterminada } ?: cuentas.firstOrNull()

/** En un crédito la cifra del corte es la cuota fija; en una tarjeta, el mínimo. */
private fun etiquetaCuota(destino: Instrumento): String =
    if (destino.tipo == TipoInstrumento.CREDITO) "Cuota del mes" else "Pago mínimo"
