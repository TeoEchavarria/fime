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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.fime.domain.simulador.ClaseProducto
import com.fime.domain.simulador.Comparacion
import com.fime.domain.simulador.DesglosePago
import com.fime.domain.simulador.Estrategia
import com.fime.domain.simulador.MesProyectado
import com.fime.domain.simulador.ModoAbono
import com.fime.domain.simulador.Obligacion
import com.fime.domain.simulador.Proyeccion
import com.fime.domain.simulador.ResultadoSimulacion
import com.fime.ui.TarjetaBorde
import com.fime.ui.comoPesos

/**
 * Los tres simuladores sobre el plan de pagos.
 *
 * Todo resultado se muestra **contra la situación actual**, nunca en absoluto:
 * "vas a pagar 12 millones de interés" no dice nada; "pagas 800 mil más" sí.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SimuladorScreen(
    estado: EstadoSimulador,
    onSimulador: (Simulador) -> Unit,
    onMonto: (Double) -> Unit,
    onCuotas: (Int) -> Unit,
    onEstrategia: (Estrategia) -> Unit,
    onModo: (ModoAbono) -> Unit,
    onObligacion: (Long) -> Unit,
    onPlazo: (Int) -> Unit,
    onIngreso: (Double?) -> Unit,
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

        item { PlanActual(estado.proyeccionBase, estado.obligaciones.size) }

        if (estado.desglose.lineas.isNotEmpty()) {
            item { DeDondeSale(estado.desglose) }
        }

        item { CampoIngreso(estado.ingresoBase, onIngreso) }

        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Simulador.entries.forEach { s ->
                    FilterChip(
                        selected = estado.simuladorActivo == s,
                        onClick = { onSimulador(s) },
                        label = { Text(s.etiqueta) },
                    )
                }
            }
        }

        item {
            when (estado.simuladorActivo) {
                Simulador.ANADIR -> EntradaAnadir(estado, onMonto, onCuotas)
                Simulador.ABONAR -> EntradaAbonar(estado, onMonto, onEstrategia, onModo)
                Simulador.SOSTENER -> EntradaSostener(estado, onMonto)
                Simulador.REDIFERIR -> EntradaRediferir(estado, onObligacion, onPlazo)
            }
        }

        estado.resultado?.let { r ->
            item { Resultado(r) }

            if (r is ResultadoSimulacion.Ok) {
                item { Encabezado("Mes a mes con el cambio") }
                item { CabeceraTabla() }
                items(r.comparacion.escenario.meses.take(48)) { mes ->
                    FilaMes(mes, r.comparacion.base.meses.getOrNull(mes.numero - 1))
                }
            }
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

@Composable
private fun PlanActual(proyeccion: Proyeccion?, obligaciones: Int) {
    proyeccion ?: return

    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Tu plan actual", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = "$obligaciones deudas, cada una con su plazo y su tasa",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            Dato("Pagas el próximo mes", proyeccion.pagoDelPrimerMes.comoPesos())
            Dato("Quedas libre en", "${proyeccion.mesesLibreDeDeuda} meses")
            Dato("Intereses que faltan", proyeccion.interesTotalRemanente.comoPesos())

            proyeccion.picoDeCarga?.let { (mes, carga) ->
                Dato(
                    etiqueta = "Mes más apretado",
                    valor = "mes $mes · ${(carga * 100).toInt()} % del ingreso",
                    alerta = carga > 0.5,
                )
            }
        }
    }
}

/**
 * De dónde sale la cuota del próximo mes.
 *
 * "Pagas $1.163.102" no le sirve a nadie para decidir: no dice cuánto se lleva el
 * crédito, cuánto las tarjetas, ni qué parte de ese giro baja la deuda de verdad.
 * Los totales de aquí son los mismos del primer mes del plan de arriba.
 */
