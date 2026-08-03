package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Datos del encabezado del extracto. */
data class ExtractoCabecera(
    val last4: String?,
    val periodoInicio: Long?,
    val periodoFin: Long?,
    val pagarAntesDe: Long?,
    val pagoMinimo: Double,
    val pagoTotal: Double,
    val saldoAnterior: Double,
    val comprasDelMes: Double,
    val interesesCorrientes: Double,
    val interesesMora: Double,
    val otrosCargos: Double,
    val pagosAbonos: Double,
    val cupoTotal: Double?,
    val cupoDisponible: Double?,
    val tasaMensual: Double?,
    val tasaEfectivaAnual: Double?,
)

/** Una fila de la tabla "Movimientos durante el periodo". */
data class ExtractoMovimiento(
    val numeroAutorizacion: String?,
    val fecha: Long,
    val descripcion: String,
    val valor: Double,
    val cuotaActual: Int?,
    val cuotaTotal: Int?,
    val valorCuota: Double?,
    val interesMensual: Double?,
    val interesAnual: Double?,
    val saldoPendiente: Double?,
)

/** Lo que se debe en una moneda distinta al peso. No se convierte. */
data class DeudaEnMoneda(
    val moneda: String,
    val pagoTotal: Double,
    val pagoMinimo: Double,
)

data class ExtractoLeido(
    val cabecera: ExtractoCabecera,
    val movimientos: List<ExtractoMovimiento>,
    /**
     * Deuda en otras monedas, tal cual la reporta el banco.
     *
     * Una Amex con cupo en dolares trae dos hojas y hay que pagar las dos por
     * separado: convertir a pesos daria una cifra que el banco no cobra.
     */
    val enOtrasMonedas: List<DeudaEnMoneda> = emptyList(),
)

class ExtractoInvalidoException(mensaje: String) : Exception(mensaje)

/**
 * Lee el extracto en Excel de Bancolombia.
 *
 * Las filas se localizan por su etiqueta ("Pago mínimo", "Cupo total:") y no por
 * su número, porque el banco agrega y quita filas entre cortes. Los montos pasan
 * todos por [MoneyNormalizer]: el archivo mezcla `2,511,457.00` con `6.306.724,00`.
 */
object XlsxStatementParser {

    /** dd/MM/yyyy, el formato de la columna de fechas de los movimientos. */
    private val FORMATO_MOVIMIENTO = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    private val MESES = mapOf(
        "ene" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "ago" to 8, "sep" to 9, "set" to 9, "oct" to 10,
        "nov" to 11, "dic" to 12,
    )

    fun parse(input: InputStream): ExtractoLeido = leerLibro(XlsxReader.leerHojas(input))

    /**
     * Combina las hojas de un mismo extracto.
     *
     * La hoja de PESOS manda: es la que trae la deuda que se paga en pesos. Las
     * demas monedas se conservan aparte, sin convertir. Leer solo la primera hoja
     * daba el Amex entero en ceros, porque su hoja de DOLARES esta vacia.
     */
    internal fun leerLibro(hojas: List<Hoja>): ExtractoLeido {
        if (hojas.isEmpty()) throw ExtractoInvalidoException("El archivo esta vacio")

        val principal = hojas.firstOrNull { esDePesos(it.filas) } ?: hojas.first()
        val leido = leer(principal.filas)

        val otras = hojas
            .filter { it !== principal }
            .mapNotNull { hoja ->
                val moneda = monedaDe(hoja.filas) ?: hoja.nombre
                val cab = runCatching { leer(hoja.filas).cabecera }.getOrNull() ?: return@mapNotNull null
                // Una hoja en ceros no aporta: solo haria ruido.
                if (cab.pagoTotal == 0.0 && cab.pagoMinimo == 0.0) return@mapNotNull null
                DeudaEnMoneda(moneda = moneda, pagoTotal = cab.pagoTotal, pagoMinimo = cab.pagoMinimo)
            }

        return leido.copy(enOtrasMonedas = otras)
    }

