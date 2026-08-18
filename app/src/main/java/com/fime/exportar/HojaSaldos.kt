package com.fime.exportar

/**
 * De qué está hecho cada saldo.
 *
 * Un saldo sin su derivación no se puede verificar contra la app del banco, que
 * es lo primero que hace cualquiera que desconfíe de una cifra. Aquí cada saldo
 * queda abierto en sus sumandos —lo facturado en el corte, lo comprado que aún
 * no entra a ninguno, lo pagado después— y la hoja `Productos` no guarda el
 * total sino la suma de estas filas.
 *
 * El signo va incluido en el valor: los pagos posteriores entran en negativo,
 * así que la columna se puede sumar tal cual.
 */
internal object HojaSaldos {

    fun escribir(libro: LibroExcel, plano: Plano) {
        libro.hoja(Hojas.SALDOS) {
            anchos(26.0, 30.0, 34.0, 18.0)

            encabezarTabla(
                rotulo = "Derivación de los saldos",
                explicacion = "El saldo de cada producto es la suma de sus filas aquí. Cámbialas o añade una y el saldo se mueve con ellas.",
                columnas = listOf("Producto", "Concepto", "De dónde sale", "Valor"),
            )

            filasDeTabla(plano.terminosDeSaldo, plano.filasSaldos) { _, termino ->
                listOf(
                    texto(termino?.producto.orEmpty(), Formato.EDITABLE_TEXTO),
                    texto(termino?.concepto.orEmpty(), Formato.EDITABLE_TEXTO),
                    texto(termino?.origen.orEmpty()),
                    termino?.let { moneda(it.valor, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),
                )
            }

            pie(
                "Los valores llevan su signo: lo que baja la deuda o el saldo viene en negativo.",
                "El nombre del producto tiene que coincidir exacto con el de la hoja «Productos»; es por ese nombre que se suman.",
                "Un producto sin filas aquí es un producto sin extracto importado: su saldo sale en cero.",
            )
        }

        libro.nombrar(Nombres.SALDOS_PRODUCTO, plano.rangoSaldos(ColSaldo.PRODUCTO))
        libro.nombrar(Nombres.SALDOS_VALOR, plano.rangoSaldos(ColSaldo.VALOR))
    }
}
