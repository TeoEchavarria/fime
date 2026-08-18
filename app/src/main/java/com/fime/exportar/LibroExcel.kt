package com.fime.exportar

import java.time.LocalDate

/**
 * Cómo se pinta una celda.
 *
 * El orden **importa**: `XlsxWriter` escribe los estilos del libro en este mismo
 * orden, así que el ordinal de cada valor es su índice dentro de `cellXfs`.
 * Reordenar el enum sin tocar el escritor repinta el libro entero.
 */
internal enum class Formato {
    /** Texto corriente. */
    NORMAL,

    /** Título de la hoja. */
    TITULO,

    /** Encabezado de una sección dentro de la hoja. */
    SECCION,

    /** Fila de encabezado de una tabla: blanco sobre fondo oscuro. */
    ENCABEZADO,

    /** Explicación en gris, para las notas al pie de cada hoja. */
    NOTA,

    /** Etiqueta de una fila de "concepto: valor". */
    ETIQUETA,

    MONEDA,

    /** Moneda de un total: en negrita. */
    MONEDA_FUERTE,

    /** Tasas: cuatro decimales, porque 2.1285 % no es 2.13 %. */
    PORCENTAJE,

    /** Proporciones de lectura rápida (carga financiera, % que no amortiza). */
    PORCENTAJE_CORTO,

    ENTERO,

    DECIMAL,

    FECHA,

    // --- Celdas que el usuario puede sobrescribir, resaltadas en amarillo ---

    EDITABLE_MONEDA,

    EDITABLE_PORCENTAJE,

    EDITABLE_ENTERO,

    EDITABLE_FECHA,

    EDITABLE_TEXTO,
}

/**
 * Una celda del libro.
 *
 * [Formula] no lleva valor cacheado a propósito: el libro se marca con
 * `fullCalcOnLoad`, así que quien lo abra recalcula todo. Guardar además el
 * resultado que ya calculó la app dejaría dos cifras que pueden discrepar, y la
 * que se vería sería justamente la vieja.
 */
internal sealed interface Celda {

    val formato: Formato

    data class Vacia(override val formato: Formato = Formato.NORMAL) : Celda

    data class Texto(val valor: String, override val formato: Formato = Formato.NORMAL) : Celda

    data class Numero(val valor: Double, override val formato: Formato = Formato.DECIMAL) : Celda

    /**
     * @param expresion sin el `=` inicial y **siempre con coma** como separador de
     *   argumentos: el formato de archivo es así en cualquier idioma, y Excel la
     *   traduce al punto y coma al mostrarla si la configuración regional lo pide.
     */
    data class Formula(
        val expresion: String,
        override val formato: Formato = Formato.MONEDA,
    ) : Celda
}

// --- Atajos de construcción, para que armar una fila se lea como la fila ---

internal val nada: Celda get() = Celda.Vacia()

internal fun texto(valor: String, formato: Formato = Formato.NORMAL) = Celda.Texto(valor, formato)

internal fun etiqueta(valor: String) = Celda.Texto(valor, Formato.ETIQUETA)

internal fun nota(valor: String) = Celda.Texto(valor, Formato.NOTA)

internal fun titulo(valor: String) = Celda.Texto(valor, Formato.TITULO)

internal fun seccion(valor: String) = Celda.Texto(valor, Formato.SECCION)

internal fun encabezado(valor: String) = Celda.Texto(valor, Formato.ENCABEZADO)

internal fun moneda(valor: Double, formato: Formato = Formato.MONEDA) = Celda.Numero(valor, formato)

internal fun porcentaje(valor: Double, formato: Formato = Formato.PORCENTAJE) =
    Celda.Numero(valor, formato)

internal fun entero(valor: Int, formato: Formato = Formato.ENTERO) =
    Celda.Numero(valor.toDouble(), formato)

internal fun decimal(valor: Double) = Celda.Numero(valor, Formato.DECIMAL)

internal fun formula(expresion: String, formato: Formato = Formato.MONEDA) =
    Celda.Formula(expresion, formato)

/**
 * Una fecha, como el número de serie que entiende Excel.
 *
 * Se guarda como número y no como texto para que `EDATE`, `AÑO` y las restas de
 * fechas del libro funcionen sobre ella.
 */
internal fun fecha(valor: LocalDate, formato: Formato = Formato.FECHA) =
    Celda.Numero(serialExcel(valor), formato)

/**
 * Día 0 del calendario de Excel: 1899-12-30.
 *
 * No es 1899-12-31 por el bisiesto de 1900 que Excel arrastra desde Lotus 1-2-3:
 * la hoja cree que ese año tuvo 29 de febrero. Con el origen corrido, las fechas
 * posteriores a marzo de 1900 —o sea, todas las que le importan a la app— caen
 * donde deben.
 */
private val ORIGEN_EXCEL: LocalDate = LocalDate.of(1899, 12, 30)

internal fun serialExcel(dia: LocalDate): Double =
    (dia.toEpochDay() - ORIGEN_EXCEL.toEpochDay()).toDouble()

/**
 * Una hoja en construcción.
 *
 * Va llevando la cuenta de las filas escritas para poder devolver el número de
 * cada una: las fórmulas del libro se arman con esas posiciones, y calcularlas a
 * mano es la forma segura de que una fila de más en cualquier parte desplace un
 * rango sin que nadie se entere.
 */