    private fun monedaDe(filas: List<List<String>>): String? =
        filas.firstOrNull { it.getOrNull(0)?.trim()?.startsWith("Moneda", ignoreCase = true) == true }
            ?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }

    private fun esDePesos(filas: List<List<String>>): Boolean =
        monedaDe(filas)?.uppercase(Locale.ROOT)?.startsWith("PESO") == true

    /** Variante para cuando las filas ya se leyeron (p. ej. para detectar el formato). */
    internal fun leer(filas: List<List<String>>): ExtractoLeido {
        if (filas.isEmpty()) throw ExtractoInvalidoException("El archivo está vacío")

        val cabecera = leerCabecera(filas)
        val movimientos = leerMovimientos(filas)

        if (cabecera.last4 == null && movimientos.isEmpty()) {
            throw ExtractoInvalidoException(
                "No se reconoció el formato: no se encontró ni la tarjeta ni los movimientos"
            )
        }

        return ExtractoLeido(cabecera, movimientos)
    }

    private fun List<String>.celda(i: Int): String = getOrNull(i).orEmpty()

    /**
     * Busca la primera fila cuya columna [col] empiece por alguna de las [etiquetas]
     * y devuelve el texto de la columna [colValor].
     */
    private fun List<List<String>>.valorDe(
        vararg etiquetas: String,
        col: Int = 0,
        colValor: Int = 1,
    ): String? {
        val fila = firstOrNull { f ->
            val texto = f.celda(col).lowercase(Locale.ROOT)
            etiquetas.any { texto.startsWith(it.lowercase(Locale.ROOT)) }
        }
        return fila?.celda(colValor)?.takeIf { it.isNotBlank() }
    }

    private fun leerCabecera(filas: List<List<String>>): ExtractoCabecera {
        // "************5678" -> "5678"
        val last4 = filas.valorDe("Información de la Tarjeta", "Informacion de la Tarjeta")
            ?.filter { it.isDigit() }
            ?.takeLast(4)
            ?.takeIf { it.length == 4 }

        // "Periodo facturado: | 15 jun | 15 jul. 2026" — el año solo aparece al final,
        // así que la fecha de inicio se arma con el año de la fecha de corte.
        val periodoFinTexto = filas.valorDe("Periodo facturado", colValor = 2)
        val periodoFin = periodoFinTexto?.let { parseFechaLarga(it) }
        val periodoInicio = filas.valorDe("Periodo facturado", colValor = 1)
            ?.let { parseFechaCorta(it, periodoFin) }

        val pagarAntesDe = filas.valorDe("Pagar antes de")?.let { parseFechaLarga(it) }

        // Los totales del resumen viven en las columnas D/E, no en A/B.
        fun resumen(vararg etiquetas: String) =
            MoneyNormalizer.parse(filas.valorDe(*etiquetas, col = 3, colValor = 4)) ?: 0.0

        return ExtractoCabecera(
            last4 = last4,
            periodoInicio = periodoInicio,
            periodoFin = periodoFin,
            pagarAntesDe = pagarAntesDe,
            pagoMinimo = MoneyNormalizer.parse(filas.valorDe("Pago mínimo", "Pago minimo")) ?: 0.0,
            pagoTotal = MoneyNormalizer.parse(filas.valorDe("Pago total")) ?: 0.0,
            saldoAnterior = resumen("+ Saldo anterior", "Saldo anterior"),
            comprasDelMes = resumen("+ Compras del mes", "Compras del mes"),
            interesesCorrientes = resumen("+ Intereses corrientes", "Intereses corrientes"),
            interesesMora = resumen("+ Intereses de mora", "Intereses de mora"),
            otrosCargos = resumen("+ Otros cargos", "Otros cargos"),
            pagosAbonos = resumen("(-) Pagos / abonos", "(-) Pagos"),
            cupoTotal = MoneyNormalizer.parse(filas.valorDe("Cupo total")),
            cupoDisponible = MoneyNormalizer.parse(filas.valorDe("Cupo disponible")),
            // La tasa de compras a cuotas es la que aplica a la deuda diferida.
            tasaMensual = MoneyNormalizer.parsePorcentaje(
                filas.valorDe("Compra 2", "Compra 2 - 36 meses", colValor = 1)
            ),
            tasaEfectivaAnual = MoneyNormalizer.parsePorcentaje(
                filas.valorDe("Compra 2", "Compra 2 - 36 meses", colValor = 2)
            ),
        )
    }

    /**
     * Recorre todas las filas quedándose con las que tienen forma de movimiento.
     *
     * El extracto repite el bloque "Movimientos durante el periodo" con sus
     * encabezados varias veces; en vez de seguir esa estructura se detecta cada
     * fila por su contenido: columna B con fecha dd/MM/yyyy y columna D con monto.
     */
    private fun leerMovimientos(filas: List<List<String>>): List<ExtractoMovimiento> =
        filas.mapNotNull { fila ->
            val fecha = parseFechaMovimiento(fila.celda(1)) ?: return@mapNotNull null
            val valor = MoneyNormalizer.parse(fila.celda(3)) ?: return@mapNotNull null
            val descripcion = fila.celda(2).takeIf { it.isNotBlank() } ?: return@mapNotNull null

            val (cuotaActual, cuotaTotal) = parseCuotas(fila.celda(4))

            ExtractoMovimiento(
                numeroAutorizacion = fila.celda(0).takeIf { it.isNotBlank() },
                fecha = fecha,
                descripcion = descripcion,
                valor = valor,
                cuotaActual = cuotaActual,
                cuotaTotal = cuotaTotal,
                valorCuota = MoneyNormalizer.parse(fila.celda(5)),
                interesMensual = MoneyNormalizer.parsePorcentaje(fila.celda(6)),
                interesAnual = MoneyNormalizer.parsePorcentaje(fila.celda(7)),
                saldoPendiente = MoneyNormalizer.parse(fila.celda(8)),
            )
        }

    /** "5/36" -> (5, 36). Vacío o "1/1" sin diferir devuelve nulos coherentes. */
    private fun parseCuotas(texto: String): Pair<Int?, Int?> {
        val partes = texto.split("/")
        if (partes.size != 2) return null to null
        val actual = partes[0].trim().toIntOrNull()
        val total = partes[1].trim().toIntOrNull()
        return actual to total
    }

    private fun aEpoch(fecha: LocalDate): Long =
        fecha.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun parseFechaMovimiento(texto: String): Long? = runCatching {
        aEpoch(LocalDate.parse(texto.trim(), FORMATO_MOVIMIENTO))
    }.getOrNull()

    /** "15 jul. 2026" o "ago. 03, 2026" -> epoch millis. */
    private fun parseFechaLarga(texto: String): Long? {
        val limpio = texto.lowercase(Locale.ROOT).replace(".", " ").replace(",", " ")
        val tokens = limpio.split(Regex("""\s+""")).filter { it.isNotBlank() }

        val mes = tokens.firstNotNullOfOrNull { t -> MESES[t.take(3)] } ?: return null
        val anio = tokens.firstOrNull { it.length == 4 && it.all(Char::isDigit) }
            ?.toIntOrNull() ?: return null
        val dia = tokens.firstOrNull { it.length <= 2 && it.all(Char::isDigit) }
            ?.toIntOrNull() ?: return null

        return runCatching { aEpoch(LocalDate.of(anio, mes, dia)) }.getOrNull()
    }

    /** "15 jun" sin año: toma el año de la fecha de corte. */
    private fun parseFechaCorta(texto: String, referencia: Long?): Long? {
        if (referencia == null) return null
        val anio = java.time.Instant.ofEpochMilli(referencia)
            .atZone(ZoneId.systemDefault()).year
        return parseFechaLarga("$texto $anio")
    }
}
