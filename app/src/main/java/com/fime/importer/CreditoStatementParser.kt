package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Datos de un extracto de crédito con cuota fija (libre inversión, vehículo, consumo).
 *
 * A diferencia de la tarjeta no hay movimientos ni cupo: hay un capital que se
 * amortiza y una cuota mensual compuesta por capital, intereses y seguros.
 */
data class ExtractoCredito(
    /** Últimos 4 dígitos del número de obligación. */
    val last4: String?,
    val numeroObligacion: String?,
    val fechaCorte: Long?,
    val fechaPago: Long?,
    val fechaDesembolso: Long?,
    val fechaUltimoPago: Long?,

    /** Total a pagar este mes (capital + intereses + seguros + otros). */
    val cuotaTotal: Double,
    val abonoCapital: Double,
    val interesCorriente: Double,
    val interesMora: Double,
    val seguroVida: Double,
    val otrosConceptos: Double,

    /** Deuda total incluyendo intereses ya causados. */
    val saldoCredito: Double?,

    /** Capital pendiente: la base sobre la que se amortiza. */
    val saldoCapital: Double?,

    val valorInicial: Double?,

    /** Tasa efectiva anual en tanto por uno (14.43 % → 0.1443). */
    val tasaEfectivaAnual: Double?,
    val tasaMoraEfectivaAnual: Double?,

    val cuotaNumero: Int?,
    val cuotasEnMora: Int?,
)

/**
 * Lee el extracto de crédito de Bancolombia.
 *
 * Igual que en el de tarjeta, las filas se localizan por su etiqueta. Dos cosas
 * cambian respecto a aquel formato y por eso hay un parser aparte:
 *
 *  - **Las fechas van en M/d/yyyy** (`1/22/2026` es 22 de enero), no en dd/MM/yyyy.
 *  - **Los montos usan punto decimal sin separador de miles** (`296611.00`, `.00`).
 */
object CreditoStatementParser {

    fun parse(input: java.io.InputStream): ExtractoCredito {
        val filas = XlsxReader.leerPrimeraHoja(input)
        if (filas.isEmpty()) throw ExtractoInvalidoException("El archivo está vacío")
        return leer(filas)
    }

    /** ¿Estas filas corresponden a un extracto de crédito? */
    fun reconoce(filas: List<List<String>>): Boolean =
        filas.any { fila ->
            fila.any { celda ->
                val t = celda.uppercase(Locale.ROOT)
                t.startsWith("SALDO DE CRÉDITO") ||
                    t.startsWith("SALDO DE CREDITO") ||
                    t.startsWith("INFORMACIÓN DEL CRÉDITO") ||
                    t.startsWith("INFORMACION DEL CREDITO")
            }
        }

    internal fun leer(filas: List<List<String>>): ExtractoCredito {
        val obligacion = buscar(filas, "OBLIGACIÓN", "OBLIGACION")

        // El detalle tiene 3 columnas: concepto | abono anterior | cuota a pagar.
        // Interesa la cuota a pagar (columna 2), que es lo que se debe este mes.
        fun cuota(vararg etiquetas: String) =
            MoneyNormalizer.parse(valorDe(filas, *etiquetas, colValor = 2)) ?: 0.0

        fun dato(vararg etiquetas: String) =
            MoneyNormalizer.parse(buscar(filas, *etiquetas))

        val tasaEa = MoneyNormalizer.parsePorcentaje(
            buscar(filas, "TASA DE INTERÉS E.A", "TASA DE INTERES E.A")
        )

        return ExtractoCredito(
            last4 = obligacion?.filter { it.isDigit() }?.takeLast(4)?.takeIf { it.length == 4 },
            numeroObligacion = obligacion,
            fechaCorte = fecha(filas, "FECHA CORTE EXTRACTO"),
            fechaPago = fecha(filas, "FECHA DE PAGO"),
            fechaDesembolso = fecha(filas, "FECHA DE DESEMBOLSO"),
            fechaUltimoPago = fecha(filas, "FECHA ÚLTIMO PAGO", "FECHA ULTIMO PAGO"),
            cuotaTotal = cuota("TOTAL"),
            abonoCapital = cuota("ABONO A CAPITAL"),
            interesCorriente = cuota("INTERÉS CORRIENTE", "INTERES CORRIENTE"),
            interesMora = cuota("INTERÉS MORA", "INTERES MORA"),
            seguroVida = cuota("SEGURO VIDA"),
            otrosConceptos = cuota("OTROS CONCEPTOS"),
            saldoCredito = dato("SALDO DE CRÉDITO", "SALDO DE CREDITO"),
            saldoCapital = dato("SALDO DE CAPITAL"),
            valorInicial = dato("VALOR INICIAL"),
            tasaEfectivaAnual = tasaEa,
            tasaMoraEfectivaAnual = MoneyNormalizer.parsePorcentaje(
                buscar(filas, "TASA MORA")
            ),
            cuotaNumero = buscar(filas, "CUOTA NÚMERO", "CUOTA NUMERO")
                ?.trim()?.trimStart('0')?.toIntOrNull(),
            cuotasEnMora = buscar(filas, "Nº DE CUOTAS EN MORA", "N DE CUOTAS EN MORA")
                ?.trim()?.toIntOrNull(),
        )
    }

