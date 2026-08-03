package com.fime.domain

/**
 * Convierte los montos del banco a [Double].
 *
 * Hace falta porque Bancolombia mezcla convenciones **dentro del mismo documento**:
 *
 * | Texto real          | Origen            | Valor      |
 * |---------------------|-------------------|------------|
 * | `COP5.600,00`       | SMS de compra     | 5600.00    |
 * | `$5,000.00`         | SMS de Bre-b      | 5000.00    |
 * | `$4,500`            | SMS transferencia | 4500.00    |
 * | `2,511,457.00`      | extracto (mínimo) | 2511457.00 |
 * | `6.306.724,00`      | extracto (total)  | 6306724.00 |
 * | `-1.920.726,00`     | extracto (abono)  | -1920726.0 |
 */
object MoneyNormalizer {

    /**
     * @return el monto, o `null` si el texto no contiene un número interpretable.
     */
    fun parse(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null

        // Deja solo dígitos, separadores y el signo.
        val limpio = raw.trim()
            .replace(Regex("""[^\d.,\-]"""), "")
            .trim('-', ' ')

        if (limpio.isEmpty() || limpio.none { it.isDigit() }) return null

        val negativo = raw.trim().startsWith("-")

        val ultimoPunto = limpio.lastIndexOf('.')
        val ultimaComa = limpio.lastIndexOf(',')

        val soloDigitos = when {
            // Ambos separadores presentes: el ÚLTIMO es el decimal.
            ultimoPunto >= 0 && ultimaComa >= 0 -> {
                val posDecimal = maxOf(ultimoPunto, ultimaComa)
                val entero = limpio.substring(0, posDecimal).replace(Regex("""[.,]"""), "")
                val decimal = limpio.substring(posDecimal + 1).replace(Regex("""[.,]"""), "")
                "$entero.$decimal"
            }

            // Un solo tipo de separador: hay que decidir si es miles o decimal.
            ultimoPunto >= 0 || ultimaComa >= 0 -> {
                val sep = if (ultimoPunto >= 0) '.' else ','
                val partes = limpio.split(sep)
                val digitosFinales = partes.last().length

                // Si aparece varias veces solo puede ser separador de miles.
                // Si aparece una vez y deja 3 dígitos, también es de miles: en pesos
                // colombianos "$4,500" son 4500, no 4.5.
                val esMiles = partes.size > 2 || digitosFinales == 3
                if (esMiles) {
                    limpio.replace(sep.toString(), "")
                } else {
                    partes.dropLast(1).joinToString("") + "." + partes.last()
                }
            }

            else -> limpio
        }

        val valor = soloDigitos.toDoubleOrNull() ?: return null
        return if (negativo) -valor else valor
    }

    /**
     * Igual que [parse] pero para porcentajes: `"2.1285 %"` → `0.021285`.
     * Devuelve el tanto por uno, que es como se usa en los cálculos.
     */
    fun parsePorcentaje(raw: String?): Double? =
        parse(raw)?.let { it / 100.0 }
}
