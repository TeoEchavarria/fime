package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Una fila de la tabla de movimientos del extracto de tarjeta de Nu.
 *
 * Nu publica **por compra** lo que Bancolombia solo da agregado: la tasa
 * pactada, el capital del mes, el interés que causó y el capital que queda vivo.
 * Es toda la amortización de la tarjeta, compra a compra.
 */
data class MovimientoNu(
    val fecha: Long,
    val descripcion: String,
    /** Valor original de la compra, o el monto del pago. */
    val valor: Double,
    /** La cuota que se factura en este corte, tal como la imprime Nu. */
    val cuotaActual: Int?,
    val cuotaTotal: Int?,
    /** Capital que se cobra este mes ("Valor del mes"). */
    val capitalDelMes: Double?,
    /** Tasa mes vencido de **esta** compra, en tanto por uno. */
    val tasaMensual: Double?,
    /**
     * Lo que Nu cobró de intereses por esta compra en este corte.
     *
     * **No es `tasa × saldo`**: Nu prorratea por días.
     *
     *     interés = saldo × tasa_m.v. × días / 30
     *
     * Los días son los que el saldo estuvo vivo dentro del periodo, no los del
     * periodo entero. Se comprueba en el corte de julio de 2026, donde el
     * refinanciado del día 2 liquidó todas las compras viejas: cada una lleva los
     * intereses desde su fecha hasta ese día —Rappi 28, Movistar 16, Google Play
     * 27, Anthropic 30— y todas cuadran al peso con la misma tasa. La tasa que
     * imprime va redondeada a dos decimales; la real es ~2,1010 %.
     *
     * Para la proyección esto no cambia nada: un mes completo son 30/30 = 1, que
     * es justo lo que hace `Obligacion.primeraCuota`. Solo importa para entender
     * por qué el interés de un corte con movimientos a mitad de ciclo no se
     * reproduce multiplicando tasa por saldo.
     */
    val interesDelMes: Double?,
    /** Capital + interés: lo que esta compra aporta al pago mínimo. */
    val totalDelMes: Double?,
    /** "Restante por pagar": el capital que sigue vivo después de este corte. */
    val restantePorPagar: Double?,

    val esPago: Boolean = false,
    val pagoACapital: Double? = null,
    val pagoAIntereses: Double? = null,
    val pagoACargos: Double? = null,
) {
    /**
     * Cuotas que faltan por cobrarse, **incluida la de este corte**.
     *
     * Se deriva del dinero y no de la etiqueta "n de m" porque es el dinero el
     * que está auditado: la suma de los `restantePorPagar` cuadra con la "Deuda
     * restante" del resumen, esa más el pago mínimo da la "Deuda total", y esa
     * a su vez coincide con el cupo usado. La etiqueta no cuadra con nada: en el
     * corte de agosto 2026 el refinanciado decía "2 de 35" pero le quedaban 35
     * cuotas de $69.156,02, no 34.
     */
    val cuotasRestantes: Int?
        get() {
            val cuota = capitalDelMes?.takeIf { it > 0.005 } ?: return null
            val restante = restantePorPagar ?: return null
            return ((restante + cuota) / cuota).roundToInt().coerceAtLeast(1)
        }

    /** `cuotaActual` corregida para que cuadre con [cuotasRestantes]. */
    val cuotaActualDerivada: Int?
        get() {
            val total = cuotaTotal ?: return cuotaActual
            val restantes = cuotasRestantes ?: return cuotaActual
            return (total - restantes + 1).coerceIn(1, total)
        }
}

