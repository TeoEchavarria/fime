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
    /**
     * Los 4 dígitos del producto. Null cuando el banco no los da —"en tu cuenta
     * de Ahorros"—; ahí manda la cuenta principal del usuario.
     */
    val last4: String?,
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

    /**
     * El banco cuyos formatos entiende este parser.
     *
     * Lo necesita quien imputa un movimiento sin número de producto: con varias
     * cuentas registradas hay que saber de cuál banco viene el aviso. Ver
     * `InstrumentoRepository.cuentaPrincipal`.
     */
    const val EMISOR = "Bancolombia"

    /** Fragmento de monto: cubre `COP5.600,00`, `$5,000.00` y `$4,500`. */
    private const val MONTO = """((?:COP|\$)?\s?[\d.,]+)"""

    /** Fecha y hora finales: el año viene con 2 o 4 dígitos según el mensaje. */
    private const val FECHA_HORA = """el\s+(\d{1,2}/\d{1,2}/\d{2,4})\s+a\s+las\s+(\d{1,2}:\d{2})"""

    /**
     * La otra forma de fechar del banco: `el 17/08/2026 07:37:50`, sin "a las" y
     * con segundos. Los segundos se descartan: el resto del sistema trabaja al
     * minuto y la de-duplicación compara por día.
     */
    private const val FECHA_HORA_CORRIDA =
        """el\s+(\d{1,2}/\d{1,2}/\d{2,4})\s+(\d{1,2}:\d{2})(?::\d{2})?"""

    /** Fecha suelta al final de los avisos informativos: `. 07/08/2026 10:38.` */
    private const val FECHA_HORA_SUELTA =
        """(\d{1,2}/\d{1,2}/\d{2,4})\s+(\d{1,2}:\d{2})"""

    /**
     * La cuenta propia dentro del mensaje.
     *
     * El asterisco es opcional y puede venir doble: el banco escribe las tres
     * formas —`tu cuenta *1234`, `tu cuenta 7462` y `tu cuenta **7462`— y a
     * veces las tres en el mismo mes. Exigir uno solo dejaba los avisos de
     * transferencia recibida en la bandeja de no reconocidos.
     */
    private const val CUENTA_PROPIA = """cuenta\s+\*{0,2}(\d{4})"""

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

        // "Recibiste una transferencia por $214,260 de ANA HENAO en tu cuenta
        //  **7462, el 31/08/2026 a las 16:41"
        //
        // Es el mismo hecho que `transferencia_entrante` pero con el monto y el
        // remitente al revés, y la cuenta con dos asteriscos. Sin este patrón los
        // ingresos por transferencia no entraban: en 30 días se perdieron
        // $334.260 en tres mensajes, y la cuenta solo acumulaba salidas.
        Patron(
            nombre = "transferencia_entrante_monto_primero",
            regex = Regex(
                """recibiste\s+una\s+transferencia\s+por\s+$MONTO\s+de\s+(.+?)\s+en\s+tu\s+$CUENTA_PROPIA,?\s+$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (monto, remitente, last4, fecha, hora) ->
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
                """transferiste\s+$MONTO\s+desde\s+tu\s+$CUENTA_PROPIA\s+a\s+la\s+cuenta\s+\*\s?(\S+?)\s+$FECHA_HORA""",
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

        // "JUAN PEREZ GOMEZ pagaste $59,000.00 por codigo QR desde tu
        //  cuenta *7462 a la llave 0092355686 el 19/08/2026 a las 20:59"
        //
        // Va con "pagaste", no con "transferiste", y nombra la cuenta ANTES que
        // el destino: al revés que `transferencia_llave`. Por eso necesita patrón
        // propio aunque el movimiento resultante sea el mismo.
        Patron(
            nombre = "pago_qr",
            regex = Regex(
                """pagaste\s+$MONTO\s+por\s+codigo\s+QR\s+desde\s+tu\s+$CUENTA_PROPIA\s+a\s+la\s+llave\s+(\S+?)\s+$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (monto, last4, llave, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = last4,
                monto = monto,
                // El SMS de QR no trae el nombre del negocio, solo la llave. Se
                // marca como QR para que el usuario sepa por qué no hay comercio.
                contraparte = "Pago QR a llave $llave",
                fecha = fecha,
                hora = hora,
            )
        },

        // "Pagaste $8,500.00 a COLOMBIANA DE CINES SA desde tu producto 7462
        //  el 17/08/2026 07:37:50"
        //
        // Dice "producto" y no "cuenta", y fecha sin "a las". Es el formato de
        // los pagos PSE y de comercio.
        Patron(
            nombre = "pago_a_comercio",
            regex = Regex(
                """pagaste\s+$MONTO\s+a\s+(.+?)\s+desde\s+tu\s+(?:producto|cuenta)\s+\*?(\d{4})\s+$FECHA_HORA_CORRIDA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (monto, comercio, last4, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = last4,
                monto = monto,
                contraparte = comercio,
                fecha = fecha,
                hora = hora,
            )
        },

        // "Bancolombia le informa Recarga de Tarjeta Civica por $35,000.00
        //  desde cta *7462. 07/08/2026 10:38"
        //
        // Formato "le informa": abrevia la cuenta a "cta" y deja la fecha suelta
        // al final, sin "el". Cubre recargas y cargos automáticos.
        Patron(
            nombre = "cargo_informado",
            regex = Regex(
                """le\s+informa\s+(.+?)\s+por\s+$MONTO\s+desde\s+cta\s+\*?(\d{4})\.?\s+$FECHA_HORA_SUELTA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (concepto, monto, last4, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = last4,
                monto = monto,
                contraparte = concepto,
                fecha = fecha,
                hora = hora,
            )
        },

        // "Recibiste un pago PROVEEDOR de SEG DE VIDA SUR por $20,206.00 en tu
        //  cuenta de Ahorros el 21/08/2026 a las 13:47"
        // "Recibiste un pago de Nomina de GLOBAL MVM SAS por $3,094,561.00 en tu
        //  cuenta de Ahorros el 28/08/2026 a las 09:44"
        //
        // Nombra la cuenta por su tipo y no por su número, así que no hay `last4`
        // que buscar: se imputa a la cuenta principal. Es el formato de nómina,
        // devoluciones y pagos de aseguradoras.
        //
        // El concepto va entre "pago" y el "de" del pagador, y el banco lo escribe
        // de las dos formas: una palabra suelta ("PROVEEDOR") o con preposición
        // ("de Nomina"). Por eso es `.+?` perezoso y no `\S+`: corta en el último
        // "de" antes de "por", que es el que separa concepto de pagador.
        Patron(
            nombre = "pago_recibido_sin_numero",
            regex = Regex(
                """recibiste\s+un\s+pago\s+.+?\s+de\s+(.+?)\s+por\s+$MONTO\s+en\s+tu\s+cuenta\s+de\s+\w+\s+$FECHA_HORA""",
                RegexOption.IGNORE_CASE,
            ),
        ) { (pagador, monto, fecha, hora) ->
            construir(
                tipo = TipoMovimiento.TRANSFERENCIA_ENTRADA,
                tipoInstrumento = TipoInstrumento.CUENTA,
                last4 = null,
                monto = monto,
                contraparte = pagador,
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

    /** Un monto con moneda: `$59,000.00`, `COP5.600,00`. */
    private val MONTO_SUELTO = Regex("""(?:COP|\$)\s?[\d][\d.,]*""")

    /**
     * ¿Este mensaje del banco reporta plata moviéndose?
     *
     * Separa la transacción de la publicidad, y la distinción importa porque de
     * ella depende si se le avisa al usuario: un aviso por cada promoción que el
     * banco manda enseñaría a ignorar los avisos, y entonces el que sí importa
     * —un movimiento que no se pudo registrar— pasaría desapercibido.
     *
     * El discriminante es el monto con moneda. "Podrías recibir 7000 Puntos"
     * lleva número pero no lleva `$`; "pagaste $59,000.00" sí.
     */
    fun pareceTransaccion(cuerpo: String): Boolean = MONTO_SUELTO.containsMatchIn(cuerpo)

    /**
     * El monto del mensaje aunque ningún patrón lo entienda.
     *
     * Es el rescate: con el monto, el usuario puede registrar a mano lo que la
     * app no supo leer, en vez de enterarse al cuadrar el extracto un mes después.
     */
    fun montoAproximado(cuerpo: String): Double? =
        MONTO_SUELTO.find(cuerpo)?.value?.let { MoneyNormalizer.parse(it) }

    /** Los 4 dígitos del producto, venga como `cuenta *7462`, `producto 7462` o `cta *7462`. */
    fun productoAproximado(cuerpo: String): String? =
        Regex("""(?:cuenta|producto|cta|T\.?\s?Cred(?:ito)?)\s+\*?\s?(\d{4})""", RegexOption.IGNORE_CASE)
            .find(cuerpo)?.groupValues?.get(1)

    /**
     * El mensaje sin el envoltorio del banco.
     *
     * Todos vienen con el mismo sobre: abren con "Bancolombia:" y cierran con un
     * teléfono de dudas. Ninguna de las dos partes dice nada del movimiento, y en
     * una notificación se comen el espacio donde debería ir lo que importa.
     */
    fun resumen(cuerpo: String): String = cuerpo
        .replace(Regex("""^\s*Bancolombia\s*(?:le\s+informa)?\s*:?\s*""", RegexOption.IGNORE_CASE), "")
        .replace(
            Regex(
                """\s*(?:¿?Dudas\??|Inquietudes|Llamanos|Llámanos)\b.*$""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ),
            "",
        )
        .trim()
        .trimEnd('.', ',')

    private fun construir(
        tipo: TipoMovimiento,
        tipoInstrumento: TipoInstrumento,
        last4: String?,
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
