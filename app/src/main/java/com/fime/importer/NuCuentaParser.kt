package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/** Un movimiento del extracto de la Cuenta Nu. */
data class MovimientoNuCuenta(
    val fecha: Long,
    val descripcion: String,
    /** Positivo entra, negativo sale. */
    val valor: Double,
)

/** El extracto mensual de la cuenta de ahorros de Nu. */
data class ExtractoNuCuenta(
    val last4: String?,
    val numeroCuenta: String?,
    val desde: Long?,
    val hasta: Long?,
    val saldoInicial: Double,
    val totalEntradas: Double,
    val totalSalidas: Double,
    /** GMF del periodo. Nu lo cobra aparte de cada salida. */
    val impuesto4x1000: Double,
    val costosRetiro: Double,
    val rendimientos: Double,
    /** El saldo certificado al cierre: el único dato que da el saldo verdadero. */
    val saldoFinal: Double?,
    /** Lo apartado en cajitas. No está dentro del saldo disponible. */
    val saldoCajitas: Double,
    val movimientos: List<MovimientoNuCuenta>,
) {
    /**
     * ¿El resumen cuadra con los movimientos?
     *
     * Si el lector perdiera filas, esta cuenta no daría. Es el mismo checksum
     * que se le hace al extracto de Bancolombia.
     */
    val cuadra: Boolean
        get() = saldoFinal == null ||
            abs(saldoInicial + movimientos.sumOf { it.valor } - saldoFinal) < 0.05
}

/**
 * Lee el extracto en PDF de la Cuenta Nu.
 *
 * Aporta lo mismo que el de Bancolombia —el **saldo real**, que ninguna otra
 * fuente da— pero con dos particularidades del formato:
 *
 *  - **El 4x1000 va en su propia fila, sin fecha**, colgando del movimiento que
 *    lo causó. Se registra como movimiento aparte porque eso es lo que es: una
 *    salida de dinero más, y sin ella el saldo no cuadra.
 *  - **Las fechas no traen año** (`01 ago`): se deduce del periodo del extracto.
 */
object NuCuentaParser {

    private val MESES = mapOf(
        "ENE" to 1, "FEB" to 2, "MAR" to 3, "ABR" to 4, "MAY" to 5, "JUN" to 6,
        "JUL" to 7, "AGO" to 8, "SEP" to 9, "OCT" to 10, "NOV" to 11, "DIC" to 12,
    )

    /** `01 ago`, como vienen las fechas de los movimientos. */
    private val DIA_MES = Regex("""^(\d{1,2})\s+([A-Za-zÁÉÍÓÚáéíóú]{3,})\.?$""")

    /** `01 - 31 AGO 2026`, el periodo del encabezado. */
    private val PERIODO = Regex("""(\d{1,2})\s*[-–]\s*(\d{1,2})\s+([A-Za-zÁÉÍÓÚáéíóú]{3,})\.?\s+(\d{4})""")

    /**
     * Las filas de la tabla que cuelgan del movimiento anterior y no traen fecha.
     * Se listan a propósito: aceptar cualquier fila sin fecha metía en la tabla
     * los teléfonos del pie de página, que también parsean como número.
     */
    private val SIN_FECHA = listOf("Impuesto del 4x1000", "Rendimiento total de tu cuenta")

    fun reconoce(filas: List<List<String>>): Boolean {
        val plano = filas.flatten()
        val esDeNu = plano.any { it.contains("Nu Financiera") || it.contains("901.658.107") }
        val esCuenta = plano.any {
            it.equals("Nu Placa", ignoreCase = true) ||
                it.startsWith("Número de Cuenta", ignoreCase = true) ||
                it.startsWith("Dinero en tu Cuenta Nu", ignoreCase = true)
        }
        return esDeNu && esCuenta
    }

    fun leer(filas: List<List<String>>): ExtractoNuCuenta {
        if (filas.isEmpty()) throw ExtractoInvalidoException("El archivo está vacío")

        val cuenta = valorBajo(filas, "Número de Cuenta", "Numero de Cuenta")
            ?.filter { it.isDigit() }
            ?.takeIf { it.isNotEmpty() }

        val periodo = periodo(filas)

        // El signo lo da la etiqueta, no el `+` o el `-` que Nu imprime delante.
        fun resumen(vararg etiquetas: String) = abs(valorDe(filas, *etiquetas) ?: 0.0)

        return ExtractoNuCuenta(
            last4 = cuenta?.takeLast(4)?.takeIf { it.length == 4 },
            numeroCuenta = cuenta,
            desde = periodo?.first,
            hasta = periodo?.second,
            saldoInicial = resumen("Tu dinero al inicio del mes"),
            totalEntradas = resumen("Lo que entró a tu cuenta", "Lo que entro a tu cuenta"),
            totalSalidas = resumen("Lo que salió de tu cuenta", "Lo que salio de tu cuenta"),
            impuesto4x1000 = resumen("Impuesto del 4x1000"),
            costosRetiro = resumen("Costos por retiro"),
            rendimientos = resumen("Rendimiento total de tu cuenta"),
            saldoFinal = valorDe(filas, "Tu dinero a final del mes"),
            saldoCajitas = montoTrasEtiqueta(filas, "Dinero en tus cajitas") ?: 0.0,
            movimientos = leerMovimientos(filas, periodo),
        )
    }

    // --- Encabezado y resumen ------------------------------------------------