/** El extracto mensual de una tarjeta de crédito de Nu. */
data class ExtractoNuTarjeta(
    /** Últimos 4 de la tarjeta física, que es la titular del cupo. */
    val last4: String?,
    val last4Virtual: String?,
    val fechaCorte: Long?,
    val fechaLimitePago: Long?,
    val periodoInicio: Long?,
    val periodoFin: Long?,
    val cupoTotal: Double?,
    /** Negativo cuando la tarjeta está sobregirada. Nu lo imprime entre paréntesis. */
    val cupoDisponible: Double?,
    val cupoUsado: Double?,

    /** "Deuda a pagar este mes": solo capital, sin intereses. */
    val deudaDelMes: Double,
    val intereses: Double,
    val comisionesAvances: Double,
    val comisionesServicio: Double,
    val cargosConversion: Double,
    /** Abonos que bajan el mínimo del mes. Va **encima** de "PAGO MÍNIMO". */
    val abonos: Double,
    val devoluciones: Double,
    val pagoMinimo: Double,

    /**
     * Abonos que bajan la deuda total, no el mínimo.
     *
     * Nu los imprime en una segunda fila **también rotulada "Abonos"**, debajo
     * del pago mínimo, y solo aparece cuando hubo pagos en el periodo. Son cosas
     * distintas con la misma etiqueta: sin separarlas, el corte de julio cuadraba
     * $79.385,78 de más.
     */
    val abonosAlTotal: Double,
    /** Capital que queda vivo después de este corte. */
    val deudaRestante: Double,
    /** Lo que costaría cancelar la tarjeta hoy. */
    val deudaTotal: Double,

    val movimientos: List<MovimientoNu>,
) {
    val compras: List<MovimientoNu> get() = movimientos.filter { !it.esPago }
    val pagos: List<MovimientoNu> get() = movimientos.filter { it.esPago }
}

/**
 * Lee el extracto en PDF de la tarjeta de crédito de Nu.
 *
 * Nada que ver con el de Bancolombia más allá de que ambos son tablas:
 *
 *  - **No hay etiquetas en una columna y valores en otra.** El resumen son pares
 *    `etiqueta | valor` en la misma fila, y la tabla de movimientos es una
 *    cuadrícula donde cada compra ocupa **varias filas**: el año va debajo de la
 *    fecha, la segunda línea del comercio debajo de la primera, y el desglose de
 *    un pago en tres filas más.
 *  - **Las fechas van como `15 AGO` con el año aparte**, en una fila propia.
 *  - Los montos usan punto de miles y coma decimal (`$2.420.460,86`).
 *
 * Lo que hace valioso a este formato es que **la amortización viene resuelta**:
 * Nu publica, para cada compra viva, su tasa, su cuota de capital y el saldo que
 * le queda. Con Bancolombia eso hay que inferirlo del pago mínimo.
 */
object NuTarjetaParser {

    private val MESES = mapOf(
        "ENE" to 1, "FEB" to 2, "MAR" to 3, "ABR" to 4, "MAY" to 5, "JUN" to 6,
        "JUL" to 7, "AGO" to 8, "SEP" to 9, "OCT" to 10, "NOV" to 11, "DIC" to 12,
    )

    /** `09 SEP 2026`, como vienen las fechas del encabezado. */
    private val FECHA_LARGA = Regex("""(\d{1,2})\s+([A-Za-zÁÉÍÓÚáéíóú]{3,})\.?\s+(\d{4})""")

    /**
     * `15 AGO` o `15 JUL 2026`, el día con que arranca cada movimiento.
     *
     * El año va **a veces** en la misma celda y a veces en la fila de abajo, sin
     * criterio aparente: en el corte de julio conviven las dos formas dentro de
     * la misma tabla. Aceptar solo la corta perdía cinco de las veinte filas.
     */
    private val DIA_MES = Regex("""^(\d{1,2})\s+([A-Za-zÁÉÍÓÚáéíóú]{3,})\.?(?:\s+(\d{4}))?$""")

    private val ANIO = Regex("""^\d{4}$""")

    /** `2 / 3`, el número de página. */
    private val PAGINA = Regex("""^\d+\s*/\s*\d+$""")

    /** `2 de 35`. */
    private val CUOTAS = Regex("""^(\d+)\s+de\s+(\d+)$""", RegexOption.IGNORE_CASE)

    /** `2.16%        $52.524,00`: Nu junta la tasa y su valor en una sola celda. */
    private val TASA_E_INTERES = Regex("""([\d.,]+)\s*%\s*(.*)""", RegexOption.DOT_MATCHES_ALL)

