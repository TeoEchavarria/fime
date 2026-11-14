package com.fime.reloj

import java.text.NumberFormat
import java.util.Locale

private val LOCALE_CO = Locale.forLanguageTag("es-CO")

/** `$462k`, `$1,9M`: cifra corta para donde el peso completo no cabe (anillos, tile). */
fun Double.comoPesosCortos(): String = when {
    this >= 1_000_000 -> String.format(LOCALE_CO, "$%.1fM", this / 1_000_000)
    this >= 1_000 -> "$${(this / 1_000).toInt()}k"
    else -> "$${this.toInt()}"
}

/** `$ 6.306.724`: pesos sin decimales, como en el teléfono. */
fun Double.comoPesos(): String = NumberFormat.getCurrencyInstance(LOCALE_CO).apply {
    maximumFractionDigits = 0
}.format(this)
