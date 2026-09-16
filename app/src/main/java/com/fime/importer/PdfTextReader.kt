package com.fime.importer

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Extrae el texto de un PDF conservando su disposición en filas y columnas.
 *
 * Se hizo a mano, como [XlsxReader], para no arrastrar PdfBox-Android (más de
 * 10 MB). Solo usa `java.util.zip.Inflater`, que ya viene en Android.
 *
 * **Cómo funciona.** Un PDF dibuja texto con dos operadores de posición:
 *  - `x y Tm` fija la posición de forma absoluta,
 *  - `dx dy Td` la desplaza respecto a la línea anterior.
 *
 * El extracto de Bancolombia emite **una columna completa por bloque** y baja
 * fila a fila con `0 -9 Td`. Sin seguir ese estado solo se recuperan las primeras
 * filas de cada columna: en el extracto de junio eso daba 38 movimientos de 288.
 * Por eso hay que llevar la matriz de texto, no basta con buscar `Tm`.
 *
 * Las celdas se agrupan por su coordenada Y (misma fila) y se ordenan por X.
 *
 * **Los bytes de la cadena no son el texto.** Con fuentes subconjuntadas —las
 * que usa Nu— cada glifo se identifica por un código propio del archivo, de dos
 * bytes, que no tiene nada que ver con su letra: `Movistar` se escribe
 * `00 30 00 52 00 59 …`. La traducción vive en el `/ToUnicode` de cada fuente,
 * así que hay que saber **qué fuente está activa** (operador `Tf`) para poder
 * leer nada. Ver [Fuente].
 */
internal object PdfTextReader {

    /** Dos textos con Y más cercana que esto pertenecen a la misma fila. */
    private const val TOLERANCIA_FILA = 1.5

    private val TOKEN = Regex(
        """(BT)""" +                                            // 1: inicio de bloque
            """|/([^\s/<>\[\]()]+)\s+[-\d.]+\s+Tf""" +          // 2: fuente activa
            """|([-\d.]+)\s+([-\d.]+)\s+T[dD]""" +              // 3,4: desplazamiento
            """|1\s+0\s+0\s+1\s+([-\d.]+)\s+([-\d.]+)\s+Tm""" + // 5,6: posición absoluta
            """|\[((?:\((?:\\.|[^()\\])*\)|[^\[\]])*)]\s*TJ""" +// 7: texto con kerning
            """|\(((?:\\.|[^()\\])*)\)\s*Tj""" +                // 8: texto simple, literal
            """|<([0-9A-Fa-f\s]*)>\s*Tj""",                     // 9: texto simple, hexadecimal
        RegexOption.DOT_MATCHES_ALL,
    )

    /**
     * Una cadena dentro de un TJ, en cualquiera de sus dos notaciones: literal
     * entre paréntesis (`(texto)`) o hexadecimal entre ángulos (`<0001>`).
     *
     * Ambas conviven: los PDF de Nu escriben `(...)` con escapes octales, y el
     * export de cuentas de Bancolombia escribe `<hex>` con la fuente CID. El
     * lector tiene que juntar los dos, porque un mismo documento podría mezclar.
     */
    private val CADENA = Regex(
        """\(((?:\\.|[^()\\])*)\)|<([0-9A-Fa-f\s]*)>""",
        RegexOption.DOT_MATCHES_ALL,
    )

    /** `12 0 obj`: el número hace falta para descifrar en RC4. */
    private val OBJETO = Regex("""(\d+)\s+(\d+)\s+obj\b""")

    private val INICIO_STREAM = Regex("""stream\r?\n""")

    /**
     * `/Length` con su valor. Puede ser un número literal (`/Length 512`) o una
     * referencia indirecta (`/Length 20 0 R`), y hay que distinguirlas: tomar el
     * primer número de la referencia daría 20 bytes.
     */
    private val LARGO = Regex("""/Length\s+(\d+)(\s+\d+\s+R)?""")

    /** El diccionario de fuentes de una página o de un XObject de formulario. */
    private val DICT_FUENTES = Regex("""/Font\s*<<(.*?)>>""", RegexOption.DOT_MATCHES_ALL)

    private val REFERENCIA = Regex("""/([^\s/<>\[\]()]+)\s+(\d+)\s+\d+\s+R""")

