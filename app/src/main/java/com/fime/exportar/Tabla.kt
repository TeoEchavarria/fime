package com.fime.exportar

/**
 * El encabezado que llevan todas las hojas de tabla del libro.
 *
 * Deja siempre la primera fila de datos en [Plano.PRIMERA_FILA], que es lo que
 * permite calcular los rangos de una hoja desde otra sin haberla escrito todavía.
 */
internal fun HojaExcel.encabezarTabla(
    rotulo: String,
    explicacion: String,
    columnas: List<String>,
) {
    fila(titulo(rotulo))
    fila(nota(explicacion))
    blanco()
    fila(columnas.map { encabezado(it) })

    check(proximaFila == Plano.PRIMERA_FILA) {
        "El encabezado dejó los datos en la fila $proximaFila y el libro los busca " +
            "en la ${Plano.PRIMERA_FILA}"
    }

    congelarFilas = Plano.FILA_ENCABEZADO
    filaDeFiltro = Plano.FILA_ENCABEZADO
}

/**
 * Escribe las filas de una tabla, incluidas las de reserva.
 *
 * Las de reserva son las que hacen que el libro siga sirviendo cuando el usuario
 * añade un concepto: van vacías pero **con las fórmulas ya puestas**, así que
 * basta escribir la descripción y el monto para que la deuda entre al plan, a
 * los totales y al reparto por categorías. Sin ellas habría que copiar fórmulas
 * a mano y el archivo dejaría de ser funcional a la primera edición.
 *
 * @param construir recibe el número de fila y el dato de esa posición, que es
 *   `null` en las de reserva.
 */
internal fun <T> HojaExcel.filasDeTabla(
    datos: List<T>,
    filas: Int,
    construir: (fila: Int, dato: T?) -> List<Celda>,
) {
    repeat(filas) { indice ->
        val numeroDeFila = Plano.PRIMERA_FILA + indice
        fila(construir(numeroDeFila, datos.getOrNull(indice)))
    }
    ultimaFilaConDatos = proximaFila - 1
}

/** Una nota al pie, separada de la tabla, para explicar de dónde salió todo. */
internal fun HojaExcel.pie(vararg lineas: String) {
    blanco()
    lineas.forEach { fila(nota(it)) }
}

/**
 * Referencia a una celda de **esta misma fila**, con la columna fija.
 *
 * Fijar la columna y dejar libre la fila (`$E5`) es lo que hace que la fórmula
 * siga siendo correcta cuando el usuario copia una fila hacia abajo para añadir
 * un concepto, que es justo lo que se espera que haga.
 */
internal fun enFila(fila: Int, columna: Int): String =
    Ref.celda(fila, columna, fijarColumna = true)

/** Un tramo horizontal de la fila [fila], por ejemplo el bloque de un escenario. */
internal fun rangoEnFila(fila: Int, desde: Int, hasta: Int): String =
    "${enFila(fila, desde)}:${enFila(fila, hasta)}"
