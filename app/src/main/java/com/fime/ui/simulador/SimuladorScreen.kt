package com.fime.ui.simulador

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fime.domain.simulador.Meta
import com.fime.domain.simulador.PlanDePago
import com.fime.domain.simulador.Proyeccion
import com.fime.domain.simulador.ResultadoPlan
import com.fime.ui.ChipElegible
import com.fime.ui.TarjetaBorde
import com.fime.ui.comoPesos
import com.fime.ui.comoPesosCorto
import com.fime.ui.mesesComoTexto

/**
 * Planes de pago armados con lo que ya se debe.
 *
 * Arriba, la situación en una frase y los intereses resumidos por tramos. Luego,
 * tres planes listos —salir en uno, dos o tres años— y debajo el plan propio:
 * el usuario dice qué quiere y recibe una cifra mensual. No hay tabla mes a mes:
 * todo resultado se dice contra lo que pasaría pagando solo lo exigido.
 */
@Composable
fun SimuladorScreen(
    estado: EstadoSimulador,
    onTipo: (TipoDeMeta) -> Unit,
    onMeses: (Int?) -> Unit,
    onTopeInteres: (Double?) -> Unit,
    onIngreso: (Double?) -> Unit,
    onPorcentajeLibre: (Int) -> Unit,
    onElegirSugerido: (PlanDePago) -> Unit,
    /**
     * La tarjeta de exportar a Excel. Llega como ranura y no incrustada para que
     * esta pantalla siga sin saber nada de la generación del archivo.
     */
    exportar: @Composable () -> Unit = {},
) {
    if (!estado.hayDeudas) {
        SinDeudas(exportar)
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        if (estado.faltaLaTasa) {
            item { FaltaTasa() }
        }

        estado.referencia?.let { referencia ->
            item { TuSituacion(estado.deudaTotal, referencia) }
        }

        if (estado.sugeridos.isNotEmpty()) {
            item { PlanesSugeridos(estado.sugeridos, onElegirSugerido) }
        }

        item {
            ArmaTuPlan(
                estado = estado,
                onTipo = onTipo,
                onMeses = onMeses,
                onTopeInteres = onTopeInteres,
                onIngreso = onIngreso,
                onPorcentajeLibre = onPorcentajeLibre,
            )
        }

        estado.resultado?.let { r ->
            item { Resultado(r, estado) }
        }

        item { exportar() }
    }
}

/**
 * Sin tasa no hay intereses que proyectar y todo lo de abajo queda cojo.
 *
 * Se dice dónde arreglarlo: el extracto del banco no siempre trae la tasa, y sin
 * este aviso el usuario solo veía cifras raras sin saber por qué.
 */
@Composable
private fun FaltaTasa() {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.error,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Falta la tasa de interés",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Lo que importaste no trae la tasa, así que no se puede calcular " +
                    "cuánto pagarás de intereses ni cuándo quedas libre.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Para ponerla: pestaña Cuentas, toca el producto, edítalo y " +
                    "escribe la tasa mensual.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Lo que pasa si no se hace nada distinto: la referencia de todos los planes. */
@Composable
private fun TuSituacion(deuda: Double, referencia: Proyeccion) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Si pagas solo lo que te exijan",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Dato("Debes hoy", deuda.comoPesos())
            Dato("Quedas libre en", mesesComoTexto(referencia.mesesLibreDeDeuda))
            Dato("Intereses que faltan", referencia.interesTotalRemanente.comoPesos(), alerta = true)

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            ResumenDeIntereses(referencia)
        }
    }
}

/**
 * Tres planes listos, sin preguntar nada: la cuota fija más baja con la que se
 * sale en uno, dos y tres años. Tocar uno lo abre abajo con su detalle.
 */
@Composable
private fun PlanesSugeridos(planes: List<PlanDePago>, onElegir: (PlanDePago) -> Unit) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Planes para salir antes",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "La cuota fija más baja para cada plazo. Lo que pase de lo " +
                    "exigido va a la deuda que más intereses te ahorra.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            planes.forEach { plan ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TarjetaBorde(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onElegir(plan) },
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Salir en " + mesesComoTexto(plan.meses),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = plan.cuotaFija.comoPesosCorto() + " al mes",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            text = "Intereses ${plan.intereses.comoPesosCorto()} · " +
                                "te ahorras ${plan.interesAhorrado.comoPesosCorto()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        AvisoExigeMas(plan)
                    }
                }
            }
        }
    }
}