    /**
     * `01 - 31 AGO 2026`. El mes y el año son comunes a los dos extremos: Nu
     * siempre factura un mes calendario completo.
     */
    private fun periodo(filas: List<List<String>>): Pair<Long, Long>? {
        val celda = filas.flatten().firstNotNullOfOrNull { PERIODO.find(it) } ?: return null

        val primero = celda.groupValues[1].toIntOrNull() ?: return null
        val ultimo = celda.groupValues[2].toIntOrNull() ?: return null
        val mes = mesDe(celda.groupValues[3]) ?: return null
        val anio = celda.groupValues[4].toIntOrNull() ?: return null

        return runCatching {
            Pair(aEpoch(LocalDate.of(anio, mes, primero)), aEpoch(LocalDate.of(anio, mes, ultimo)))
        }.getOrNull()
    }

    /** El valor que acompaña a una etiqueta del resumen, en su misma fila. */
    private fun valorDe(filas: List<List<String>>, vararg etiquetas: String): Double? {
        for (fila in filas) {
            val col = fila.indexOfFirst { celda ->
                etiquetas.any { celda.trim().startsWith(it, ignoreCase = true) }
            }
            if (col < 0) continue

            val valor = (col + 1 until fila.size).firstNotNullOfOrNull {
                MoneyNormalizer.parse(fila[it])
            }
            if (valor != null) return valor
        }
        return null
    }

    /** El texto que va debajo de una etiqueta, en su misma columna. */
    private fun valorBajo(filas: List<List<String>>, vararg etiquetas: String): String? {
        filas.forEachIndexed { i, fila ->
            val col = fila.indexOfFirst { celda ->
                etiquetas.any { celda.trim().startsWith(it, ignoreCase = true) }
            }
            if (col < 0) return@forEachIndexed
            filas.getOrNull(i + 1)?.getOrNull(col)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    /**
     * El primer monto que aparece **después** de una etiqueta, aunque sea varias
     * filas más abajo.
     *
     * El bloque de "Dinero Disponible" es de dos columnas y el lector las
     * intercala: entre `Dinero en tus cajitas` y su saldo se cuelan filas de la
     * columna de al lado. Mirar solo la fila siguiente devolvía el valor ajeno.
     */
    private fun montoTrasEtiqueta(filas: List<List<String>>, etiqueta: String): Double? {
        val i = filas.indexOfFirst { fila ->
            fila.any { it.trim().startsWith(etiqueta, ignoreCase = true) }
        }
        if (i < 0) return null

        for (j in (i + 1)..minOf(i + 4, filas.lastIndex)) {
            val fila = filas[j]
            // Una fila de una sola celda que es un monto: el saldo del bloque.
            if (fila.size == 1) return MoneyNormalizer.parse(fila[0]) ?: continue
        }
        return null
    }

    // --- Movimientos ---------------------------------------------------------

    /**
     * Lee la tabla "Movimientos".
     *
     * Se arranca en su título y no desde el principio porque el resumen de la
     * primera página repite las mismas etiquetas —"Impuesto del 4x1000",
     * "Rendimiento total de tu cuenta"— con los totales del mes, y contarlos
     * como movimientos duplicaría el GMF entero.
     */
    private fun leerMovimientos(
        filas: List<List<String>>,
        periodo: Pair<Long, Long>?,
    ): List<MovimientoNuCuenta> {
        val inicio = filas.indexOfFirst { fila ->
            fila.size == 1 && fila[0].trim().equals("Movimientos", ignoreCase = true)
        }
        if (inicio < 0) return emptyList()

        val movimientos = mutableListOf<MovimientoNuCuenta>()
        var ultimaFecha: Long? = null

        for (fila in filas.drop(inicio + 1)) {
            val primera = fila.firstOrNull()?.trim().orEmpty()

            val fecha = fechaDiaMes(primera, periodo)
            val esColgante = fecha == null &&
                SIN_FECHA.any { primera.startsWith(it, ignoreCase = true) }
            if (fecha == null && !esColgante) continue

            if (fecha != null) ultimaFecha = fecha

            val descripcion = if (fecha != null) fila.getOrNull(1)?.trim() else primera
            if (descripcion.isNullOrBlank()) continue

            val valor = fila.drop(if (fecha != null) 2 else 1)
                .firstNotNullOfOrNull { MoneyNormalizer.parse(it) } ?: continue

            movimientos += MovimientoNuCuenta(
                // El rendimiento se paga a diario y Nu solo publica el total del
                // mes: se fecha al cierre, que es cuando queda consolidado.
                fecha = if (esRendimiento(descripcion)) periodo?.second ?: ultimaFecha ?: continue
                else ultimaFecha ?: continue,
                descripcion = descripcion,
                valor = valor,
            )
        }
        return movimientos
    }

    private fun esRendimiento(descripcion: String): Boolean =
        descripcion.startsWith("Rendimiento", ignoreCase = true)

    // --- Fechas --------------------------------------------------------------

    private fun mesDe(texto: String): Int? =
        MESES[texto.trim().trimEnd('.').take(3).uppercase(Locale.ROOT)]

    /**
     * `01 ago` -> epoch. El año no viene en la fila y se toma del periodo; si el
     * mes es posterior al del cierre, el movimiento es del año anterior.
     */
    private fun fechaDiaMes(texto: String, periodo: Pair<Long, Long>?): Long? {
        val m = DIA_MES.find(texto) ?: return null
        val dia = m.groupValues[1].toIntOrNull() ?: return null
        val mes = mesDe(m.groupValues[2]) ?: return null

        val cierre = periodo?.second?.let { fechaDe(it) } ?: LocalDate.now()
        val anio = if (mes > cierre.monthValue) cierre.year - 1 else cierre.year

        return runCatching { aEpoch(LocalDate.of(anio, mes, dia)) }.getOrNull()
    }

    private fun aEpoch(f: LocalDate): Long =
        f.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun fechaDe(epoch: Long): LocalDate =
        java.time.Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()
}
