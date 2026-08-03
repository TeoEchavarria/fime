package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Una fila del archivo "Movimientos tus tarjetas" que exporta la sucursal virtual.
 */
data class MovimientoExportado(
    val fecha: Long,
    val descripcion: String,
    /** Corte en el que se facturó. `null` si todavía no ha entrado a ninguno. */
    val fechaCorte: Long?,
    val valor: Double,
    val moneda: String,
    val cuotas: Int?,
) {
    /**
     * Compra que aún no ha entrado a un corte.
     *
     * Es la distinción clave del archivo: mientras no se facture, el banco permite
     * cambiarle el número de cuotas, así que son las únicas deudas sobre las que
     * el optimizador puede actuar.
     */
    val esActiva: Boolean get() = fechaCorte == null && valor > 0

    /**
     * Cuántas cuotas ya se cobraron.
     *
     * El archivo no lo trae: [fechaCorte] es el **último** corte en que apareció
     * la compra, igual para todas las facturadas, así que hay que contar los
     * cortes mensuales que van desde la compra.
     *
     * Suponer 0 —tratar cada diferida como recién comprada— era lo que hacía que
     * una compra de enero a 42 cuotas apareciera con las 42 pendientes.
     */
    val cuotasFacturadas: Int
        get() {
            val corte = fechaCorte ?: return 0
            return MovimientosParser.cortesEntre(fecha, corte)
        }

    /** Cuota que va corriendo, 1 si todavía no ha entrado a ningún corte. */
    val cuotaActual: Int get() = cuotasFacturadas + 1
}

/**
 * Lee el export de movimientos de la sucursal virtual de Bancolombia.
 *
 * Es un tercer formato, distinto al extracto de tarjeta y al de crédito:
 *  - Las fechas son **seriales de Excel** (46231), no texto.
 *  - La fecha de corte llega como `NaN` cuando el movimiento aún no se facturó.
 *  - El archivo **no dice a qué tarjeta pertenece**, así que el instrumento lo
 *    tiene que indicar quien importa.
 */
object MovimientosParser {

    /** Excel cuenta los días desde el 30/12/1899 (incluye su famoso bug de 1900). */
    private val EPOCA_EXCEL: LocalDate = LocalDate.of(1899, 12, 30)

    private const val COL_FECHA = 0
    private const val COL_DESCRIPCION = 1
    private const val COL_CORTE = 2
    private const val COL_VALOR = 3
    private const val COL_MONEDA = 4
    private const val COL_CUOTAS = 5

    fun reconoce(filas: List<List<String>>): Boolean {
        val encabezado = filas.firstOrNull { fila ->
            fila.any { it.trim().equals("Descripción", ignoreCase = true) }
        } ?: return false

        val textos = encabezado.map { it.trim().lowercase(Locale.ROOT) }
        return textos.any { it.startsWith("fecha") } && textos.any { it.startsWith("cuotas") }
    }

    fun parse(input: java.io.InputStream): List<MovimientoExportado> =
        leer(XlsxReader.leerPrimeraHoja(input))

    internal fun leer(filas: List<List<String>>): List<MovimientoExportado> =
        filas.mapNotNull { fila ->
            val fecha = fechaSerial(fila.getOrNull(COL_FECHA)) ?: return@mapNotNull null
            val descripcion = fila.getOrNull(COL_DESCRIPCION)?.trim()
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val valor = MoneyNormalizer.parse(fila.getOrNull(COL_VALOR)) ?: return@mapNotNull null

            MovimientoExportado(
                fecha = fecha,
                descripcion = descripcion,
                fechaCorte = fechaSerial(fila.getOrNull(COL_CORTE)),
                valor = valor,
                moneda = fila.getOrNull(COL_MONEDA)?.trim()?.takeIf { it.isNotBlank() } ?: "COP",
                cuotas = fila.getOrNull(COL_CUOTAS)?.trim()?.toIntOrNull()?.takeIf { it > 0 },
            )
        }

    /**
     * Días entre la compra y el corte que la alcanza a facturar.
     *
     * Calibrado con los datos reales de la Visa *5678: en el corte del 15 jul 2026
     * entraron compras hasta el 13 jul, pero las del 14 y 15 jul quedaron sin
     * facturar. El corte cierra unos días antes de la fecha que publica.
     */
    private const val DIAS_DE_CIERRE = 2L

    /**
     * Cuántos cortes mensuales facturaron una compra, contando el último.
     *
     * Una compra del 12 jun que aparece en el corte del 15 jul ya pagó dos cuotas:
     * la del corte de junio y la de julio.
     */
    internal fun cortesEntre(compra: Long, ultimoCorte: Long): Int {
        val zona = ZoneId.systemDefault()
        val fechaCompra = java.time.Instant.ofEpochMilli(compra).atZone(zona).toLocalDate()
        val fechaCorte = java.time.Instant.ofEpochMilli(ultimoCorte).atZone(zona).toLocalDate()

        if (fechaCorte.isBefore(fechaCompra)) return 0

        // Comprar justo antes del cierre empuja la primera cuota al mes siguiente.
        val efectiva = fechaCompra.plusDays(DIAS_DE_CIERRE)
        val meses = java.time.temporal.ChronoUnit.MONTHS.between(efectiva, fechaCorte)

        return (meses + 1).coerceAtLeast(1).toInt()
    }

    /**
     * Convierte un serial de Excel a epoch millis.
     *
     * Devuelve null para `NaN`, que es como el banco marca un movimiento que
     * todavía no entró a ningún corte.
     */
    internal fun fechaSerial(texto: String?): Long? {
        val limpio = texto?.trim() ?: return null
        if (limpio.isEmpty() || limpio.equals("NaN", ignoreCase = true)) return null

        val dias = limpio.toDoubleOrNull() ?: return null
        if (dias <= 0) return null

        // La parte decimal es la hora del día (0.2083… = 05:00). El export de
        // cuentas la incluye; el de tarjetas no.
        val enteros = dias.toLong()
        val segundosDelDia = ((dias - enteros) * 86_400).toLong()

        return runCatching {
            EPOCA_EXCEL.plusDays(enteros)
                .atStartOfDay(ZoneId.systemDefault())
                .plusSeconds(segundosDelDia)
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