    /**
     * Lee una columna concreta de la fila cuya **primera** columna lleva la etiqueta.
     *
     * Se usa para el bloque DETALLE, donde importa distinguir la columna: la 1 es
     * "abono anterior" y la 2 es "cuota a pagar". Tomar la primera columna con
     * contenido daría el valor equivocado.
     */
    private fun valorDe(
        filas: List<List<String>>,
        vararg etiquetas: String,
        colValor: Int,
    ): String? {
        val fila = filas.firstOrNull { f -> coincide(f.getOrNull(0), etiquetas) }
        return fila?.getOrNull(colValor)?.takeIf { it.isNotBlank() }
    }

    /**
     * Busca un par etiqueta/valor sin asumir dónde está.
     *
     * El extracto mezcla tres disposiciones y por eso la búsqueda es flexible:
     *  - etiqueta en la columna 0 y valor al lado (`FECHA DE DESEMBOLSO | 1/22/2026`),
     *  - etiqueta indentada (`SALDO DE CRÉDITO:` vive en la columna 1, no en la 0),
     *  - etiqueta como encabezado con el valor en la fila siguiente, misma columna
     *    (los datos del cliente: `FECHA DE PAGO` sobre `6/07/2026`).
     */
    private fun buscar(filas: List<List<String>>, vararg etiquetas: String): String? {
        filas.forEachIndexed { i, fila ->
            val col = fila.indexOfFirst { coincide(it, etiquetas) }
            if (col < 0) return@forEachIndexed

            val debajo = filas.getOrNull(i + 1)?.getOrNull(col)?.takeIf { it.isNotBlank() }
            val derecha = (col + 1 until fila.size)
                .firstNotNullOfOrNull { fila[it].takeIf { c -> c.isNotBlank() } }

            // En una fila de encabezados la celda de la derecha es OTRA etiqueta,
            // no el valor: `OBLIGACIÓN Nº` tiene `IDENTIFICACIÓN` al lado y el
            // número real una fila más abajo. Se distingue por la forma de la fila,
            // porque una fila de encabezados trae varias celdas llenas.
            val esFilaDeEncabezados = fila.count { it.isNotBlank() } >= 3

            val valor = if (esFilaDeEncabezados) debajo ?: derecha else derecha ?: debajo
            if (valor != null) return valor
        }
        return null
    }

    private fun coincide(celda: String?, etiquetas: Array<out String>): Boolean {
        val texto = celda.orEmpty().trim().uppercase(Locale.ROOT)
        if (texto.isEmpty()) return false
        return etiquetas.any { texto.startsWith(it.uppercase(Locale.ROOT)) }
    }

    private fun fecha(filas: List<List<String>>, vararg etiquetas: String): Long? =
        buscar(filas, *etiquetas)?.let { parseFecha(it) }

    /**
     * Fechas en **M/d/yyyy**: en este extracto `1/22/2026` es el 22 de enero.
     * Es al revés que en el extracto de tarjeta, que usa dd/MM/yyyy.
     */
    internal fun parseFecha(texto: String): Long? {
        val partes = texto.trim().split("/")
        if (partes.size != 3) return null

        val mes = partes[0].toIntOrNull() ?: return null
        val dia = partes[1].toIntOrNull() ?: return null
        val anio = partes[2].toIntOrNull()?.let { if (it < 100) 2000 + it else it } ?: return null

        return runCatching {
            LocalDate.of(anio, mes, dia)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
