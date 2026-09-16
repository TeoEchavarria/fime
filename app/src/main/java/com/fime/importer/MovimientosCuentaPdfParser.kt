package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Lee el "Movimientos: Cuentas" que la Sucursal Virtual exporta en **PDF**.
 *
 * Es el mismo informe que el export en Excel ([MovimientosCuentaParser]) —las
 * mismas columnas Fecha, Descripción, Referencia, Valor— pero el PDF obliga a un
 * parser aparte por cómo queda el texto tras reconstruir la tabla:
 *
 *  - **La fecha va como `11 sept 2026`**, no como número de serie de Excel.
 *  - **El signo del valor viene en una celda propia**: una salida se dibuja como
 *    `… - $ 67.900,00`, con el `-` separado del monto por estar en otra columna.
 *  - El encabezado y el pie ("Dirección IP …") se repiten en cada página, y una
 *    descripción larga se parte en dos filas (`TRANSFERENCIA CTA SUC` arriba y
 *    `VIRTUAL` debajo).
 *
 * Aporta lo que ni los SMS ni el saldo certificado trimestral dan por sí solos:
 * los pagos de tarjeta y de crédito hechos desde la Sucursal Virtual, que el
 * banco **no** notifica por SMS. Sin este informe el saldo de la cuenta deriva
 * sin que nada avise.
 */
object MovimientosCuentaPdfParser {

    private val MESES = mapOf(
        "ene" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "ago" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dic" to 12,
    )

    /** `11 sept 2026` al inicio de la fila: arranca un movimiento. */
    private val FECHA = Regex("""^(\d{1,2})\s+([a-záéíóú]{3,5})\.?\s+(\d{4})\b""", RegexOption.IGNORE_CASE)

    /**
     * El valor, siempre al final de la fila: `$ 3.094.561,00`, con un `-` suelto
     * delante cuando es salida. El símbolo y el signo pueden traer espacios en
     * medio porque vienen de celdas distintas.
     */
    // El `$` del monto va como clase `[$]`: en un raw string de Kotlin, `\$` no
    // escapa el símbolo —choca con las plantillas de cadena— y rompía el regex.
    private val VALOR = Regex("""(-)?\s*[$]\s*([\d.,]+)\s*$""")

    /** El número de cuenta, partido en grupos: `Ahorros 912 - 484974 - 62`. */
    private val CUENTA = Regex("""Ahorros\s+([\d\s\-]+\d)""", RegexOption.IGNORE_CASE)

    fun reconoce(filas: List<List<String>>): Boolean {
        val plano = filas.map { it.joinToString(" ").trim() }
        val esExportDeCuentas = plano.any {
            it.startsWith("Movimientos: Cuentas", true) || it.startsWith("Movimientos Cuentas", true)
        }
        val tieneEncabezadoDeTabla = plano.any {
            it.startsWith("Fecha", true) && it.contains("Referencia", true) && it.contains("Valor", true)
        }
        return esExportDeCuentas && tieneEncabezadoDeTabla
    }

    /** El número de cuenta que rotula el informe, si viene. */
    fun numeroCuenta(filas: List<List<String>>): String? = filas
        .map { it.joinToString(" ") }
        .firstNotNullOfOrNull { CUENTA.find(it) }
        ?.groupValues?.get(1)
        ?.filter { it.isDigit() }
        ?.takeIf { it.isNotEmpty() }

    fun leer(filas: List<List<String>>): List<MovimientoCuenta> {
        val movimientos = mutableListOf<MovimientoCuenta>()

        for (fila in filas) {
            val texto = normalizarEspacios(fila.joinToString(" "))
            if (texto.isEmpty()) continue

            val fecha = FECHA.find(texto)
            if (fecha == null) {
                // Fila sin fecha: o es continuación de la descripción anterior, o
                // es ruido de página. Solo se pega al anterior si NO es encabezado
                // ni pie, para no arrastrar "Dirección IP …" a un movimiento.
                if (esContinuacion(texto) && movimientos.isNotEmpty()) {
                    val ult = movimientos.removeAt(movimientos.lastIndex)
                    movimientos += ult.copy(descripcion = "${ult.descripcion} $texto".trim())
                }
                continue
            }

            val valor = VALOR.find(texto) ?: continue
            val monto = MoneyNormalizer.parse(valor.groupValues[2]) ?: continue
            val epoch = aEpoch(fecha) ?: continue

            // Entre la fecha y el valor va la descripción, y quizá una referencia
            // (un número o "null") como último token. La referencia del export no
            // identifica la transacción, así que solo se guarda como dato.
            val medio = texto.substring(fecha.range.last + 1, valor.range.first).trim()
            val (descripcion, referencia) = descripcionYReferencia(medio)

            movimientos += MovimientoCuenta(
                fecha = epoch,
                descripcion = descripcion.ifBlank { "Movimiento" },
                referencia = referencia,
                // El signo lo pone el `-` que precede al monto; sin él, entra.
                valor = if (valor.groupValues[1] == "-") -monto else monto,
            )
        }

        return movimientos
    }

    /**
     * Separa la descripción de la referencia final.
     *
     * La referencia, cuando existe, es el último token y es todo dígitos
     * (`25337806131`) o el literal `null` que el banco escribe cuando no hay.
     */
    private fun descripcionYReferencia(medio: String): Pair<String, String?> {
        val tokens = medio.split(" ").filter { it.isNotBlank() }
        if (tokens.isEmpty()) return "" to null

        val ultimo = tokens.last()
        return when {
            ultimo.equals("null", ignoreCase = true) ->
                tokens.dropLast(1).joinToString(" ") to null
            ultimo.all { it.isDigit() } && ultimo.length >= 4 ->
                tokens.dropLast(1).joinToString(" ") to ultimo
            else -> medio to null
        }
    }

    /** El encabezado y el pie que se repiten en cada página; no son movimientos. */
    private fun esContinuacion(texto: String): Boolean {
        val ruido = texto.startsWith("Fecha", true) ||
            texto.startsWith("Dirección", true) ||
            texto.startsWith("Direccion", true) ||
            texto.startsWith("Sucursal", true) ||
            texto.startsWith("Movimientos", true) ||
            texto.startsWith("Cuenta", true) ||
            texto.startsWith("Ahorros", true) ||
            texto.contains("MATEO", true) ||
            Regex("""^\w+,\s+\d""").containsMatchIn(texto) // "Sábado, 12 de …"
        return !ruido
    }

    /**
     * Lleva todos los espacios a un espacio ASCII simple.
     *
     * El banco separa el `$` del número con un espacio de no separación
     * (U+00A0) y usa otros espacios Unicode entre columnas. `\s` de Java no los
     * reconoce, así que sin esto el monto `- $ 67.900,00` no casaba y no entraba
     * ni un movimiento.
     */
    private fun normalizarEspacios(texto: String): String =
        texto.replace(Regex("[\\s\u00A0\u2007\u202F\u2009\u200B]+"), " ").trim()

    private fun aEpoch(fecha: MatchResult): Long? {
        val dia = fecha.groupValues[1].toIntOrNull() ?: return null
        val mes = MESES[fecha.groupValues[2].lowercase(Locale.ROOT).trimEnd('.')] ?: return null
        val anio = fecha.groupValues[3].toIntOrNull() ?: return null
        return runCatching {
            LocalDate.of(anio, mes, dia).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
    }
}
