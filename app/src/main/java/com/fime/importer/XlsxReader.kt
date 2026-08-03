package com.fime.importer

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Lector mínimo de hojas de cálculo `.xlsx`.
 *
 * Un `.xlsx` es un ZIP con XML adentro, así que se lee con `java.util.zip` y SAX,
 * ambos incluidos en Android. Se hizo a mano porque las librerías habituales no
 * sirven aquí: Apache POI pesa decenas de megas y `fastexcel-reader` depende de
 * StAX (`javax.xml.stream`), una API que Android no trae — falla en tiempo de
 * ejecución con `ClassNotFoundException: com.fasterxml.aalto.AsyncXMLInputFactory`.
 *
 * Solo extrae texto de celdas, que es lo único que necesita el extracto bancario.
 */
/** Una hoja del libro, con su nombre tal como aparece en las pestanas. */
internal data class Hoja(val nombre: String, val filas: List<List<String>>)

internal object XlsxReader {

    private const val RUTA_SHARED_STRINGS = "xl/sharedStrings.xml"
    private const val PREFIJO_HOJAS = "xl/worksheets/"
    private const val RUTA_LIBRO = "xl/workbook.xml"
    private const val RUTA_RELS = "xl/_rels/workbook.xml.rels"

    /**
     * Devuelve todas las hojas con su nombre, en el orden del libro.
     *
     * Hace falta porque el extracto de una tarjeta con cupo en dolares trae **dos
     * hojas**: `DOLARES` y `PESOS`. Leer solo la primera daba el extracto Amex
     * entero en ceros y hacia parecer que no se debia nada, cuando la deuda real
     * estaba en la segunda hoja.
     */
    fun leerHojas(input: InputStream): List<Hoja> {
        var sharedStrings: ByteArray? = null
        var libro: ByteArray? = null
        var rels: ByteArray? = null
        val hojas = mutableMapOf<String, ByteArray>()

        ZipInputStream(input).use { zip ->
            while (true) {
                val entrada = zip.nextEntry ?: break
                when {
                    entrada.name == RUTA_SHARED_STRINGS -> sharedStrings = zip.readBytes()
                    entrada.name == RUTA_LIBRO -> libro = zip.readBytes()
                    entrada.name == RUTA_RELS -> rels = zip.readBytes()
                    entrada.name.startsWith(PREFIJO_HOJAS) && entrada.name.endsWith(".xml") ->
                        hojas[entrada.name] = zip.readBytes()
                }
                zip.closeEntry()
            }
        }

        if (hojas.isEmpty()) {
            throw ExtractoInvalidoException("El archivo no contiene hojas")
        }

        val textos = sharedStrings?.let { parseSharedStrings(it) } ?: emptyList()
        val nombres = nombresDeHojas(libro, rels)

        // Sin nombres resolubles se conserva el orden del archivo.
        val ordenadas = if (nombres.isEmpty()) {
            hojas.keys.sorted().map { it to it.substringAfterLast('/') }
        } else {
            nombres.filter { hojas.containsKey(it.first) }
        }

        return ordenadas.map { (ruta, nombre) ->
            Hoja(nombre = nombre, filas = parseHoja(hojas.getValue(ruta), textos))
        }
    }

    /**
     * Empareja cada nombre de pestana con su archivo siguiendo las relaciones del
     * libro: el orden de `sheetN.xml` no tiene por que coincidir con el de las
     * pestanas.
     */
    private fun nombresDeHojas(libro: ByteArray?, rels: ByteArray?): List<Pair<String, String>> {
        libro ?: return emptyList()
        rels ?: return emptyList()

        val textoLibro = libro.toString(Charsets.UTF_8)
        val textoRels = rels.toString(Charsets.UTF_8)

        // Los atributos vienen en cualquier orden: en estos archivos el `Id` va
        // DESPUES del `Target`, así que se extrae cada uno por separado.
        val atributo = { etiqueta: String, nombre: String ->
            Regex("$nombre=\"([^\"]+)\"").find(etiqueta)?.groupValues?.get(1)
        }

        val destinoPorId = Regex("<Relationship\\b[^>]*/?>")
            .findAll(textoRels)
            .mapNotNull { rel ->
                val id = atributo(rel.value, "Id") ?: return@mapNotNull null
                val target = atributo(rel.value, "Target") ?: return@mapNotNull null
                id to target
            }
            .toMap()

        return Regex("<(?:[A-Za-z]+:)?sheet\\b[^>]*/?>")
            .findAll(textoLibro)
            .mapNotNull { hoja ->
                val nombre = atributo(hoja.value, "name") ?: return@mapNotNull null
                val id = atributo(hoja.value, "r:id") ?: return@mapNotNull null
                val destino = destinoPorId[id] ?: return@mapNotNull null
                val ruta = if (destino.startsWith("/")) destino.removePrefix("/") else "xl/$destino"
                ruta to nombre
            }
            .toList()
    }