/** Cuándo el banco pide más que la cuota del plan, si pasa. */
@Composable
private fun AvisoExigeMas(plan: PlanDePago) {
    val meses = plan.mesesQueExigenMas
    if (meses.isEmpty()) return
    val primero = meses.first().numero
    val ultimo = meses.last().numero
    val cuando = when {
        primero == ultimo -> "el mes $primero"
        ultimo - primero + 1 == meses.size -> "los meses $primero a $ultimo"
        else -> "${meses.size} meses"
    }
    Text(
        text = "⚠ En $cuando el banco te exige más: hasta ${plan.pagoMaximo.comoPesosCorto()}.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ArmaTuPlan(
    estado: EstadoSimulador,
    onTipo: (TipoDeMeta) -> Unit,
    onMeses: (Int?) -> Unit,
    onTopeInteres: (Double?) -> Unit,
    onIngreso: (Double?) -> Unit,
    onPorcentajeLibre: (Int) -> Unit,
) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Arma tu plan",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                TipoDeMeta.entries.forEachIndexed { i, tipo ->
                    SegmentedButton(
                        selected = estado.tipo == tipo,
                        onClick = { onTipo(tipo) },
                        shape = SegmentedButtonDefaults.itemShape(i, TipoDeMeta.entries.size),
                    ) { Text(tipo.etiqueta, maxLines = 1) }
                }
            }

            when (estado.tipo) {
                TipoDeMeta.MESES -> {
                    CampoNumero(
                        valor = estado.meses?.toDouble(),
                        etiqueta = "¿En cuántos meses quieres salir?",
                        sufijo = "meses",
                        onCambio = { onMeses(it?.toInt()) },
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(6, 12, 18, 24, 36, 48).forEach { n ->
                            ChipElegible(
                                elegido = estado.meses == n,
                                onClick = { onMeses(n) },
                                texto = "$n",
                            )
                        }
                    }
                }

                TipoDeMeta.INTERESES -> {
                    CampoNumero(
                        valor = estado.topeInteres,
                        etiqueta = "Lo máximo que quieres pagar en intereses",
                        prefijo = "$",
                        onCambio = onTopeInteres,
                    )
                    estado.referencia?.let {
                        Text(
                            text = "Pagando solo lo exigido serían " +
                                it.interesTotalRemanente.comoPesos() + ".",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                TipoDeMeta.LIBRE -> {
                    CampoNumero(
                        valor = estado.ingreso,
                        etiqueta = "Tu ingreso mensual",
                        prefijo = "$",
                        onCambio = onIngreso,
                    )
                    Text("Quieres que te quede libre", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 40, 50, 60, 70, 80).forEach { p ->
                            ChipElegible(
                                elegido = estado.porcentajeLibre == p,
                                onClick = { onPorcentajeLibre(p) },
                                texto = "$p %",
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Campo de número que solo acepta dígitos.
 *
 * Se resincroniza cuando el valor llega de afuera —un chip, un plan sugerido—
 * pero no mientras se escribe, para no pelearse con el cursor.
 */
@Composable
private fun CampoNumero(
    valor: Double?,
    etiqueta: String,
    onCambio: (Double?) -> Unit,
    prefijo: String? = null,
    sufijo: String? = null,
) {
    var texto by remember { mutableStateOf(valor?.toLong()?.toString().orEmpty()) }
    LaunchedEffect(valor) {
        if (texto.toDoubleOrNull() != valor) texto = valor?.toLong()?.toString().orEmpty()
    }

    OutlinedTextField(
        value = texto,
        onValueChange = {
            texto = it.filter(Char::isDigit).take(12)
            onCambio(texto.toDoubleOrNull())
        },
        label = { Text(etiqueta) },
        prefix = prefijo?.let { { Text(it) } },
        suffix = sufijo?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Resultado(r: ResultadoPlan, estado: EstadoSimulador) {
    when (r) {
        is ResultadoPlan.Imposible -> TarjetaBorde(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.error,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("No se puede", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(r.motivo, style = MaterialTheme.typography.bodyMedium)
            }
        }

        is ResultadoPlan.Ok -> TuPlan(r.plan, estado)
    }
}

/** El plan pedido, dicho en cifras concretas y contra pagar solo lo exigido. */
@Composable
private fun TuPlan(plan: PlanDePago, estado: EstadoSimulador) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Tu plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            if (plan.esLoExigido) {
                Text(
                    text = "Pagando solo lo que te exijan ya lo cumples.",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                Text(
                    text = "Paga ${plan.cuotaFija.comoPesos()} al mes",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            (plan.meta as? Meta.DejarLibre)?.let { meta ->
                val libre = (meta.ingreso - plan.cuotaFija).coerceAtLeast(0.0)
                Text(
                    text = "Te quedan ${libre.comoPesos()} libres de tus ${meta.ingreso.comoPesos()}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AvisoExigeMas(plan)

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            Dato(
                etiqueta = "Quedas libre en",
                valor = mesesComoTexto(plan.meses) +
                    if (plan.mesesGanados > 0) " (${mesesComoTexto(plan.mesesGanados)} antes)" else "",
                bueno = plan.mesesGanados > 0,
            )
            Dato("Intereses que pagas", plan.intereses.comoPesos())
            if (plan.interesAhorrado > 0.5) {
                Dato("Te ahorras", plan.interesAhorrado.comoPesos(), bueno = true)
            }
            Dato("Total que desembolsas", plan.totalAPagar.comoPesos())

            if (!plan.esLoExigido && estado.ataque.isNotEmpty()) {
                Text(
                    text = "Lo que pases de lo exigido va primero a " +
                        estado.ataque.joinToString(", ") { d ->
                            if (d.producto.isBlank()) d.descripcion
                            else "${d.descripcion} (${d.producto})"
                        } + ".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            ResumenDeIntereses(plan.proyeccion)
        }
    }
}

@Composable
private fun Dato(etiqueta: String, valor: String, alerta: Boolean = false, bueno: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(etiqueta, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = valor,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = when {
                alerta -> MaterialTheme.colorScheme.error
                bueno -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

@Composable
private fun SinDeudas(exportar: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Todavía no hay deudas para armar un plan", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Importa un extracto con el botón + y aquí verás en cuánto sales, " +
                "cuántos intereses pagas y cuánto girar para salir antes.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Aun sin deudas el libro sirve: lleva los productos y los movimientos.
        exportar()
    }
}