@Composable
private fun DeDondeSale(desglose: DesglosePago) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "De dónde sale ese pago",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (desglose.hayVariosProductos) {
                    "Los ${desglose.total.comoPesos()} del próximo mes, producto por producto"
                } else {
                    "Los ${desglose.total.comoPesos()} del próximo mes"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            desglose.lineas.forEach { linea ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = linea.nombre,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = linea.clase.etiqueta + " · debes " + linea.saldo.comoPesos(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = linea.total.comoPesos(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Text(
                    text = buildString {
                        append("baja tu deuda ${linea.capital.comoPesos()}")
                        append(" · intereses ${linea.interes.comoPesos()}")
                        if (linea.cargosFijos > 0) {
                            append(" · seguros y manejo ${linea.cargosFijos.comoPesos()}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 2.dp))

            if (desglose.hayVariosProductos) {
                ClaseProducto.entries.filter { desglose.tiene(it) }.forEach { clase ->
                    Dato("Total en ${clase.plural.lowercase()}", desglose.totalDe(clase).comoPesos())
                }
            }

            Dato("De todo eso, baja tu deuda", desglose.capital.comoPesos(), bueno = true)
            Dato(
                etiqueta = "Intereses y cargos",
                valor = (desglose.interes + desglose.cargosFijos).comoPesos(),
                alerta = desglose.fraccionQueNoAmortiza > 0.5,
            )
            Text(
                text = "${(desglose.fraccionQueNoAmortiza * 100).toInt()} % de lo que giras " +
                    "el próximo mes no baja tu deuda ni un peso.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Sin ingreso no hay carga financiera que medir. */
@Composable
private fun CampoIngreso(actual: Double?, onIngreso: (Double?) -> Unit) {
    var texto by remember { mutableStateOf(actual?.toLong()?.toString().orEmpty()) }

    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                value = texto,
                onValueChange = {
                    texto = it.filter(Char::isDigit)
                    onIngreso(texto.toDoubleOrNull())
                },
                label = { Text("Tu ingreso mensual") },
                prefix = { Text("$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Sirve para medir qué parte de tu ingreso se va en deuda.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntradaAnadir(estado: EstadoSimulador, onMonto: (Double) -> Unit, onCuotas: (Int) -> Unit) {
    var texto by remember { mutableStateOf("") }

    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("¿Qué pasa si compro?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            OutlinedTextField(
                value = texto,
                onValueChange = { texto = it.filter(Char::isDigit); onMonto(texto.toDoubleOrNull() ?: 0.0) },
                label = { Text("Cuánto") },
                prefix = { Text("$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Text("A cuántas cuotas", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 3, 6, 12, 24, 36).forEach { k ->
                    FilterChip(
                        selected = estado.cuotas == k,
                        onClick = { onCuotas(k) },
                        label = { Text(if (k == 1) "1 (sin interés)" else "$k") },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntradaAbonar(
    estado: EstadoSimulador,
    onMonto: (Double) -> Unit,
    onEstrategia: (Estrategia) -> Unit,
    onModo: (ModoAbono) -> Unit,
) {
    var texto by remember { mutableStateOf("") }

    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("¿Qué pasa si abono?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            OutlinedTextField(
                value = texto,
                onValueChange = { texto = it.filter(Char::isDigit); onMonto(texto.toDoubleOrNull() ?: 0.0) },
                label = { Text("Cuánto abonas de más") },
                prefix = { Text("$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            Text("¿A cuál deuda va primero?", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Estrategia.entries.forEach { e ->
                    FilterChip(
                        selected = estado.estrategia == e,
                        onClick = { onEstrategia(e) },
                        label = { Text(e.etiqueta) },
                    )
                }
            }
            Text(
                text = estado.estrategia.explicacion,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text("Con el sobrante", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModoAbono.entries.forEach { m ->
                    FilterChip(
                        selected = estado.modo == m,
                        onClick = { onModo(m) },
                        label = { Text(m.etiqueta) },
                    )
                }
            }
        }
    }
}

/**
 * "¿Y si todos los meses pago al menos $X?".
 *
 * Se parte de lo exigido este mes y se ofrecen saltos concretos por encima: la
 * pregunta útil no es "cuánto puedo pagar" en abstracto, sino qué gana uno por
 * poner doscientos mil más cada mes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntradaSostener(estado: EstadoSimulador, onMonto: (Double) -> Unit) {
    val exigido = estado.proyeccionBase?.pagoDelPrimerMes ?: 0.0
    var texto by remember { mutableStateOf("") }

    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "¿Y si pago fijo cada mes?",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "El próximo mes te exigen ${exigido.comoPesos()}, y esa cifra irá " +
                    "bajando sola. Si te comprometes a girar siempre al menos lo mismo, " +
                    "la diferencia ataca capital y el plan se acorta.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = texto,
                onValueChange = {
                    texto = it.filter(Char::isDigit)
                    onMonto(texto.toDoubleOrNull() ?: 0.0)
                },
                label = { Text("Cuánto pagas al mes, como mínimo") },
                prefix = { Text("$") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            if (exigido > 0) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "+100 mil" to 100_000.0,
                        "+300 mil" to 300_000.0,
                        "+500 mil" to 500_000.0,
                        "+1 millón" to 1_000_000.0,
                    ).forEach { (etiqueta, extra) ->
                        val sugerido = redondearAMiles(exigido + extra)
                        val comoTexto = sugerido.toLong().toString()
                        FilterChip(
                            selected = texto == comoTexto,
                            onClick = { texto = comoTexto; onMonto(sugerido) },
                            label = { Text(etiqueta) },
                        )
                    }
                }
            }
        }
    }
}

/** Los montos sugeridos se muestran redondos: nadie se compromete a $1.163.102. */
private fun redondearAMiles(valor: Double): Double =
    kotlin.math.ceil(valor / 10_000.0) * 10_000.0

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntradaRediferir(
    estado: EstadoSimulador,
    onObligacion: (Long) -> Unit,
    onPlazo: (Int) -> Unit,
) {
    TarjetaBorde(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("¿Qué pasa si redifiero?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Text("¿Cuál deuda?", style = MaterialTheme.typography.labelLarge)
            estado.obligaciones.take(8).forEach { o ->
                FilaObligacion(o, elegida = o.id == estado.obligacionElegida) { onObligacion(o.id) }
            }

            Text("Nuevo plazo", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 6, 12, 24, 36, 48).forEach { k ->
                    FilterChip(
                        selected = estado.nuevoPlazo == k,
                        onClick = { onPlazo(k) },
                        label = { Text("$k") },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilaObligacion(o: Obligacion, elegida: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = elegida,
        onClick = onClick,
        label = {
            Text("${o.descripcion.take(18)} · ${o.cuotasRestantes} cuotas · ${o.saldoPendiente.comoPesos()}")
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Resultado(r: ResultadoSimulacion) {
    when (r) {
        is ResultadoSimulacion.NoSePuede -> TarjetaBorde(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.error,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("No se puede", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(r.explicacion, style = MaterialTheme.typography.bodyMedium)
            }
        }

        is ResultadoSimulacion.Ok -> Deltas(r.comparacion, r.notas)
    }
}

@Composable
private fun Deltas(c: Comparacion, notas: List<String>) {
    TarjetaBorde(
        modifier = Modifier.fillMaxWidth(),
        color = if (c.deltaInteres > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Contra tu plan actual", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Delta("Intereses", c.deltaInteres)
            Delta("Pago del próximo mes", c.deltaPrimerPago)
            Delta("Total que desembolsas", c.deltaTotal)

            val meses = c.deltaMeses
            Dato(
                etiqueta = "Fecha en que quedas libre",
                valor = when {
                    meses > 0 -> "$meses meses más tarde"
                    meses < 0 -> "${-meses} meses antes"
                    else -> "igual"
                },
                alerta = meses > 0,
            )

            if (c.picoSeMueve) {
                val nuevo = c.picoEscenario
                Text(
                    text = "El mes más apretado se mueve al mes ${nuevo?.first ?: "?"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (notas.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                notas.forEach {
                    Text("• $it", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Delta(etiqueta: String, valor: Double) {
    val signo = if (valor > 0) "+" else if (valor < 0) "−" else ""
    Dato(
        etiqueta = etiqueta,
        valor = signo + kotlin.math.abs(valor).comoPesos(),
        alerta = valor > 0,
        bueno = valor < 0,
    )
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
private fun CabeceraTabla() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Celda("Mes", 0.5f, negrita = true)
        Celda("Capital", 1.3f, negrita = true)
        Celda("Interés", 1.2f, negrita = true)
        Celda("Total", 1.3f, negrita = true)
        Celda("Antes", 1.3f, negrita = true)
    }
}

@Composable
private fun FilaMes(mes: MesProyectado, base: MesProyectado?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
        Celda("${mes.numero}", 0.5f)
        Celda(mes.capital.comoPesos(), 1.3f)
        Celda(mes.interes.comoPesos(), 1.2f)
        Celda(mes.pago.comoPesos(), 1.3f)
        Celda(base?.pago?.comoPesos() ?: "—", 1.3f)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Celda(
    texto: String,
    peso: Float,
    negrita: Boolean = false,
) {
    Text(
        text = texto,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = if (negrita) FontWeight.Bold else FontWeight.Normal,
        maxLines = 1,
        modifier = Modifier.weight(peso),
    )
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
private fun SinDeudas(exportar: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Todavía no hay deudas que simular", style = MaterialTheme.typography.titleMedium)
        Text(
            text = "Importa un extracto con el botón + para ver qué pasa si compras, " +
                "si abonas o si cambias las cuotas.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Aun sin deudas el libro sirve: lleva los productos y los movimientos.
        exportar()
    }
}
