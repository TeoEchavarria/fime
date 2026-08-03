package com.fime.ui

import java.text.NumberFormat
import java.util.Locale

private val LOCALE_CO = Locale.forLanguageTag("es-CO")

/**
 * Formatea en pesos colombianos sin decimales: `$ 6.306.724`.
 * Los centavos se omiten porque en COP no aportan y saturan la lectura.
 */
fun Double.comoPesos(): String {
    val formato = NumberFormat.getCurrencyInstance(LOCALE_CO).apply {
        maximumFractionDigits = 0
    }
    return formato.format(this)
}
