package com.fime.exportar

import java.io.OutputStream
import java.math.BigDecimal
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/**
 * Escritor mínimo de hojas de cálculo `.xlsx`.
 *
 * La contraparte de [com.fime.importer.XlsxReader], y por el mismo motivo: un
 * `.xlsx` es un ZIP con XML adentro y las librerías habituales no caben en una
 * app de Android —Apache POI pesa decenas de megas y `fastexcel` depende de StAX,
 * que Android no trae—. Escribir el formato es bastante más simple que leerlo:
 * aquí se genera, no hay que adivinar qué generó otro.
 *
 * Dos decisiones sostienen todo el libro:
 *
 *  - **`fullCalcOnLoad`**: las celdas de fórmula se escriben sin resultado
 *    cacheado y el libro pide recalcular al abrirse. Así lo que ve el usuario es
 *    siempre lo que dicen las fórmulas, y no una cifra vieja que la app calculó
 *    antes de que él editara nada.
 *  - **Cadenas embebidas** (`t="inlineStr"`) en vez de la tabla de textos
 *    compartidos: cuesta unos kilobytes más y ahorra un índice global que habría
 *    que mantener coherente entre once hojas.
 */
internal object XlsxWriter {

    fun escribir(libro: LibroExcel, salida: OutputStream) {
        ZipOutputStream(salida).use { zip ->
            val hojas = libro.hojasDelLibro

            zip.parte("[Content_Types].xml", contentTypes(hojas.size))
            zip.parte("_rels/.rels", relsRaiz())
            zip.parte("xl/workbook.xml", workbook(libro))
            zip.parte("xl/_rels/workbook.xml.rels", relsLibro(hojas.size))
            zip.parte("xl/styles.xml", styles())

            hojas.forEachIndexed { indice, hoja ->
                zip.parte("xl/worksheets/sheet${indice + 1}.xml", worksheet(hoja))
            }
        }
    }

