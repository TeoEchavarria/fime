package com.fime.sms

import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.MoneyNormalizer
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Datos extraídos de un SMS del banco, todavía sin instrumento asignado:
 * el parser solo conoce los 4 dígitos, no el id interno.
 */
data class MovimientoSms(
    val tipo: TipoMovimiento,
    val tipoInstrumento: TipoInstrumento,
    val last4: String,
    val valor: Double,
    val contraparte: String,
    val fechaHora: Long,
)

/**
 * Traduce los SMS de Bancolombia a movimientos.
 *
 * Cada formato del banco es un [Patron] independiente. Agregar un formato nuevo
 * es agregar un elemento a [patrones]: el resto del sistema no cambia. Lo que no
 * encaje en ningún patrón se guarda crudo (ver `SmsNoReconocido`) en vez de
 * perderse, porque el banco cambia los textos sin avisar.
 */
object SmsParser {

    /** Fragmento de monto: cubre `COP5.600,00`, `$5,000.00` y `$4,500`. */
    private const val MONTO = """((?:COP|\$)?\s?[\d.,]+)"""

    /** Fecha y hora finales: el año viene con 2 o 4 dígitos según el mensaje. */
    private const val FECHA_HORA = """el\s+(\d{1,2}/\d{1,2}/\d{2,4})\s+a\s+las\s+(\d{1,2}:\d{2})"""

    /**
     * La cuenta propia dentro del mensaje.
     *
     * El asterisco es opcional porque el banco escribe las dos formas: `tu cuenta
     * *1234` en unos mensajes y `tu cuenta 7462` en otros. Exigirlo dejaba los
     * segundos en la bandeja de no reconocidos.
     */
    private const val CUENTA_PROPIA = """cuenta\s+\*?(\d{4})"""

    private class Patron(
        val nombre: String,
        val regex: Regex,
        val construir: (MatchResult.Destructured) -> MovimientoSms?,
    )

    private val patrones: List<Patron> = listOf(

        // "Compraste COP5.600,00 en NOVAVENTA con tu T.Cred *5678, el 31/07/2026 a las 15:43"
        Patron(
            nombre = "compra_tarjeta",
            regex = Regex(
                """[Cc]ompraste\s+$MONTO\s+en\s+(.+?)\s+con\s+tu\s+T\.?\s?Cred(?:ito)?\s+\*(\d{4}),?\s+$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (monto, comercio, last4, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.COMPRA,
                tipoInstrumento = TipoInstrumento.TARJETA_CREDITO,
                last4 = last4,
                monto = monto,
                contraparte = comercio,
                fecha = fecha,
                hora = hora,
            )
        },

        // "recibiste una transferencia de CARLOS PEREZ por $40,000.00 en tu cuenta *1234
        //  conectada a la llave 1000000001 el 31/07/26 a las 17:08"
        // Va antes que las de salida porque también contiene "transferencia".
        Patron(
            nombre = "transferencia_entrante",
            regex = Regex(
                """recibiste\s+una\s+transferencia\s+de\s+(.+?)\s+por\s+$MONTO\s+en\s+tu\s+$CUENTA_PROPIA.*?$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (remitente, monto, last4, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = last4,
                monto = monto,
                contraparte = remitente,
                fecha = fecha,
                hora = hora,
            )
        },

        // "transferiste $5,000.00 a la llave 3200000001 desde tu cuenta *1234
        //  a Juliana Ramirez Montoya el 28/07/26 a las 15:15"
        // Se guarda el nombre del beneficiario, no la llave: es lo que el usuario reconoce.
        Patron(
            nombre = "transferencia_llave",
            regex = Regex(
                """transferiste\s+$MONTO\s+a\s+la\s+llave\s+\S+\s+desde\s+tu\s+$CUENTA_PROPIA\s+a\s+(.+?)\s+$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (monto, last4, beneficiario, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = last4,
                monto = monto,
                contraparte = beneficiario,
                fecha = fecha,
                hora = hora,
            )
        },

        // "Transferiste $4,500 desde tu cuenta *1234 a la cuenta *00600001111
        //  el 27/07/2026 a las 16:20"
        // La cuenta de origen llega con asterisco y sin él: "desde tu cuenta 7462".
        // La de destino siempre lo trae, así que ahí sí se exige.
        Patron(
            nombre = "transferencia_cuenta",
            regex = Regex(
                """transferiste\s+$MONTO\s+desde\s+tu\s+$CUENTA_PROPIA\s+a\s+la\s+cuenta\s+\*(\S+?)\s+$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (monto, last4, destino, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = last4,
                monto = monto,
                contraparte = "Cuenta *$destino",
                fecha = fecha,
                hora = hora,
            )
        },
    )

    /**
     * @return el movimiento, o `null` si ningún patrón reconoce el mensaje.
     */
    fun parse(cuerpo: String): MovimientoSms? {
        val texto = cuerpo.replace('\n', ' ')
        for (patron in patrones) {
            val match = patron.regex.find(texto) ?: continue
            patron.construir(match.destructured)?.let { return it }
        }
        return null
    }

    /**
     * ¿Vale la pena intentar interpretar este SMS?
     *
     * Filtra por remitente/contenido antes de tocar la base de datos para que los
     * mensajes personales no terminen guardados en la bandeja de no reconocidos.
     */
    fun esDelBanco(remitente: String, cuerpo: String): Boolean =
        cuerpo.contains("Bancolombia", ignoreCase = true) ||
            remitente.contains("Bancolombia", ignoreCase = true)

    private fun construir(
        tipo: TipoMovimiento,
        tipoInstrumento: TipoInstrumento,
        last4: String,
        monto: String,
        contraparte: String,
        fecha: String,
        hora: String,
    ): MovimientoSms? {
        val valor = MoneyNormalizer.parse(monto) ?: return null
        val instante = parseFechaHora(fecha, hora) ?: return null
        return MovimientoSms(
            tipo = tipo,
            tipoInstrumento = tipoInstrumento,
            last4 = last4,
            valor = valor,
            contraparte = contraparte.trim().trimEnd(',', '.'),
            fechaHora = instante,
        )
    }

    private val FORMATO = DateTimeFormatter.ofPattern("d/M/yyyy H:mm")

    /**
     * El banco usa `31/07/2026` y `28/07/26` indistintamente; el año corto se
     * expande a 20xx.
     */
    private fun parseFechaHora(fecha: String, hora: String): Long? {
        val partes = fecha.split("/")
        if (partes.size != 3) return null
        val anio = partes[2].let { if (it.length == 2) "20$it" else it }
        val normalizada = "${partes[0]}/${partes[1]}/$anio $hora"

        return runCatching {
            LocalDateTime.parse(normalizada, FORMATO)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
