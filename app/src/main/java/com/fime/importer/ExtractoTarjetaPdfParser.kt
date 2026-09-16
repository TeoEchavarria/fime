package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Lee el **resumen** del extracto de tarjeta de Bancolombia cuando viene en PDF.
 *
 * Los movimientos de este PDF ya los entiende [XlsxStatementParser] —su tabla
 * tiene las mismas columnas que la del Excel—, así que aquí solo se resuelve la
 * cabecera, que es lo que cambia por completo entre los dos formatos.
 *
 * **Por qué no se puede leer por posición.** El resumen se maqueta en dos
 * columnas que el lector entrelaza al reconstruir las filas: "Pagar antes de:"
 * y "Pago mínimo:" comparten fila, y sus valores aparecen dos filas más abajo
 * con otra etiqueta en medio. Buscar "el valor que sigue a la etiqueta" le
 * asigna al pago mínimo el cupo total.
 *
 * **Lo que sí es firme** son las líneas del desglose, donde etiqueta y valor van
 * juntos (`+ Saldo anterior | $ | 4.910.661,23`). Así que el pago total y el
 * mínimo **se derivan sumando sus propios componentes**, que es justo como el
 * banco los construye, y después se comprueba que la cifra derivada aparezca
 * impresa en el documento. En el corte de septiembre de 2026 las dos cuadran al
 * peso: $4.634.360 y $1.154.666.
 */
object ExtractoTarjetaPdfParser {

    private val MESES = mapOf(
        "ene" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "ago" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dic" to 12,
    )

    /** `*********3480`, con el número de la tarjeta al final. */
    private val LAST4 = Regex("""Tarjeta:?\s*\**\s*\*(\d{4})""", RegexOption.IGNORE_CASE)

    /** `17 ago - 15 sep. 2026`: el periodo facturado, con el año solo al final. */
    private val PERIODO = Regex(
        """(\d{1,2})\s+([a-záéíóú]{3,4})\.?\s*[-–]\s*(\d{1,2})\s+([a-záéíóú]{3,4})\.?\s+(\d{4})""",
        RegexOption.IGNORE_CASE,
    )

    /** `oct. 05, 2026`: la fecha límite de pago. */
    private val FECHA_PAGO = Regex(
        """([a-záéíóú]{3,4})\.?\s+(\d{1,2}),\s*(\d{4})""",
        RegexOption.IGNORE_CASE,
    )

    /** `2.1593%` en la tabla de tasas. */
    private val PORCENTAJE = Regex("""([\d.,]+)\s*%""")

    fun reconoce(filas: List<List<String>>): Boolean {
        val plano = filas.flatten()
        val esDeTarjeta = plano.any { it.startsWith("Información de la Tarjeta", true) }
        val tieneResumen = plano.any {
            it.startsWith("Detalle del pago mínimo", true) ||
                it.startsWith("Resumen saldo total", true)
        }
        return esDeTarjeta && tieneResumen
    }

    fun leer(filas: List<List<String>>): ExtractoCabecera {
        val periodo = buscarPeriodo(filas)

        val saldoAnterior = valor(filas, "Saldo anterior") ?: 0.0
        val comprasDelMes = valor(filas, "Compras del mes") ?: 0.0
        val avances = valor(filas, "Avances") ?: 0.0
        val interesesCorrientes = valor(filas, "Intereses corrientes") ?: 0.0
        val interesesMora = valor(filas, "Intereses de mora") ?: 0.0
        val otrosCargos = valor(filas, "Otros cargos") ?: 0.0
        val pagosAbonos = valor(filas, "Pagos / abonos", "Pagos/abonos") ?: 0.0
        val saldoAFavor = valor(filas, "Saldo a favor") ?: 0.0

        // El desglose del mínimo. "Cuota transacciones" sale dos veces —las del
        // mes y las de cortes anteriores— y el banco parte el rótulo, así que se
        // suman todas sus apariciones en vez de buscar la etiqueta larga.
        val cuotaTransacciones = valores(filas, "Cuota transacciones").sum()
        val cuotaAvances = valor(filas, "Cuota avances") ?: 0.0
        val enMora = valor(filas, "En mora") ?: 0.0
        val aFavor = valor(filas, "A favor") ?: 0.0

        val pagoTotal = saldoAnterior + comprasDelMes + avances +
            interesesCorrientes + interesesMora + otrosCargos - pagosAbonos - saldoAFavor

        val pagoMinimo = cuotaTransacciones + cuotaAvances +
            interesesCorrientes + interesesMora + otrosCargos + enMora - aFavor

        val tasas = tasaDiferida(filas)

        return ExtractoCabecera(
            last4 = filas.flatten().firstNotNullOfOrNull { LAST4.find(it) }?.groupValues?.get(1),
            periodoInicio = periodo?.first,
            periodoFin = periodo?.second,
            pagarAntesDe = buscarFechaDePago(filas),
            pagoMinimo = pagoMinimo,
            pagoTotal = pagoTotal,
            saldoAnterior = saldoAnterior,
            comprasDelMes = comprasDelMes,
            interesesCorrientes = interesesCorrientes,
            interesesMora = interesesMora,
            otrosCargos = otrosCargos,
            pagosAbonos = pagosAbonos,
            cupoTotal = valor(filas, "Cupo total"),
            cupoDisponible = valor(filas, "Disponible"),
            tasaMensual = tasas?.first,
            tasaEfectivaAnual = tasas?.second,
        )
    }

