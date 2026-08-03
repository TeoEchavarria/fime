package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Un movimiento del extracto de cuenta de ahorros. */
data class MovimientoAhorros(
    val fecha: Long,
    val descripcion: String,
    /** Positivo entra, negativo sale. */
    val valor: Double,
    /** Saldo de la cuenta después del movimiento, según el banco. */
    val saldo: Double?,
)

data class ExtractoAhorros(
    val last4: String?,
    val numeroCuenta: String?,
    val desde: Long?,
    val hasta: Long?,
    val saldoAnterior: Double,
    val totalAbonos: Double,
    val totalCargos: Double,
    /** Saldo real al cierre. Es el único dato que da el saldo verdadero. */
    val saldoActual: Double?,
    val intereses: Double,
    val movimientos: List<MovimientoAhorros>,
)

/**
 * Lee el extracto de cuenta de ahorros de Bancolombia.
 *
 * Aporta algo que ninguna otra fuente da: el **saldo real** de la cuenta. Los SMS
 * solo informan movimientos sueltos, así que sin este extracto el saldo de una
 * cuenta es incalculable.
 *
 * Particularidades del formato:
 *  - **Las fechas no traen año** (`1/01`): se deduce del periodo del extracto.
 *  - El bloque de encabezados se repite cada página y hay que saltarlo.
 *  - Los montos usan coma de miles y punto decimal (`2,436,826.53`).
 */
object CuentaAhorrosParser {

    private const val COL_FECHA = 0
    private const val COL_DESCRIPCION = 1

    fun reconoce(filas: List<List<String>>): Boolean =
        filas.any { fila ->
            fila.any {
                val t = it.uppercase(Locale.ROOT)
                t.startsWith("CUENTA DE AHORROS") || t.startsWith("SALDO PROMEDIO")
            }
        }

    fun parse(input: java.io.InputStream): ExtractoAhorros =
        leer(XlsxReader.leerPrimeraHoja(input))

