package com.fime.exportar

/**
 * En qué se fue la deuda.
 *
 * Reparte sumando por el **nombre** de la categoría, no por un id: así el reparto
 * sigue funcionando si el usuario renombra una categoría en las hojas de origen o
 * se inventa una nueva escribiéndola en una fila de `Deudas`.
 *
 * Lo que no tiene comercio del que deducirse —los intereses, la cuota de manejo,
 * la cuota de un crédito sin etiquetar— cae en `Varios` y no se prorratea entre
 * las demás: repartirlo daría una cifra construida que el banco no cobra así.
 */
internal object HojaCategorias {

    fun escribir(libro: LibroExcel, datos: DatosExportacion, plano: Plano) {
        libro.hoja(Hojas.CATEGORIAS) {
            anchos(24.0, 18.0, 20.0, 18.0, 16.0)

            encabezarTabla(
                rotulo = "Reparto por categoría",
                explicacion = "Suma las hojas «Deudas» y «Créditos» por el nombre de la categoría. Añade una fila con un nombre nuevo y aparece sola.",
                columnas = listOf(
                    "Categoría",
                    "Capital pendiente",
                    "Cuota del próximo mes",
                    "Interés que falta",
                    "% de la deuda",
                ),
            )

            filasDeTabla(datos.categorias, plano.filasCategorias) { f, categoria ->
                val nombre = enFila(f, ColCategoria.NOMBRE)
                val saldo = enFila(f, ColCategoria.SALDO)

                listOf(
                    texto(categoria?.nombre.orEmpty(), Formato.EDITABLE_TEXTO),
                    formula(porCategoria(nombre, Nombres.DEUDAS_SALDO, Nombres.CREDITOS_SALDO)),
                    formula(porCategoria(nombre, Nombres.DEUDAS_CUOTA, Nombres.CREDITOS_CUOTA)),
                    formula(porCategoria(nombre, Nombres.DEUDAS_INTERES, Nombres.CREDITOS_INTERES)),
                    formula(
                        "IF(SUM(${Nombres.DEUDAS_SALDO})+SUM(${Nombres.CREDITOS_SALDO})<=0,0," +
                            "$saldo/(SUM(${Nombres.DEUDAS_SALDO})+SUM(${Nombres.CREDITOS_SALDO})))",
                        Formato.PORCENTAJE_CORTO,
                    ),
                )
            }

            val totales = fila(
                etiqueta("Total"),
                formula("SUM(${plano.rangoCategorias(ColCategoria.SALDO)})", Formato.MONEDA_FUERTE),
                formula("SUM(${plano.rangoCategorias(ColCategoria.CUOTA)})", Formato.MONEDA_FUERTE),
                formula("SUM(${plano.rangoCategorias(ColCategoria.INTERES)})", Formato.MONEDA_FUERTE),
                formula(
                    "SUM(${plano.rangoCategorias(ColCategoria.PARTICIPACION)})",
                    Formato.PORCENTAJE_CORTO,
                ),
            )

            // Si el total de aquí no cuadra con el de la hoja Resumen, es que hay
            // deudas con una categoría que no está en esta lista.
            check(totales > plano.ultimaFilaCategorias)

            pie(
                "El total tiene que coincidir con la deuda total del «Resumen». Si no coincide, hay filas en «Deudas» o «Créditos» con una categoría que no está en esta lista.",
                "La cuota de un crédito cae entera en su categoría: no viene de ningún comercio, así que no se puede repartir.",
            )
        }

        libro.nombrar(Nombres.CATEGORIAS_NOMBRE, plano.rangoCategorias(ColCategoria.NOMBRE))
    }

    private fun porCategoria(nombre: String, rangoDeudas: String, rangoCreditos: String): String =
        "SUMIF(${Nombres.DEUDAS_CATEGORIA},$nombre,$rangoDeudas)" +
            "+SUMIF(${Nombres.CREDITOS_CATEGORIA},$nombre,$rangoCreditos)"
}