    /** `• • • • 1943`. */
    private val ULTIMOS_CUATRO = Regex("""(?:[•·*]\s*){2,}(\d{4})""")

    /** `↪ A capital $96.795,67`, el desglose de un pago. */
    private val DESGLOSE = Regex("""^[↪\-–>\s]*A\s+(capital|intereses|cargos)""", RegexOption.IGNORE_CASE)

    /** `Tu cupo definido $2.700.000,00`: etiqueta y valor van pegados. */
    private const val ETIQUETA_CUPO = "Tu cupo definido"

    fun reconoce(filas: List<List<String>>): Boolean {
        val plano = filas.flatten()
        val esDeNu = plano.any { it.contains("Nu Financiera") || it.contains("901.658.107") }
        val esTarjeta = plano.any {
            it.startsWith(ETIQUETA_CUPO) || it.equals("PAGO MÍNIMO", ignoreCase = true)
        }
        return esDeNu && esTarjeta
    }

    fun leer(filas: List<List<String>>): ExtractoNuTarjeta {
        if (filas.isEmpty()) throw ExtractoInvalidoException("El archivo está vacío")

        val tarjetas = filas.flatten().mapNotNull {
            ULTIMOS_CUATRO.find(it)?.groupValues?.get(1)
        }

        val encabezado = fechasDelEncabezado(filas)
        val periodo = periodoFacturado(encabezado.periodo, encabezado.corte)

        // El sentido del signo lo da la etiqueta, no el `+` o el `-` que Nu
        // imprime delante: "Abonos - $0,00" resta por ser un abono, no por el guion.
        fun resumen(vararg etiquetas: String) = abs(valorDe(filas, *etiquetas) ?: 0.0)

        // "Abonos" sale dos veces con significados distintos; el pago mínimo es
        // la frontera entre las dos.
        val minimo = filas.indexOfFirst { fila ->
            fila.any { it.trim().startsWith("PAGO MÍNIMO", true) || it.trim().startsWith("PAGO MINIMO", true) }
        }

        return ExtractoNuTarjeta(
            last4 = tarjetas.getOrNull(0),
            last4Virtual = tarjetas.getOrNull(1),
            fechaCorte = encabezado.corte,
            fechaLimitePago = encabezado.limite,
            periodoInicio = periodo?.first,
            periodoFin = periodo?.second ?: encabezado.corte,
            cupoTotal = cupoDefinido(filas),
            cupoDisponible = disponible(filas),
            cupoUsado = usado(filas),
            deudaDelMes = resumen("Deuda a pagar este mes"),
            intereses = resumen("Intereses"),
            comisionesAvances = resumen("Comisiones de avances"),
            comisionesServicio = resumen("Comisiones por servicio"),
            cargosConversion = resumen("Cargos por conversión", "Cargos por conversion"),
            abonos = abs(valorDe(filas.take(if (minimo < 0) filas.size else minimo), "Abonos") ?: 0.0),
            abonosAlTotal = if (minimo < 0) 0.0
            else abs(valorDe(filas.drop(minimo + 1), "Abonos") ?: 0.0),
            devoluciones = resumen("Devoluciones y ajustes a favor"),
            pagoMinimo = resumen("PAGO MÍNIMO", "PAGO MINIMO", "Pago mínimo", "Pago minimo"),
            deudaRestante = resumen("Deuda restante"),
            deudaTotal = resumen("DEUDA TOTAL"),
            movimientos = leerMovimientos(filas, periodo?.first ?: encabezado.corte),
        )
    }

    // --- Encabezado ----------------------------------------------------------

    private data class FechasEncabezado(
        val limite: Long?,
        val corte: Long?,
        /** El periodo tal cual: `20 JUL 2026 - 19 AGO`. */
        val periodo: String?,
    )