    /** Un objeto del documento, ya localizado dentro del archivo. */
    private data class Objeto(
        val numero: Int,
        val generacion: Int,
        /** El diccionario, en texto. Va sin cifrar. */
        val cabecera: String,
        /** Desplazamiento del primer byte del stream, o -1 si el objeto no tiene. */
        val inicioStream: Int,
    )

    /**
     * Cómo se traducen a texto los bytes que dibuja una fuente.
     *
     * @param dosBytes true en las fuentes compuestas (`/Type0`, `/Identity-H`),
     *   donde cada glifo ocupa dos bytes. Leerlas byte a byte devuelve basura
     *   intercalada con nulos.
     * @param aUnicode el `/ToUnicode` de la fuente. Vacío en las fuentes
     *   estándar (`/Helvetica` con `/WinAnsiEncoding`), donde el byte ya **es**
     *   el carácter y se deja pasar tal cual.
     */
    private data class Fuente(val dosBytes: Boolean, val aUnicode: Map<Int, String>)

    fun esPdf(bytes: ByteArray): Boolean =
        bytes.size > 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() && bytes[3] == 'F'.code.toByte()

    /**
     * Devuelve el documento como filas de celdas, en el mismo formato que
     * [XlsxReader] para que los parsers de extractos sirvan igual.
     */
    fun leerFilas(bytes: ByteArray, contrasena: String? = null): List<List<String>> {
        // Los extractos que el banco manda por correo vienen cifrados con la
        // cédula. Sin la clave no hay nada que leer, y conviene decirlo claro en
        // vez de fallar con "no se pudo extraer texto".
        val clave = if (PdfDecryptor.estaCifrado(bytes)) {
            if (contrasena.isNullOrEmpty()) throw PdfProtegidoException()
            PdfDecryptor.clave(bytes, contrasena)
        } else {
            null
        }

        val texto = bytes.toString(Charsets.ISO_8859_1)
        val objetos = localizarObjetos(texto)

        // Los datos binarios de un stream pueden contener por casualidad algo con
        // la forma `12 0 obj`, y eso inventa objetos con el número de otro real.
        // El primero que aparece es el verdadero —los falsos viven dentro de él—,
        // así que gana el primero y no el último.
        val contenidos = mutableMapOf<Int, String>()
        for (objeto in objetos) {
            if (objeto.numero in contenidos) continue
            inflado(bytes, texto, objeto, clave)?.let { contenidos[objeto.numero] = it }
        }

        val fuentes = leerFuentes(texto, objetos, contenidos)

        val filas = mutableListOf<List<String>>()

        // Las páginas se procesan por separado: las coordenadas Y se repiten en
        // cada una y mezclarlas juntaría filas de páginas distintas.
        for (objeto in objetos) {
            val contenido = contenidos[objeto.numero] ?: continue
            if (!contenido.contains("Tm")) continue
            filas += filasDePagina(contenido, fuentes)
        }

        if (filas.isEmpty()) {
            throw ExtractoInvalidoException("No se pudo extraer texto del PDF")
        }
        return filas
    }

    /**
     * Recorre el archivo apuntando dónde empieza cada objeto y su stream.
     *
     * Se numeran los objetos —y no solo se buscan los `stream`— por dos razones:
     * en RC4 la clave de descifrado depende del número de objeto, y el límite del
     * diccionario no se puede encontrar con una expresión regular cuando trae
     * diccionarios anidados (`/Resources << /Font << … >> >>`). Recortar hasta el
     * primer `>>` dejaba fuera los 9 streams de texto del extracto de Nu.
     */
    private fun localizarObjetos(texto: String): List<Objeto> {
        val inicios = OBJETO.findAll(texto).toList()

        return inicios.mapIndexedNotNull { i, m ->
            val numero = m.groupValues[1].toIntOrNull() ?: return@mapIndexedNotNull null
            val generacion = m.groupValues[2].toIntOrNull() ?: return@mapIndexedNotNull null

            val desde = m.range.last + 1
            val hasta = inicios.getOrNull(i + 1)?.range?.first ?: texto.length
            if (hasta <= desde) return@mapIndexedNotNull null

            val cuerpo = texto.substring(desde, hasta)
            val stream = INICIO_STREAM.find(cuerpo)

            Objeto(
                numero = numero,
                generacion = generacion,
                cabecera = if (stream != null) cuerpo.substring(0, stream.range.first) else cuerpo,
                inicioStream = if (stream != null) desde + stream.range.last + 1 else -1,
            )
        }
    }