    /**
     * Devuelve la primera hoja como matriz de texto, respetando la posición real
     * de cada celda: las columnas vacías quedan como cadenas vacías.
     */
    fun leerPrimeraHoja(input: InputStream): List<List<String>> {
        var sharedStrings: ByteArray? = null
        var hoja: ByteArray? = null

        ZipInputStream(input).use { zip ->
            while (true) {
                val entrada = zip.nextEntry ?: break
                when {
                    entrada.name == RUTA_SHARED_STRINGS -> sharedStrings = zip.readBytes()

                    // Se toma la primera hoja por orden alfabético (sheet1.xml).
                    entrada.name.startsWith(PREFIJO_HOJAS) &&
                        entrada.name.endsWith(".xml") &&
                        hoja == null -> hoja = zip.readBytes()
                }
                zip.closeEntry()
            }
        }

        val hojaBytes = hoja ?: throw ExtractoInvalidoException(
            "El archivo no parece un Excel válido: no contiene hojas"
        )

        val textos = sharedStrings?.let { parseSharedStrings(it) } ?: emptyList()
        return parseHoja(hojaBytes, textos)
    }

    private fun parser() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = false
    }.newSAXParser()

    /** El nombre puede venir con prefijo de namespace (`x:row`); solo interesa la parte local. */
    private fun local(nombre: String): String = nombre.substringAfterLast(':')

    /**
     * `xl/sharedStrings.xml` guarda los textos repetidos una sola vez; las celdas
     * los referencian por índice.
     */
    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val resultado = mutableListOf<String>()
        val actual = StringBuilder()
        var dentroDeItem = false
        var capturando = false

        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, ln: String?, qn: String, at: Attributes?) {
                when (local(qn)) {
                    "si" -> { dentroDeItem = true; actual.setLength(0) }
                    "t" -> capturando = dentroDeItem
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (capturando) actual.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, ln: String?, qn: String) {
                when (local(qn)) {
                    "t" -> capturando = false
                    "si" -> { resultado += actual.toString(); dentroDeItem = false }
                }
            }
        }

        parser().parse(ByteArrayInputStream(bytes), handler)
        return resultado
    }

    private fun parseHoja(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val filas = mutableListOf<List<String>>()

        var celdasDeFila = mutableMapOf<Int, String>()
        var columnaActual = 0

        /** Respaldo para archivos cuyas celdas no traen la referencia `r`. */
        var siguienteColumna = 0
        var tipoCelda: String? = null
        val valor = StringBuilder()
        var capturando = false

        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, ln: String?, qn: String, at: Attributes?) {
                when (local(qn)) {
                    "row" -> {
                        celdasDeFila = mutableMapOf()
                        siguienteColumna = 0
                    }

                    "c" -> {
                        // La referencia (`r="D12"`) da la columna exacta y hay que
                        // respetarla: sin ella una fila con huecos desplazaría los
                        // valores a la izquierda. Pero no todos los generadores la
                        // escriben —los extractos de crédito de Bancolombia omiten
                        // `r` por completo—, así que se lleva un contador secuencial
                        // como respaldo. Sin él todas las celdas caerían en la
                        // columna 0 y se sobrescribirían entre sí.
                        columnaActual = at?.getValue("r")
                            ?.let { columnaDeReferencia(it) }
                            ?: siguienteColumna
                        siguienteColumna = columnaActual + 1
                        tipoCelda = at?.getValue("t")
                        valor.setLength(0)
                    }

                    // `v` es el valor; `t` aparece dentro de `is` en cadenas embebidas.
                    "v", "t" -> capturando = true
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (capturando) valor.appendRange(ch, start, start + length)
            }

            override fun endElement(uri: String?, ln: String?, qn: String) {
                when (local(qn)) {
                    "v", "t" -> capturando = false

                    "c" -> {
                        val texto = valor.toString()
                        val resuelto = if (tipoCelda == "s") {
                            // Índice a la tabla de textos compartidos.
                            texto.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                        } else {
                            texto
                        }
                        if (resuelto.isNotEmpty()) celdasDeFila[columnaActual] = resuelto
                        valor.setLength(0)
                    }

                    "row" -> {
                        val ultima = celdasDeFila.keys.maxOrNull() ?: -1
                        filas += (0..ultima).map { celdasDeFila[it].orEmpty().trim() }
                    }
                }
            }
        }

        parser().parse(ByteArrayInputStream(bytes), handler)
        return filas
    }

    /** `"D12"` -> 3. Convierte las letras de la referencia en índice de columna base 0. */
    private fun columnaDeReferencia(ref: String): Int {
        var indice = 0
        for (c in ref) {
            if (!c.isLetter()) break
            indice = indice * 26 + (c.uppercaseChar() - 'A' + 1)
        }
        return (indice - 1).coerceAtLeast(0)
    }
}