internal class HojaExcel(val nombre: String) {

    private val contenido = mutableListOf<List<Celda>>()

    val filas: List<List<Celda>> get() = contenido

    /** Cuántas filas de arriba quedan fijas al desplazarse. 0 = ninguna. */
    var congelarFilas: Int = 0

    /** Fila (base 1) del encabezado que lleva el filtro desplegable. */
    var filaDeFiltro: Int? = null

    /**
     * Última fila que abarca el filtro.
     *
     * Va aparte del total de filas porque debajo de la tabla van las notas al
     * pie, y un filtro que las incluya las mete en el desplegable como si fueran
     * datos.
     */
    var ultimaFilaConDatos: Int? = null

    /** Ancho de cada columna, por índice base 0. */
    val anchos = mutableMapOf<Int, Double>()

    /** Número (base 1) que tendrá la próxima fila que se escriba. */
    val proximaFila: Int get() = contenido.size + 1

    /** Escribe una fila y devuelve su número (base 1). */
    fun fila(vararg celdas: Celda): Int = fila(celdas.toList())

    fun fila(celdas: List<Celda>): Int {
        // `add` explícito: con `+=`, una fila es a la vez el elemento que se
        // quiere añadir y una colección de celdas, y Kotlin resuelve lo segundo.
        contenido.add(celdas)
        return contenido.size
    }

    /** Una fila en blanco, para dar aire entre bloques. */
    fun blanco(cuantas: Int = 1) {
        repeat(cuantas) { contenido.add(emptyList()) }
    }

    fun ancho(columna: Int, ancho: Double) {
        anchos[columna] = ancho
    }

    /** Anchos de las primeras columnas, en orden. */
    fun anchos(vararg valores: Double) {
        valores.forEachIndexed { indice, ancho -> anchos[indice] = ancho }
    }
}

/**
 * Un rango con nombre.
 *
 * Es lo que hace que el libro aguante que le inserten o le borren filas: al
 * insertar dentro del rango, Excel corre el nombre solo y todas las fórmulas que
 * lo usan siguen apuntando a la tabla completa. Con referencias sueltas
 * (`Deudas!$F$9:$F$40`) habría que corregirlas una por una.
 */
internal data class NombreDefinido(val nombre: String, val referencia: String)

/** El libro entero, listo para que [XlsxWriter] lo escriba. */
internal class LibroExcel {

    private val hojas = mutableListOf<HojaExcel>()
    private val nombres = mutableListOf<NombreDefinido>()

    val hojasDelLibro: List<HojaExcel> get() = hojas
    val nombresDefinidos: List<NombreDefinido> get() = nombres

    fun hoja(nombre: String, bloque: HojaExcel.() -> Unit): HojaExcel =
        HojaExcel(nombreValido(nombre)).apply(bloque).also { hojas += it }

    fun nombrar(nombre: String, referencia: String) {
        nombres += NombreDefinido(nombre, referencia)
    }

    /**
     * Excel rechaza el libro entero si un nombre de pestaña pasa de 31 caracteres
     * o lleva `[]:*?/\`. Vale más recortarlo que abrir un archivo dañado.
     */
    private fun nombreValido(nombre: String): String =
        nombre.replace(Regex("""[\[\]:*?/\\]"""), " ").take(31)
}

/** Referencias de estilo A1, que es como se escriben las fórmulas del libro. */
internal object Ref {

    /** 0 -> "A", 25 -> "Z", 26 -> "AA". */
    fun columna(indice: Int): String {
        var restante = indice
        val letras = StringBuilder()
        while (restante >= 0) {
            letras.insert(0, 'A' + restante % 26)
            restante = restante / 26 - 1
        }
        return letras.toString()
    }

    /** @param columna base 0, [fila] base 1. */
    fun celda(fila: Int, columna: Int, fijarColumna: Boolean = false, fijarFila: Boolean = false) =
        (if (fijarColumna) "$" else "") + columna(columna) +
            (if (fijarFila) "$" else "") + fila

    /** Una columna entera acotada, como `$F$9:$F$408`. */
    fun rangoVertical(columna: Int, desde: Int, hasta: Int): String =
        "${celda(desde, columna, fijarColumna = true, fijarFila = true)}:" +
            celda(hasta, columna, fijarColumna = true, fijarFila = true)

    fun rangoHorizontal(fila: Int, desde: Int, hasta: Int): String =
        "${celda(fila, desde, fijarColumna = true, fijarFila = true)}:" +
            celda(fila, hasta, fijarColumna = true, fijarFila = true)

    /**
     * El nombre de la hoja como se escribe dentro de una fórmula. Va entre
     * comillas simples si lleva espacios o acentos, que es el caso de casi todas
     * las de este libro ("Plan base", "Créditos mes a mes").
     */
    fun hoja(nombre: String): String =
        if (nombre.all { it.isLetterOrDigit() && it.code < 128 || it == '_' }) nombre
        else "'${nombre.replace("'", "''")}'"

    fun en(hoja: String, referencia: String): String = "${hoja(hoja)}!$referencia"
}