    internal fun leer(filas: List<List<String>>): ExtractoAhorros {
        if (filas.isEmpty()) throw ExtractoInvalidoException("El archivo está vacío")

        // El Excel dice "NRO CUENTA"; el PDF, "NÚMERO".
        val cuenta = valorBajoEtiqueta(filas, "NRO CUENTA", "NÚMERO", "NUMERO")
        val desde = valorBajoEtiqueta(filas, "DESDE")?.let { parseFechaCompleta(it) }
        val hasta = valorBajoEtiqueta(filas, "HASTA")?.let { parseFechaCompleta(it) }

        fun resumen(vararg etiquetas: String) =
            MoneyNormalizer.parse(valorBajoEtiqueta(filas, *etiquetas))

        return ExtractoAhorros(
            last4 = cuenta?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.length == 4 },
            numeroCuenta = cuenta,
            desde = desde,
            hasta = hasta,
            saldoAnterior = resumen("SALDO ANTERIOR") ?: 0.0,
            totalAbonos = resumen("TOTAL ABONOS") ?: 0.0,
            totalCargos = resumen("TOTAL CARGOS") ?: 0.0,
            saldoActual = resumen("SALDO ACTUAL"),
            intereses = resumen("INTERESES", "VALOR INTERESES PAGADOS") ?: 0.0,
            movimientos = leerMovimientos(filas, desde, hasta),
        )
    }

    /**
     * Busca el valor de una etiqueta sin asumir dónde está.
     *
     * El mismo extracto usa dos disposiciones según el formato: en Excel los
     * títulos van en una fila y los valores en la siguiente; en PDF la etiqueta
     * y su valor comparten fila (`NÚMERO | 10012345678`). Se prueban ambas.
     */
    private fun valorBajoEtiqueta(filas: List<List<String>>, vararg etiquetas: String): String? {
        filas.forEachIndexed { i, fila ->
            val col = fila.indexOfFirst { celda ->
                val t = celda.trim().trimEnd(':').uppercase(Locale.ROOT)
                etiquetas.any { t == it.uppercase(Locale.ROOT) }
            }
            if (col < 0) return@forEachIndexed

            // A la derecha solo sirve lo que PAREZCA un valor. En el PDF la fila
            // es `SALDO ANTERIOR | $ | 772,977.98`, así que hay que saltarse el
            // símbolo de moneda; en el Excel a la derecha va OTRA etiqueta
            // (`SALDO ANTERIOR | TOTAL ABONOS | …`) y el valor está debajo.
            // Contar celdas no distingue los dos casos: ambos traen tres o más.
            val derecha = (col + 1 until fila.size)
                .map { fila[it].trim() }
                .firstOrNull { pareceValor(it) }

            val valor = derecha
                ?: filas.getOrNull(i + 1)?.getOrNull(col)?.takeIf { it.isNotBlank() }
            if (valor != null) return valor
        }
        return null
    }

    /**
     * Se detectan por su forma —fecha d/MM, un valor y un saldo— y no por su
     * posición, porque el bloque de encabezados se repite en cada página.
     */
    private fun leerMovimientos(
        filas: List<List<String>>,
        desde: Long?,
        hasta: Long?,
    ): List<MovimientoAhorros> = filas.mapNotNull { fila ->
        val diaMes = fila.getOrNull(COL_FECHA)?.trim().orEmpty()
        val fecha = parseDiaMes(diaMes, desde, hasta) ?: return@mapNotNull null

        val descripcion = fila.getOrNull(COL_DESCRIPCION)?.trim()
            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null

        // El valor y el saldo son los dos últimos números de la fila. Buscarlos
        // así —y no en columnas fijas— permite leer el mismo extracto en Excel
        // (que deja vacías SUCURSAL y DCTO.) y en PDF (que omite esas celdas).
        val numeros = fila.drop(2).mapNotNull { MoneyNormalizer.parse(it) }
        val valor = when (numeros.size) {
            0 -> return@mapNotNull null
            1 -> numeros[0]
            else -> numeros[numeros.size - 2]
        }

        MovimientoAhorros(
            fecha = fecha,
            descripcion = descripcion,
            valor = valor,
            saldo = if (numeros.size >= 2) numeros.last() else null,
        )
    }

    private val FECHA_SUELTA = Regex("""\d{2,4}/\d{1,2}/\d{1,4}""")

    /** Un número o una fecha; nunca otra etiqueta. */
    private fun pareceValor(texto: String): Boolean {
        if (texto.isBlank()) return false
        // El símbolo de moneda va en su propia celda y no es el valor.
        if (texto.all { !it.isLetterOrDigit() }) return false
        return MoneyNormalizer.parse(texto) != null || FECHA_SUELTA.matches(texto)
    }

    private fun aEpoch(f: LocalDate): Long =
        f.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** `2026/03/31` -> epoch. */
    internal fun parseFechaCompleta(texto: String): Long? {
        val partes = texto.trim().split("/")
        if (partes.size != 3) return null
        return runCatching {
            aEpoch(
                LocalDate.of(
                    partes[0].toInt(),
                    partes[1].toInt(),
                    partes[2].toInt(),
                )
            )
        }.getOrNull()
    }

    /**
     * `1/01` -> 1 de enero. El año no viene en la fila, así que se deduce del
     * periodo: los meses anteriores al mes inicial pertenecen al año final.
     *
     * En un extracto que va de dic-2025 a mar-2026, un `31/12` es de 2025 y un
     * `1/01` es de 2026.
     */
    internal fun parseDiaMes(texto: String, desde: Long?, hasta: Long?): Long? {
        val partes = texto.split("/")
        if (partes.size != 2) return null

        val dia = partes[0].trim().toIntOrNull() ?: return null
        val mes = partes[1].trim().toIntOrNull() ?: return null
        if (dia !in 1..31 || mes !in 1..12) return null

        val inicio = desde?.let { fechaDe(it) }
        val fin = hasta?.let { fechaDe(it) }

        val anio = when {
            inicio == null && fin == null -> LocalDate.now().year
            inicio == null -> fin!!.year
            fin == null -> inicio.year
            // El periodo cabe en 12 meses: si el mes es anterior al de inicio,
            // ya pasó el cambio de año.
            mes >= inicio.monthValue -> inicio.year
            else -> fin.year
        }

        return runCatching { aEpoch(LocalDate.of(anio, mes, dia)) }.getOrNull()
    }

    private fun fechaDe(epoch: Long): LocalDate =
        java.time.Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()
}
