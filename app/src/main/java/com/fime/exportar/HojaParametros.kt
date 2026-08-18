package com.fime.exportar

/**
 * Las perillas del modelo.
 *
 * Todo lo que no sale de la base de datos vive aquí, en una sola celda y con un
 * nombre. Las demás hojas se refieren a ellas por ese nombre, así que cambiar el
 * ingreso o el presupuesto en un solo sitio mueve el libro entero.
 */
internal object HojaParametros {

    private const val COL_VALOR = 1

    fun escribir(libro: LibroExcel, datos: DatosExportacion, plano: Plano) {
        // Las filas se anotan según se escriben, en vez de fijarlas en constantes:
        // así, meter una línea de explicación en medio no deja los nombres del
        // libro apuntando a la celda de al lado.
        var filaIngreso = 0
        var filaPresupuesto = 0
        var filaPrimeraCuota = 0
        var filaUmbral = 0
        var filaCargos = 0

        val hoja = libro.hoja(Hojas.PARAMETROS) {
            anchos(38.0, 18.0, 96.0)

            fila(titulo("Parámetros del modelo"))
            fila(nota("Las celdas en amarillo son las que puedes cambiar. Todo lo demás en el libro se recalcula a partir de ellas."))
            blanco()
            fila(seccion("Lo que decides tú"))

            filaIngreso = fila(
                etiqueta("Ingreso mensual"),
                datos.ingresoMensual
                    ?.let { moneda(it, Formato.EDITABLE_MONEDA) }
                    ?: Celda.Vacia(Formato.EDITABLE_MONEDA),
                nota("Solo se usa para medir la carga financiera. Si lo dejas vacío, esa columna queda en blanco y nada más cambia."),
            )

            filaPresupuesto = fila(
                etiqueta("Presupuesto mensual"),
                formula(
                    Ref.en(
                        Hojas.PLAN,
                        Ref.celda(Plano.PRIMERA_FILA, ColPlan.EXIGIDO, fijarColumna = true, fijarFila = true),
                    ),
                    Formato.EDITABLE_MONEDA,
                ),
                nota("Lo que te comprometes a girar cada mes en la hoja «Sosteniendo». Viene con el pago del primer mes; escribe encima cualquier otra cifra."),
            )

            // El mes 1 de la proyección es **el mes en curso**, no el siguiente:
            // la pregunta que responde el plan es cuánto hay que girar a fin de
            // este mes. Anclarlo al siguiente correría un mes entero todas las
            // fechas del libro respecto de lo que muestra la app.
            filaPrimeraCuota = fila(
                etiqueta("Mes de la primera cuota"),
                fecha(datos.hoy.withDayOfMonth(1), Formato.EDITABLE_FECHA),
                nota("A qué mes corresponde el mes 1 de la proyección. Es el mes en curso: la cuota que hay que girar a fin de este mes."),
            )

            filaUmbral = fila(
                etiqueta("Umbral de carga financiera"),
                porcentaje(UMBRAL_POR_DEFECTO, Formato.EDITABLE_PORCENTAJE),
                nota("A partir de qué proporción del ingreso una cuota se considera apretada."),
            )

            blanco()
            fila(seccion("Lo que se deduce de las otras hojas"))

            filaCargos = fila(
                etiqueta("Cargos fijos de tarjetas"),
                formula(
                    "SUMIF(${Nombres.PRODUCTOS_TIPO},\"${Etiquetas.TARJETA}\",${Nombres.PRODUCTOS_CARGOS})"
                ),
                nota("Cuota de manejo de todas las tarjetas. Se paga mientras el producto exista, aunque no se deba nada, así que se proyecta aparte de la deuda."),
            )
            fila(
                etiqueta("Meses proyectados"),
                entero(plano.meses),
                nota("Cuántas filas tienen las hojas de proyección. Si al editar el libro el plan se alarga más allá de este número, la última fila deja de llegar a cero."),
            )
            fila(
                etiqueta("Libro generado el"),
                fecha(datos.hoy),
                nota("Los saldos son los que Fime tenía ese día."),
            )

            pie(
                "De dónde salen los datos de este libro:",
                "· Los extractos y archivos de movimientos que importaste en Fime. La hoja «Movimientos» dice de qué archivo salió cada fila.",
                "· Los SMS del banco, cuando la app tiene permiso para leerlos.",
                "· Lo que registraste a mano en la app.",
                "Nada de esto salió del teléfono para generar el libro: Fime no tiene permiso de internet.",
            )
        }

        libro.nombrar(Nombres.INGRESO, celda(hoja, filaIngreso))
        libro.nombrar(Nombres.PRESUPUESTO, celda(hoja, filaPresupuesto))
        libro.nombrar(Nombres.PRIMERA_CUOTA, celda(hoja, filaPrimeraCuota))
        libro.nombrar(Nombres.UMBRAL_CARGA, celda(hoja, filaUmbral))
        libro.nombrar(Nombres.CARGOS_TARJETAS, celda(hoja, filaCargos))
    }

    private fun celda(hoja: HojaExcel, fila: Int): String =
        Ref.en(hoja.nombre, Ref.celda(fila, COL_VALOR, fijarColumna = true, fijarFila = true))

    private const val UMBRAL_POR_DEFECTO = 0.35
}