    /**
     * Lee la fila de fechas, que va debajo de sus tres etiquetas:
     *
     *     Fecha límite de pago | Fecha de corte | Periodo facturado
     *     09 SEP 2026          | 20 AGO 2026    | 20 JUL 2026 - 19 AGO
     *
     * Se localizan por la etiqueta y se leen por posición dentro de la fila
     * siguiente, porque las tres tienen exactamente la misma forma y por el texto
     * son indistinguibles.
     */
    private fun fechasDelEncabezado(filas: List<List<String>>): FechasEncabezado {
        val i = filas.indexOfFirst { fila ->
            fila.any { it.startsWith("Fecha límite", true) || it.startsWith("Fecha limite", true) }
        }
        if (i < 0) return FechasEncabezado(null, null, null)

        val etiquetas = filas[i]
        val valores = filas.getOrNull(i + 1) ?: return FechasEncabezado(null, null, null)

        fun celdaDe(prefijo: String): String? {
            val col = etiquetas.indexOfFirst { it.startsWith(prefijo, ignoreCase = true) }
            return if (col < 0) null else valores.getOrNull(col)
        }

        return FechasEncabezado(
            limite = (celdaDe("Fecha lím") ?: celdaDe("Fecha lim"))?.let { fechaLarga(it) },
            corte = celdaDe("Fecha de corte")?.let { fechaLarga(it) },
            periodo = celdaDe("Periodo") ?: celdaDe("Período"),
        )
    }

    /**
     * `20 JUL 2026 - 19 AGO` -> el periodo facturado.
     *
     * El cierre viene **sin año**: se toma el del inicio y se avanza uno si el
     * mes retrocedió, que es lo que pasa en el corte de diciembre a enero.
     */
    private fun periodoFacturado(celda: String?, corte: Long?): Pair<Long, Long>? {
        if (celda == null) return null
        val inicio = FECHA_LARGA.find(celda) ?: return null
        val desde = fechaLarga(inicio.value) ?: return null

        val resto = celda.substring(inicio.range.last + 1)
        val fin = Regex("""(\d{1,2})\s+([A-Za-zÁÉÍÓÚáéíóú]{3,})""").find(resto)
            ?: return Pair(desde, corte ?: desde)

        val dia = fin.groupValues[1].toIntOrNull() ?: return Pair(desde, corte ?: desde)
        val mes = mesDe(fin.groupValues[2]) ?: return Pair(desde, corte ?: desde)
        val inicioFecha = fechaDe(desde)
        val anio = if (mes < inicioFecha.monthValue) inicioFecha.year + 1 else inicioFecha.year

        val hasta = runCatching { aEpoch(LocalDate.of(anio, mes, dia)) }.getOrNull()
        return Pair(desde, hasta ?: corte ?: desde)
    }

    /** `Tu cupo definido $2.700.000,00`: la etiqueta y el valor comparten celda. */
    private fun cupoDefinido(filas: List<List<String>>): Double? {
        val celda = filas.flatten().firstOrNull { it.startsWith(ETIQUETA_CUPO) } ?: return null
        return MoneyNormalizer.parse(celda.removePrefix(ETIQUETA_CUPO))
    }

    /**
     * `Usado | Disponible` con los montos en la fila de abajo.
     *
     * El disponible va **entre paréntesis cuando es negativo** —la notación
     * contable— y `MoneyNormalizer` no la conoce, así que el signo se aplica aquí.
     */
    private fun disponible(filas: List<List<String>>): Double? = enColumnaDebajoDe(filas, "Disponible")
    private fun usado(filas: List<List<String>>): Double? = enColumnaDebajoDe(filas, "Usado")