    /**
     * Descifra y descomprime el stream de un objeto, si lo tiene y es texto.
     *
     * Los límites se toman del `/Length` y **no** buscando la marca `endstream`:
     * los datos binarios —sobre todo cifrados— contienen esa secuencia de bytes
     * por casualidad y el recorte queda corto. Con el PDF cifrado eso hacía que
     * no se descomprimiera ninguno de los 9 streams.
     */
    private fun inflado(
        bytes: ByteArray,
        texto: String,
        objeto: Objeto,
        clave: ClavePdf?,
    ): String? {
        if (objeto.inicioStream < 0) return null

        val m = LARGO.find(objeto.cabecera) ?: return null
        val numero = m.groupValues[1].toIntOrNull() ?: return null
        // Con referencia indirecta, el número capturado es el del objeto que
        // guarda el largo, no el largo.
        val largo = if (m.groupValues[2].isNotEmpty()) largoIndirecto(texto, numero) else numero
        if (largo == null || largo <= 0) return null

        val hasta = (objeto.inicioStream + largo).coerceAtMost(bytes.size)
        if (hasta <= objeto.inicioStream) return null

        val crudo = bytes.copyOfRange(objeto.inicioStream, hasta)
        val util = if (clave != null) {
            clave.descifrarStream(crudo, objeto.numero, objeto.generacion) ?: return null
        } else {
            crudo
        }
        return inflar(util)
    }

    /** Un objeto que solo contiene un número: el largo referenciado. */
    private fun largoIndirecto(texto: String, objeto: Int): Int? =
        Regex("""(?:^|[^0-9])$objeto\s+\d+\s+obj\s*(\d+)\s*endobj""")
            .find(texto)?.groupValues?.get(1)?.toIntOrNull()