    /**
     * ¿La cifra derivada aparece impresa en el documento?
     *
     * Es la comprobación de que sumar los componentes reprodujo lo que el banco
     * cobra. Se compara al peso porque el extracto imprime redondeado.
     */
    fun apareceImpreso(filas: List<List<String>>, valor: Double): Boolean {
        val buscado = valor.roundToLong()
        return filas.flatten().any { celda ->
            val n = MoneyNormalizer.parse(celda) ?: return@any false
            abs(n.roundToLong() - buscado) <= 1
        }
    }

    // --- Lectura del desglose ------------------------------------------------

    /**
     * Todos los valores rotulados con esta etiqueta, en orden.
     *
     * El valor es el primer número que sigue a la etiqueta **en su misma fila**:
     * el banco escribe `+ Saldo anterior | $ | 4.910.661,23`, con el símbolo de
     * moneda en su propia celda. Una fila puede traer dos bloques distintos
     * (`(-) Pagos / abonos | $ | 1.403.762 | + Intereses de mora | $ | 0`), y por
     * eso se busca hacia adelante desde cada etiqueta y no desde el principio.
     */
    private fun valores(filas: List<List<String>>, vararg etiquetas: String): List<Double> {
        val encontrados = mutableListOf<Double>()
        for (fila in filas) {
            fila.forEachIndexed { i, celda ->
                if (!esEtiqueta(celda, etiquetas)) return@forEachIndexed
                val v = (i + 1 until fila.size).firstNotNullOfOrNull { MoneyNormalizer.parse(fila[it]) }
                if (v != null) encontrados += v
            }
        }
        return encontrados
    }

    private fun valor(filas: List<List<String>>, vararg etiquetas: String): Double? =
        valores(filas, *etiquetas).firstOrNull()

    /**
     * La etiqueta, ignorando los signos con que el banco la adorna.
     *
     * Escribe `+ Saldo anterior`, `(-) Pagos / abonos` y `(+) En mora`: el signo
     * lo da el concepto, no ese prefijo, así que se recorta antes de comparar.
     */
    private fun esEtiqueta(celda: String, etiquetas: Array<out String>): Boolean {
        val limpio = celda.trim().trimStart('+', '-', '(', ')', ' ').trimEnd(':', ' ')
        return etiquetas.any { limpio.equals(it, ignoreCase = true) }
    }

    // --- Fechas y tasas ------------------------------------------------------

    /** `17 ago - 15 sep. 2026`. El año va solo al final y vale para los dos extremos. */
    private fun buscarPeriodo(filas: List<List<String>>): Pair<Long, Long>? {
        val m = filas.map { it.joinToString(" ") }.firstNotNullOfOrNull { PERIODO.find(it) }
            ?: return null

        val anio = m.groupValues[5].toIntOrNull() ?: return null
        val mesFin = mes(m.groupValues[4]) ?: return null
        val mesInicio = mes(m.groupValues[2]) ?: return null
        val diaInicio = m.groupValues[1].toIntOrNull() ?: return null
        val diaFin = m.groupValues[3].toIntOrNull() ?: return null

        // Un periodo que cruza diciembre empieza el año anterior.
        val anioInicio = if (mesInicio > mesFin) anio - 1 else anio

        return runCatching {
            Pair(
                aEpoch(LocalDate.of(anioInicio, mesInicio, diaInicio)),
                aEpoch(LocalDate.of(anio, mesFin, diaFin)),
            )
        }.getOrNull()
    }

    /** `oct. 05, 2026`. */
    private fun buscarFechaDePago(filas: List<List<String>>): Long? {
        val m = filas.map { it.joinToString(" ") }.firstNotNullOfOrNull { FECHA_PAGO.find(it) }
            ?: return null
        val mes = mes(m.groupValues[1]) ?: return null
        val dia = m.groupValues[2].toIntOrNull() ?: return null
        val anio = m.groupValues[3].toIntOrNull() ?: return null
        return runCatching { aEpoch(LocalDate.of(anio, mes, dia)) }.getOrNull()
    }

    /**
     * La tasa de las compras diferidas, en tanto por uno.
     *
     * Se toma la de `Compra 2 - 36 cuotas` y **no** la de una cuota, que va al
     * 0 %: la del producto solo se usa como respaldo para lo que llega sin tasa
     * propia, y ahí lo prudente es suponer la que sí cobra.
     */
    private fun tasaDiferida(filas: List<List<String>>): Pair<Double, Double>? {
        val fila = filas.firstOrNull { f ->
            f.any { it.contains("Compra 2", ignoreCase = true) }
        } ?: return null

        val porcentajes = fila.mapNotNull { PORCENTAJE.find(it)?.groupValues?.get(1) }
            .mapNotNull { MoneyNormalizer.parsePorcentaje(it) }

        val mensual = porcentajes.getOrNull(0) ?: return null
        return Pair(mensual, porcentajes.getOrNull(1) ?: 0.0)
    }

    private fun mes(texto: String): Int? =
        MESES[texto.trim().trimEnd('.').lowercase(Locale.ROOT)]

    private fun aEpoch(f: LocalDate): Long =
        f.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
