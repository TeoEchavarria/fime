package com.fime.ui.simulador

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fime.domain.simulador.Proyeccion
import com.fime.domain.simulador.TramosDeInteres
import com.fime.ui.comoPesosCorto
import com.fime.ui.mesesComoTexto

/**
 * La tabla de amortización dicha en dos o tres frases.
 *
 * "Vas a pagar unos $280 mil de intereses al mes durante 2 años y luego unos $170
 * mil durante casi 5 años" se entiende y se recuerda; 126 filas de capital e
 * interés no. Ver [TramosDeInteres].
 */
@Composable
fun ResumenDeIntereses(proyeccion: Proyeccion, modifier: Modifier = Modifier) {
    val tramos = remember(proyeccion) { TramosDeInteres.de(proyeccion) }
    if (tramos.isEmpty()) return

    // Con una cuota fija el pago es el mismo en todos los trechos: repetirlo en
    // cada línea es ruido, así que se dice una vez al final.
    val pagos = tramos.map { it.pagoPromedio }
    val pagoParejo = pagos.max() <= pagos.min() * 1.1

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Vas a pagar en promedio",
            style = MaterialTheme.typography.bodyMedium,
        )
        tramos.forEachIndexed { i, tramo ->
            val conector = when {
                i == 0 -> ""
                i == tramos.lastIndex -> "y al final "
                else -> "luego "
            }
            Row(Modifier.fillMaxWidth()) {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Column {
                    Text(
                        text = conector + tramo.interesPromedio.comoPesosCorto() +
                            " de intereses al mes durante " + mesesComoTexto(tramo.meses),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (pagoParejo) {
                            "mes ${tramo.desde} a ${tramo.hasta}"
                        } else {
                            "pagando unos ${tramo.pagoPromedio.comoPesosCorto()} al mes " +
                                "(mes ${tramo.desde} a ${tramo.hasta})"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Text(
            text = "En total, ${proyeccion.interesTotalRemanente.comoPesosCorto()} de intereses " +
                "en ${mesesComoTexto(proyeccion.mesesLibreDeDeuda)}" +
                (if (pagoParejo) ", pagando unos ${pagos.average().comoPesosCorto()} al mes." else "."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