    private fun inflar(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(bytes, 0, bytes.size)
            val salida = ByteArrayOutputStream(bytes.size * 4)
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0) break
                salida.write(buffer, 0, n)
            }
            salida.toString(Charsets.ISO_8859_1.name())
        } catch (e: Exception) {
            // Streams de imágenes u otros filtros: no son texto, se descartan.
            null
        } finally {
            inflater.end()
        }
    }

    // --- Fuentes -------------------------------------------------------------

    /**
     * Mapa `nombre de recurso -> fuente` para todo el documento.
     *
     * El nombre (`/F1`) es local a los recursos de cada página, así que en teoría
     * podría apuntar a fuentes distintas en páginas distintas. En los extractos
     * reales no pasa: el productor emite una sola tabla y la reusa en todas las
     * páginas. Se resuelve una vez, y en el improbable caso de un choque gana la
     * primera definición, que es lo que hacía el lector antes de existir esto.
     */
    private fun leerFuentes(
        texto: String,
        objetos: List<Objeto>,
        contenidos: Map<Int, String>,
    ): Map<String, Fuente> {
        // Igual que con los contenidos: gana el primero, que es el real.
        val porNumero = objetos.reversed().associateBy { it.numero }
        val fuentes = mutableMapOf<String, Fuente>()

        for (dict in DICT_FUENTES.findAll(texto)) {
            for (ref in REFERENCIA.findAll(dict.groupValues[1])) {
                val nombre = ref.groupValues[1]
                if (nombre in fuentes) continue
                val cabecera = porNumero[ref.groupValues[2].toIntOrNull()]?.cabecera ?: continue

                val aUnicode = Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""").find(cabecera)
                    ?.groupValues?.get(1)?.toIntOrNull()
                    ?.let { contenidos[it] }
                    ?.let { leerCMap(it) }
                    ?: emptyMap()

                fuentes[nombre] = Fuente(
                    dosBytes = cabecera.contains("/Type0") || cabecera.contains("/Identity-H"),
                    aUnicode = aUnicode,
                )
            }
        }
        return fuentes
    }

    /**
     * Lee un `/ToUnicode`, que es un CMap en texto plano con dos formas:
     *
     *     beginbfchar  <0003> <0020>                  endbfchar
     *     beginbfrange <0024> <0039> <0041>           endbfrange
     *     beginbfrange <0024> <0026> [<0041> <0042>]  endbfrange
     *
     * El destino va en UTF-16BE y puede ocupar varias unidades: una ligadura como
     * "fi" es un solo glifo y dos caracteres.
     */
    private fun leerCMap(cmap: String): Map<Int, String> {
        val mapa = mutableMapOf<Int, String>()

        for (bloque in Regex("""beginbfchar(.*?)endbfchar""", RegexOption.DOT_MATCHES_ALL)
            .findAll(cmap)) {
            for (par in Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
                .findAll(bloque.groupValues[1])) {
                val codigo = par.groupValues[1].toIntOrNull(16) ?: continue
                mapa[codigo] = deUtf16(par.groupValues[2])
            }
        }

        for (bloque in Regex("""beginbfrange(.*?)endbfrange""", RegexOption.DOT_MATCHES_ALL)
            .findAll(cmap)) {
            val cuerpo = bloque.groupValues[1]

            for (rango in Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
                .findAll(cuerpo)) {
                val desde = rango.groupValues[1].toIntOrNull(16) ?: continue
                val hasta = rango.groupValues[2].toIntOrNull(16) ?: continue
                val destino = rango.groupValues[3].toIntOrNull(16) ?: continue
                if (hasta < desde || hasta - desde > 0xFFFF) continue
                for (c in desde..hasta) mapa[c] = (destino + c - desde).toChar().toString()
            }

            for (lista in Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*\[(.*?)]""",
                RegexOption.DOT_MATCHES_ALL).findAll(cuerpo)) {
                val desde = lista.groupValues[1].toIntOrNull(16) ?: continue
                Regex("""<([0-9A-Fa-f]+)>""").findAll(lista.groupValues[3])
                    .forEachIndexed { i, m -> mapa[desde + i] = deUtf16(m.groupValues[1]) }
            }
        }

        return mapa
    }

    /** `00410042` -> "AB". El destino del CMap va siempre en UTF-16BE. */
    private fun deUtf16(hex: String): String {
        val faltan = (4 - hex.length % 4) % 4
        val limpio = "0".repeat(faltan) + hex
        return buildString {
            for (i in limpio.indices step 4) {
                val unidad = limpio.substring(i, i + 4).toIntOrNull(16) ?: continue
                append(unidad.toChar())
            }
        }
    }

    /**
     * Traduce los bytes de una cadena con la fuente que estaba activa.
     *
     * Sin fuente conocida se dejan pasar tal cual: es lo que hacía el lector
     * antes, y es lo correcto para las fuentes estándar, donde el byte ya es el
     * carácter.
     */
    private fun decodificar(bytes: String, fuente: Fuente?): String {
        if (fuente == null) return bytes

        if (!fuente.dosBytes) {
            if (fuente.aUnicode.isEmpty()) return bytes
            return buildString {
                bytes.forEach { append(fuente.aUnicode[it.code and 0xFF] ?: it.toString()) }
            }
        }

        // En una fuente compuesta un byte suelto al final no forma glifo: sobra.
        return buildString {
            var i = 0
            while (i + 1 < bytes.length) {
                val codigo = ((bytes[i].code and 0xFF) shl 8) or (bytes[i + 1].code and 0xFF)
                append(fuente.aUnicode[codigo].orEmpty())
                i += 2
            }
        }
    }

    // --- Texto ---------------------------------------------------------------

    /**
     * Recorre los operadores de la página llevando la matriz de texto.
     *
     * `Tm` fija la línea de forma absoluta; `Td` la desplaza acumulando. En ambos
     * casos la posición actual se reinicia al comienzo de la línea nueva.
     */
    private fun filasDePagina(
        contenido: String,
        fuentes: Map<String, Fuente>,
    ): List<List<String>> {
        var lineaX = 0.0
        var lineaY = 0.0
        var x = 0.0
        var y = 0.0
        var fuente: Fuente? = null

        val celdas = mutableListOf<Triple<Double, Double, String>>()

        for (m in TOKEN.findAll(contenido)) {
            when {
                m.groupValues[1].isNotEmpty() -> {
                    lineaX = 0.0; lineaY = 0.0; x = 0.0; y = 0.0
                }

                m.groups[2] != null -> fuente = fuentes[m.groupValues[2]]

                m.groupValues[3].isNotEmpty() -> {
                    lineaX += m.groupValues[3].toDoubleOrNull() ?: 0.0
                    lineaY += m.groupValues[4].toDoubleOrNull() ?: 0.0
                    x = lineaX; y = lineaY
                }

                m.groupValues[5].isNotEmpty() -> {
                    lineaX = m.groupValues[5].toDoubleOrNull() ?: 0.0
                    lineaY = m.groupValues[6].toDoubleOrNull() ?: 0.0
                    x = lineaX; y = lineaY
                }

                m.groups[7] != null -> {
                    // El kerning va entre cadenas y no aporta caracteres. Se
                    // concatenan los bytes ANTES de traducir: en una fuente de dos
                    // bytes, decodificar cada trozo por separado partiría el glifo
                    // que quedara a caballo entre dos cadenas.
                    val crudo = CADENA.findAll(m.groupValues[7])
                        .joinToString("") { bytesDeCadena(it) }
                    val texto = decodificar(crudo, fuente)
                    if (texto.isNotBlank()) celdas += Triple(x, y, texto)
                }

                m.groups[8] != null -> {
                    val texto = decodificar(desescapar(m.groupValues[8]), fuente)
                    if (texto.isNotBlank()) celdas += Triple(x, y, texto)
                }

                m.groups[9] != null -> {
                    val texto = decodificar(deHex(m.groupValues[9]), fuente)
                    if (texto.isNotBlank()) celdas += Triple(x, y, texto)
                }
            }
        }

        // Agrupar por Y con tolerancia: la misma fila puede variar unas décimas.
        return celdas
            .sortedWith(compareByDescending<Triple<Double, Double, String>> { it.second }
                .thenBy { it.first })
            .fold(mutableListOf<MutableList<Triple<Double, Double, String>>>()) { acc, celda ->
                val ultima = acc.lastOrNull()
                if (ultima != null && kotlin.math.abs(ultima.first().second - celda.second) <= TOLERANCIA_FILA) {
                    ultima += celda
                } else {
                    acc += mutableListOf(celda)
                }
                acc
            }
            .map { fila -> fila.sortedBy { it.first }.map { it.third.trim() } }
    }

    /**
     * Los bytes de una cadena de un TJ, sea cual sea su notación.
     *
     * El grupo 1 del match es la forma literal `(...)` y el 2 la hexadecimal
     * `<...>`. Solo uno viene lleno.
     */
    private fun bytesDeCadena(m: MatchResult): String =
        if (m.groups[1] != null) desescapar(m.groupValues[1]) else deHex(m.groupValues[2])

    /**
     * `<00010002>` -> los bytes 0x00 0x01 0x00 0x02, como texto latin-1.
     *
     * Es la otra forma de escribir una cadena en un PDF. El export de cuentas de
     * Bancolombia la usa con fuentes CID, donde cada glifo son dos bytes; se
     * devuelven crudos para que [decodificar] los junte de a pares y los traduzca
     * con el `/ToUnicode`, igual que haría con una cadena literal.
     */
    private fun deHex(hex: String): String {
        val limpio = hex.filterNot { it.isWhitespace() }
        // Un dígito impar al final se completa con 0, según la especificación.
        val par = if (limpio.length % 2 == 0) limpio else limpio + "0"
        return buildString {
            for (i in par.indices step 2) {
                append((par.substring(i, i + 2).toIntOrNull(16) ?: 0).toChar())
            }
        }
    }

    /**
     * Deshace los escapes de una cadena PDF, byte a byte.
     *
     * Hay que cubrir la tabla entera —`\n \r \t \b \f \( \) \\` y los octales—
     * y no solo los paréntesis: en una fuente de dos bytes, el código `0x0008`
     * se escribe `\b`, y tratar esos dos caracteres como bytes desplazaba el
     * resto de la cadena medio glifo. Así, `2.16%` se leía `2.16y`.
     */
    internal fun desescapar(texto: String): String = buildString {
        var i = 0
        while (i < texto.length) {
            val c = texto[i]
            if (c != '\\') {
                append(c); i++; continue
            }

            i++
            if (i >= texto.length) break
            val siguiente = texto[i]

            when {
                siguiente in '0'..'7' -> {
                    var octal = 0
                    var digitos = 0
                    while (i < texto.length && texto[i] in '0'..'7' && digitos < 3) {
                        octal = octal * 8 + (texto[i] - '0'); i++; digitos++
                    }
                    append((octal and 0xFF).toChar())
                }

                // Una barra al final de línea parte la cadena sin aportar nada.
                siguiente == '\n' || siguiente == '\r' -> i++

                else -> {
                    append(PdfDecryptor.escape(siguiente)); i++
                }
            }
        }
    }
}
