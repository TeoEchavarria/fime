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

/**
 * Cifra redonda para leer de un vistazo: `$310 mil`, `$1,2 M`, `$21 M`.
 *
 * Va en los resúmenes, donde el dato es el orden de magnitud: "unos 300 mil de
 * intereses al mes" se entiende; "$ 307.481" obliga a leer dígito por dígito.
 */
fun Double.comoPesosCorto(): String {
    val abs = kotlin.math.abs(this)
    val signo = if (this < 0) "−" else ""
    return signo + when {
        abs >= 10_000_000 -> "$" + Math.round(abs / 1_000_000.0) + " M"
        abs >= 1_000_000 -> "$" + String.format(LOCALE_CO, "%.1f", abs / 1_000_000.0)
            .removeSuffix(",0") + " M"
        abs >= 1_000 -> "$" + Math.round(abs / 1_000.0) + " mil"
        else -> "$" + Math.round(abs)
    }
}

/** "3 meses", "1 año y 2 meses": un plazo como lo dice una persona. */
fun mesesComoTexto(meses: Int): String {
    val anios = meses / 12
    val sueltos = meses % 12
    return when {
        meses <= 0 -> "—"
        anios == 0 -> if (sueltos == 1) "1 mes" else "$sueltos meses"
        sueltos == 0 -> if (anios == 1) "1 año" else "$anios años"
        anios == 1 -> if (sueltos == 1) "1 año y 1 mes" else "1 año y $sueltos meses"
        else -> if (sueltos == 1) "$anios años y 1 mes" else "$anios años y $sueltos meses"
    }
}