    private fun enColumnaDebajoDe(filas: List<List<String>>, etiqueta: String): Double? {
        filas.forEachIndexed { i, fila ->
            val col = fila.indexOfFirst { it.equals(etiqueta, ignoreCase = true) }
            if (col < 0) return@forEachIndexed

            val celda = filas.getOrNull(i + 1)?.getOrNull(col) ?: return@forEachIndexed
            val valor = MoneyNormalizer.parse(celda) ?: return@forEachIndexed
            return if (celda.trim().startsWith("(")) -abs(valor) else valor
        }
        return null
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

    // --- Tabla de movimientos ------------------------------------------------

    /**
     * Agrupa las filas de la tabla: **cada movimiento ocupa varias**.
     *
     * Un movimiento arranca en la fila cuya primera celda es un `día mes`, y se
     * queda con todo lo que venga después hasta el siguiente: el año, la segunda
     * línea del comercio y, en un pago, las tres del desglose. Buscar los datos
     * por columna no sirve porque las filas de continuación no tienen la misma
     * forma que la primera.
     */
    private fun leerMovimientos(filas: List<List<String>>, referencia: Long?): List<MovimientoNu> {
        // La tabla arranca en su encabezado y no antes. Hace falta acotarlo
        // porque en el resumen de la primera página hay celdas con forma de
        // fecha ("10 AGO 2026", la fecha límite de pago) que si no abrirían un
        // movimiento fantasma.
        val encabezado = filas.indexOfFirst { fila ->
            fila.size >= 4 &&
                fila[0].trim().equals("Fecha", ignoreCase = true) &&
                fila.any { it.trim().startsWith("Cuotas", ignoreCase = true) }
        }
        if (encabezado < 0) return emptyList()

        val grupos = mutableListOf<MutableList<List<String>>>()

        for (fila in filas.drop(encabezado + 1)) {
            val primera = fila.firstOrNull()?.trim().orEmpty()
            when {
                DIA_MES.matches(primera) -> grupos += mutableListOf(fila)

                grupos.isEmpty() -> Unit

                // Fin de la tabla: debajo va el total y después el pie de página.
                // Sin este corte, el "Pago mínimo" del pie se pegaba como
                // continuación del último movimiento.
                primera.startsWith("Pago mínimo", ignoreCase = true) ||
                    primera.startsWith("Pago minimo", ignoreCase = true) ||
                    primera.startsWith("¿Tienes preguntas") -> break

                // El encabezado y el pie se repiten en cada página, y la tabla
                // los atraviesa: sin saltarlos, el extracto de julio terminaba
                // con una compra descrita "Aliexpress Nu Financiera La tasa de
                // interés de tu extracto…".
                esRuidoDePagina(primera) -> Unit

                else -> grupos.last() += fila
            }
        }

        return grupos.mapNotNull { deGrupo(it, referencia) }
    }

    /** Encabezados repetidos y pie de página, que parten la tabla entre hojas. */
    private fun esRuidoDePagina(primera: String): Boolean =
        primera.isEmpty() ||
            PAGINA.matches(primera) ||
            primera.equals("Fecha", ignoreCase = true) ||
            primera.equals("del mes", ignoreCase = true) ||
            primera.startsWith("Nu Financiera") ||
            primera.startsWith("Nu Colombia") ||
            primera.startsWith("Bogotá") ||
            primera.startsWith("NIT ") ||
            primera.startsWith("puedes ver en la app")

    private fun deGrupo(grupo: List<List<String>>, referencia: Long?): MovimientoNu? {
        val celdas = grupo.flatten().map { it.trim() }.filter { it.isNotEmpty() }
        val cabeza = grupo.first()

        val anio = celdas.firstOrNull { ANIO.matches(it) }?.toIntOrNull()
        val fecha = fechaDiaMes(cabeza.first(), anio, referencia) ?: return null

        val cuotas = celdas.firstNotNullOfOrNull { CUOTAS.find(it) }
        val tasaEInteres = celdas.firstOrNull { it.contains('%') }
            ?.let { TASA_E_INTERES.find(it) }

        val desglose = celdas.mapNotNull { celda ->
            val m = DESGLOSE.find(celda) ?: return@mapNotNull null
            m.groupValues[1].lowercase(Locale.ROOT) to MoneyNormalizer.parse(celda)
        }.toMap()

        // Los montos de las columnas, en el orden en que Nu los imprime. Se
        // excluyen las celdas que ya se leyeron aparte, porque todas parsean
        // como número y desplazarían las columnas: "15 AGO" daría 15, "2 de 35"
        // daría 235 y "2026" daría 2026 antes del valor de la compra.
        val montos = celdas
            .filterNot { esCeldaDeContexto(it) }
            .mapNotNull { MoneyNormalizer.parse(it) }

        if (montos.isEmpty()) return null

        val esPago = desglose.isNotEmpty() || (cuotas == null && pareceAbono(descripcion(grupo)))

        return if (esPago) {
            MovimientoNu(
                fecha = fecha,
                descripcion = descripcion(grupo),
                valor = montos[0],
                cuotaActual = null,
                cuotaTotal = null,
                capitalDelMes = null,
                tasaMensual = null,
                interesDelMes = null,
                totalDelMes = montos.getOrNull(1),
                restantePorPagar = montos.getOrNull(2),
                esPago = true,
                pagoACapital = desglose["capital"],
                pagoAIntereses = desglose["intereses"],
                pagoACargos = desglose["cargos"],
            )
        } else {
            MovimientoNu(
                fecha = fecha,
                descripcion = descripcion(grupo),
                valor = montos[0],
                cuotaActual = cuotas?.groupValues?.get(1)?.toIntOrNull(),
                cuotaTotal = cuotas?.groupValues?.get(2)?.toIntOrNull(),
                capitalDelMes = montos.getOrNull(1),
                tasaMensual = tasaEInteres?.let {
                    MoneyNormalizer.parsePorcentaje(it.groupValues[1])
                },
                interesDelMes = tasaEInteres?.let { MoneyNormalizer.parse(it.groupValues[2]) },
                totalDelMes = montos.getOrNull(2),
                restantePorPagar = montos.getOrNull(3),
            )
        }
    }

    /**
     * El comercio, que puede venir partido en dos filas
     * (`Movistar` arriba y `Pagosepayco` abajo).
     */
    private fun descripcion(grupo: List<List<String>>): String = grupo.flatten()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !esCeldaDeContexto(it) && MoneyNormalizer.parse(it) == null }
        .joinToString(" ")
        .ifBlank { "Movimiento" }

