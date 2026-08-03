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
 */
internal object PdfTextReader {

    /** Dos textos con Y más cercana que esto pertenecen a la misma fila. */
    private const val TOLERANCIA_FILA = 1.5

    private val TOKEN = Regex(
        """(BT)""" +                                            // 1: inicio de bloque
            """|([-\d.]+)\s+([-\d.]+)\s+T[dD]""" +              // 2,3: desplazamiento
            """|1\s+0\s+0\s+1\s+([-\d.]+)\s+([-\d.]+)\s+Tm""" + // 4,5: posición absoluta
            """|\[(.*?)]\s*TJ""" +                              // 6: texto con kerning
            """|\(((?:\\.|[^()\\])*)\)\s*Tj""",                 // 7: texto simple
        RegexOption.DOT_MATCHES_ALL,
    )

    private val CADENA = Regex("""\(((?:\\.|[^()\\])*)\)""", RegexOption.DOT_MATCHES_ALL)
    private val OCTAL = Regex("""\\([0-7]{1,3})""")

    /**
     * `/Length` seguido de `stream`. La longitud puede ser un número literal
     * (`/Length 512`) o una referencia indirecta (`/Length 20 0 R`), y hay que
     * distinguirlas: tomar el primer número de la referencia daría 20 bytes.
     */
    private val CABECERA_STREAM =
        Regex("""/Length\s+(\d+)(\s+\d+\s+R)?[^>]*>>\s*stream\r?\n""")

    /** Un objeto que solo contiene un número: el largo referenciado. */
    private fun largoIndirecto(texto: String, objeto: Int): Int? =
        Regex("""(?:^|[^0-9])$objeto\s+0\s+obj\s*(\d+)\s*endobj""")
            .find(texto)?.groupValues?.get(1)?.toIntOrNull()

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

        val filas = mutableListOf<List<String>>()

        // Las páginas se procesan por separado: las coordenadas Y se repiten en
        // cada una y mezclarlas juntaría filas de páginas distintas.
        for (contenido in extraerStreams(bytes, clave)) {
            if (!contenido.contains("Tm")) continue
            filas += filasDePagina(contenido)
        }

        if (filas.isEmpty()) {
            throw ExtractoInvalidoException("No se pudo extraer texto del PDF")
        }
        return filas
    }

    /**
     * Extrae y descomprime los streams del documento.
     *
     * Los límites se toman del `/Length` de cada stream y **no** buscando la
     * marca `endstream`: los datos binarios —sobre todo cifrados— contienen esa
     * secuencia de bytes por casualidad y el recorte queda corto. Con el PDF
     * cifrado eso hacía que no se descomprimiera ninguno de los 9 streams.
     */
    private fun extraerStreams(bytes: ByteArray, clave: ByteArray?): List<String> {
        val resultado = mutableListOf<String>()
        val texto = bytes.toString(Charsets.ISO_8859_1)

        for (m in CABECERA_STREAM.findAll(texto)) {
            val numero = m.groupValues[1].toIntOrNull() ?: continue
            // Con referencia indirecta, el número capturado es el del objeto.
            val largo = if (m.groupValues[2].isNotEmpty()) {
                largoIndirecto(texto, numero) ?: continue
            } else {
                numero
            }
            val desde = m.range.last + 1
            val hasta = (desde + largo).coerceAtMost(bytes.size)
            if (hasta <= desde) continue

            val crudo = bytes.copyOfRange(desde, hasta)
            val util = if (clave != null) {
                PdfDecryptor.descifrarStream(crudo, clave) ?: continue
            } else {
                crudo
            }
            inflar(util, 0, util.size)?.let { resultado += it }
        }
        return resultado
    }

    private fun inflar(bytes: ByteArray, desde: Int, largo: Int): String? {
        if (largo <= 0) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(bytes, desde, largo)
            val salida = ByteArrayOutputStream(largo * 4)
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

    /**
     * Recorre los operadores de la página llevando la matriz de texto.
     *
     * `Tm` fija la línea de forma absoluta; `Td` la desplaza acumulando. En ambos
     * casos la posición actual se reinicia al comienzo de la línea nueva.
     */
    private fun filasDePagina(contenido: String): List<List<String>> {
        var lineaX = 0.0
        var lineaY = 0.0
        var x = 0.0
        var y = 0.0

        val celdas = mutableListOf<Triple<Double, Double, String>>()

        for (m in TOKEN.findAll(contenido)) {
            when {
                m.groupValues[1].isNotEmpty() -> {
                    lineaX = 0.0; lineaY = 0.0; x = 0.0; y = 0.0
                }

                m.groupValues[2].isNotEmpty() -> {
                    lineaX += m.groupValues[2].toDoubleOrNull() ?: 0.0
                    lineaY += m.groupValues[3].toDoubleOrNull() ?: 0.0
                    x = lineaX; y = lineaY
                }

                m.groupValues[4].isNotEmpty() -> {
                    lineaX = m.groupValues[4].toDoubleOrNull() ?: 0.0
                    lineaY = m.groupValues[5].toDoubleOrNull() ?: 0.0
                    x = lineaX; y = lineaY
                }

                m.groups[6] != null -> {
                    // El kerning va entre cadenas y no aporta caracteres.
                    val texto = CADENA.findAll(m.groupValues[6])
                        .joinToString("") { desescapar(it.groupValues[1]) }
                    if (texto.isNotBlank()) celdas += Triple(x, y, texto)
                }

                m.groups[7] != null -> {
                    val texto = desescapar(m.groupValues[7])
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

    /** Convierte los escapes del PDF: octales (`\332` = Ú) y paréntesis. */
    private fun desescapar(texto: String): String {
        val conOctales = OCTAL.replace(texto) { m ->
            m.groupValues[1].toInt(8).toChar().toString()
        }
        return conOctales
            .replace("\\(", "(")
            .replace("\\)", ")")
            .replace("\\\\", "\\")
    }

    private fun indiceDe(datos: ByteArray, patron: ByteArray, desde: Int): Int {
        outer@ for (i in desde..datos.size - patron.size) {
            for (j in patron.indices) {
                if (datos[i + j] != patron[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