    private fun ZipOutputStream.parte(ruta: String, contenido: String) {
        putNextEntry(ZipEntry(ruta))
        write(contenido.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    // --- Partes del paquete ---------------------------------------------------

    private const val CABECERA = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""

    private const val NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val NS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    private fun contentTypes(hojas: Int): String = buildString {
        append(CABECERA)
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append(
            """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>"""
        )
        repeat(hojas) { indice ->
            append(
                """<Override PartName="/xl/worksheets/sheet${indice + 1}.xml" """ +
                    """ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
            )
        }
        append(
            """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>"""
        )
        append("</Types>")
    }

    private fun relsRaiz(): String =
        CABECERA +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="$NS_REL/officeDocument" Target="xl/workbook.xml"/>""" +
            "</Relationships>"

    private fun relsLibro(hojas: Int): String = buildString {
        append(CABECERA)
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        repeat(hojas) { indice ->
            append(
                """<Relationship Id="rId${indice + 1}" Type="$NS_REL/worksheet" """ +
                    """Target="worksheets/sheet${indice + 1}.xml"/>"""
            )
        }
        append("""<Relationship Id="rId${hojas + 1}" Type="$NS_REL/styles" Target="styles.xml"/>""")
        append("</Relationships>")
    }

    /**
     * El orden de los hijos no es negociable: el esquema pide `sheets`, después
     * `definedNames` y de último `calcPr`. Invertirlos hace que Excel declare el
     * archivo dañado y ofrezca repararlo, perdiendo por el camino los nombres.
     */
    private fun workbook(libro: LibroExcel): String = buildString {
        append(CABECERA)
        append("""<workbook xmlns="$NS" xmlns:r="$NS_REL">""")

        append("<sheets>")
        libro.hojasDelLibro.forEachIndexed { indice, hoja ->
            append(
                """<sheet name="${esc(hoja.nombre)}" sheetId="${indice + 1}" r:id="rId${indice + 1}"/>"""
            )
        }
        append("</sheets>")

        if (libro.nombresDefinidos.isNotEmpty()) {
            append("<definedNames>")
            libro.nombresDefinidos.forEach { definido ->
                append(
                    """<definedName name="${esc(definido.nombre)}">${esc(definido.referencia)}</definedName>"""
                )
            }
            append("</definedNames>")
        }

        // Sin esto las fórmulas se abrirían vacías: se escriben sin resultado.
        append("""<calcPr calcId="0" fullCalcOnLoad="1"/>""")
        append("</workbook>")
    }

    private fun worksheet(hoja: HojaExcel): String = buildString {
        append(CABECERA)
        append("""<worksheet xmlns="$NS" xmlns:r="$NS_REL">""")

        if (hoja.congelarFilas > 0) {
            val primeraLibre = hoja.congelarFilas + 1
            append("""<sheetViews><sheetView workbookViewId="0">""")
            append(
                """<pane ySplit="${hoja.congelarFilas}" topLeftCell="A$primeraLibre" """ +
                    """activePane="bottomLeft" state="frozen"/>"""
            )
            append("""<selection pane="bottomLeft" activeCell="A$primeraLibre" sqref="A$primeraLibre"/>""")
            append("""</sheetView></sheetViews>""")
        }

        if (hoja.anchos.isNotEmpty()) {
            append("<cols>")
            hoja.anchos.toSortedMap().forEach { (columna, ancho) ->
                append(
                    """<col min="${columna + 1}" max="${columna + 1}" """ +
                        """width="${numero(ancho)}" customWidth="1"/>"""
                )
            }
            append("</cols>")
        }

        append("<sheetData>")
        hoja.filas.forEachIndexed { indice, celdas ->
            val numeroDeFila = indice + 1
            if (celdas.isEmpty()) return@forEachIndexed
            append("""<row r="$numeroDeFila">""")
            celdas.forEachIndexed { columna, celda ->
                append(celdaXml(celda, numeroDeFila, columna))
            }
            append("</row>")
        }
        append("</sheetData>")

        // Va después de sheetData porque el esquema lo exige en ese orden.
        hoja.filaDeFiltro?.let { encabezado ->
            val ultimaColumna = hoja.filas.maxOfOrNull { it.size }?.minus(1) ?: 0
            val ultimaFila = hoja.ultimaFilaConDatos ?: hoja.filas.size
            append(
                """<autoFilter ref="${Ref.celda(encabezado, 0)}:${Ref.celda(ultimaFila, ultimaColumna)}"/>"""
            )
        }

        append("</worksheet>")
    }

    private fun celdaXml(celda: Celda, fila: Int, columna: Int): String {
        val referencia = Ref.celda(fila, columna)
        val estilo = celda.formato.ordinal

        return when (celda) {
            is Celda.Vacia ->
                if (estilo == 0) "" else """<c r="$referencia" s="$estilo"/>"""

            is Celda.Texto ->
                if (celda.valor.isEmpty()) """<c r="$referencia" s="$estilo"/>"""
                else """<c r="$referencia" s="$estilo" t="inlineStr">""" +
                    """<is><t xml:space="preserve">${esc(celda.valor)}</t></is></c>"""

            is Celda.Numero ->
                """<c r="$referencia" s="$estilo"><v>${numero(celda.valor)}</v></c>"""

            // Sin <v>: el resultado lo pone quien abra el libro.
            is Celda.Formula ->
                """<c r="$referencia" s="$estilo"><f>${esc(celda.expresion)}</f></c>"""
        }
    }

    // --- Estilos --------------------------------------------------------------

    private const val AZUL = "FF1F3864"
    private const val GRIS_TEXTO = "FF7F7F7F"
    private const val AMARILLO_EDITABLE = "FFFFF2CC"
    private const val GRIS_SECCION = "FFEDEDED"

    /**
     * Los formatos numéricos apagan el cero (`;;` al final) a propósito.
     *
     * Las tablas llevan filas de reserva para que el usuario pueda añadir
     * conceptos, y sus columnas calculadas devuelven 0 en vez de texto vacío
     * —`SUMPRODUCT` sobre una celda con `""` revienta con #¡VALOR!—. Ese cero hay
     * que escribirlo pero no mostrarlo: si no, media hoja sería una columna de
     * "$0" que no significa nada.
     */
    private fun styles(): String = buildString {
        append(CABECERA)
        append("""<styleSheet xmlns="$NS">""")

        append("""<numFmts count="6">""")
        append("""<numFmt numFmtId="164" formatCode="&quot;$&quot;#,##0;-&quot;$&quot;#,##0;&quot;&quot;"/>""")
        append("""<numFmt numFmtId="165" formatCode="0.0000%;-0.0000%;&quot;&quot;"/>""")
        append("""<numFmt numFmtId="166" formatCode="#,##0;-#,##0;&quot;&quot;"/>""")
        append("""<numFmt numFmtId="167" formatCode="#,##0.00;-#,##0.00;&quot;&quot;"/>""")
        append("""<numFmt numFmtId="168" formatCode="yyyy\-mm\-dd"/>""")
        append("""<numFmt numFmtId="169" formatCode="0.0%;-0.0%;&quot;&quot;"/>""")
        append("</numFmts>")

        append("""<fonts count="6">""")
        append("""<font><sz val="11"/><name val="Calibri"/></font>""")
        append("""<font><b/><sz val="16"/><color rgb="$AZUL"/><name val="Calibri"/></font>""")
        append("""<font><b/><sz val="12"/><color rgb="$AZUL"/><name val="Calibri"/></font>""")
        append("""<font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>""")
        append("""<font><i/><sz val="10"/><color rgb="$GRIS_TEXTO"/><name val="Calibri"/></font>""")
        append("""<font><b/><sz val="11"/><name val="Calibri"/></font>""")
        append("</fonts>")

        // Los índices 0 y 1 los reserva el formato: si no son "none" y "gray125"
        // en ese orden, Excel repinta el libro con colores que nadie eligió.
        append("""<fills count="5">""")
        append("""<fill><patternFill patternType="none"/></fill>""")
        append("""<fill><patternFill patternType="gray125"/></fill>""")
        append("""<fill><patternFill patternType="solid"><fgColor rgb="$AZUL"/><bgColor indexed="64"/></patternFill></fill>""")
        append("""<fill><patternFill patternType="solid"><fgColor rgb="$AMARILLO_EDITABLE"/><bgColor indexed="64"/></patternFill></fill>""")
        append("""<fill><patternFill patternType="solid"><fgColor rgb="$GRIS_SECCION"/><bgColor indexed="64"/></patternFill></fill>""")
        append("</fills>")

        append("""<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>""")
        append("""<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""")

        // El orden replica el de `Formato`: el ordinal del enum es el índice aquí.
        val estilos = listOf(
            xf(),                                                    // NORMAL
            xf(fuente = 1),                                          // TITULO
            xf(fuente = 2, relleno = 4),                             // SECCION
            xf(fuente = 3, relleno = 2, ajustar = true),             // ENCABEZADO
            xf(fuente = 4),                                          // NOTA
            xf(fuente = 5),                                          // ETIQUETA
            xf(formatoNumero = 164),                                 // MONEDA
            xf(formatoNumero = 164, fuente = 5),                     // MONEDA_FUERTE
            xf(formatoNumero = 165),                                 // PORCENTAJE
            xf(formatoNumero = 169),                                 // PORCENTAJE_CORTO
            xf(formatoNumero = 166),                                 // ENTERO
            xf(formatoNumero = 167),                                 // DECIMAL
            xf(formatoNumero = 168),                                 // FECHA
            xf(formatoNumero = 164, relleno = 3),                    // EDITABLE_MONEDA
            xf(formatoNumero = 165, relleno = 3),                    // EDITABLE_PORCENTAJE
            xf(formatoNumero = 166, relleno = 3),                    // EDITABLE_ENTERO
            xf(formatoNumero = 168, relleno = 3),                    // EDITABLE_FECHA
            xf(relleno = 3),                                         // EDITABLE_TEXTO
        )
        append("""<cellXfs count="${estilos.size}">""")
        estilos.forEach(::append)
        append("</cellXfs>")

        append("""<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""")
        append("</styleSheet>")
    }

    private fun xf(
        formatoNumero: Int = 0,
        fuente: Int = 0,
        relleno: Int = 0,
        ajustar: Boolean = false,
    ): String = buildString {
        append("""<xf numFmtId="$formatoNumero" fontId="$fuente" fillId="$relleno" borderId="0" xfId="0"""")
        if (formatoNumero != 0) append(""" applyNumberFormat="1"""")
        if (fuente != 0) append(""" applyFont="1"""")
        if (relleno != 0) append(""" applyFill="1"""")
        if (ajustar) {
            append("""><alignment wrapText="1" vertical="center"/></xf>""")
        } else {
            append("/>")
        }
    }

    // --- Utilidades -----------------------------------------------------------

    /**
     * Escapa para XML.
     *
     * Se aplica también a las fórmulas, y no es un detalle: cualquier comparación
     * (`IF(G9>=A9,…)`) lleva un `<` o un `>` que sin escapar cierra la etiqueta
     * antes de tiempo y rompe el archivo entero.
     *
     * De paso se filtran los caracteres de control, que XML 1.0 no admite: los
     * nombres de comercio salen de SMS y de extractos, y ahí aparece de todo.
     */
    private fun esc(texto: String): String = buildString(texto.length) {
        texto.forEach { c ->
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c == '\'' -> append("&apos;")
                c == '\t' || c == '\n' || c == '\r' -> append(' ')
                c.code < 0x20 -> Unit
                else -> append(c)
            }
        }
    }

    /**
     * Un número tal como lo acepta el archivo: punto decimal, sin notación
     * científica y sin depender de la configuración regional del teléfono.
     *
     * Se escribe con toda la precisión del `Double`. Redondear aquí, aunque sea a
     * seis decimales, parece inofensivo y no lo es: una tasa mensual derivada de
     * la efectiva anual vale 0.011296432…, y recortarla mueve el interés de un
     * crédito de veinte millones en varios pesos. El formato de la celda decide
     * cuántos decimales se **ven**; el archivo guarda el número entero.
     */
    private fun numero(valor: Double): String = when {
        !valor.isFinite() -> "0"
        valor == 0.0 -> "0"
        valor == Math.rint(valor) && abs(valor) < 1e15 -> valor.toLong().toString()
        // valueOf usa la representación decimal más corta que vuelve al mismo
        // Double; toPlainString evita que salga en notación científica.
        else -> BigDecimal.valueOf(valor).stripTrailingZeros().toPlainString()
    }
}