    /** Celdas de la fila que no son ni el comercio ni una columna de dinero. */
    private fun esCeldaDeContexto(celda: String): Boolean =
        DIA_MES.matches(celda) ||
            ANIO.matches(celda) ||
            CUOTAS.matches(celda) ||
            celda.contains('%') ||
            DESGLOSE.containsMatchIn(celda)

    private fun pareceAbono(descripcion: String): Boolean {
        val t = descripcion.uppercase(Locale.ROOT)
        return t.startsWith("PAGO") || t.startsWith("ABONO") || t.startsWith("DEVOLUCI")
    }

    // --- Fechas --------------------------------------------------------------

    private fun mesDe(texto: String): Int? =
        MESES[texto.trim().trimEnd('.').take(3).uppercase(Locale.ROOT)]

    private fun fechaLarga(texto: String): Long? {
        val m = FECHA_LARGA.find(texto) ?: return null
        val dia = m.groupValues[1].toIntOrNull() ?: return null
        val mes = mesDe(m.groupValues[2]) ?: return null
        val anio = m.groupValues[3].toIntOrNull() ?: return null
        return runCatching { aEpoch(LocalDate.of(anio, mes, dia)) }.getOrNull()
    }

    /**
     * `15 AGO` + el año de su fila.
     *
     * Cuando el año falta se toma el del periodo facturado, retrocediendo uno si
     * el mes es posterior: una compra de diciembre dentro del corte de enero es
     * del año anterior.
     */
    private fun fechaDiaMes(texto: String, anio: Int?, referencia: Long?): Long? {
        val m = DIA_MES.find(texto.trim()) ?: return null
        val dia = m.groupValues[1].toIntOrNull() ?: return null
        val mes = mesDe(m.groupValues[2]) ?: return null

        // El año de la propia celda manda sobre el de la fila de abajo.
        val enLaCelda = m.groupValues[3].toIntOrNull()

        val base = referencia?.let { fechaDe(it) } ?: LocalDate.now()
        val elAnio = enLaCelda ?: anio ?: if (mes > base.monthValue) base.year - 1 else base.year

        return runCatching { aEpoch(LocalDate.of(elAnio, mes, dia)) }.getOrNull()
    }

    private fun aEpoch(f: LocalDate): Long =
        f.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun fechaDe(epoch: Long): LocalDate =
        java.time.Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).toLocalDate()
}
