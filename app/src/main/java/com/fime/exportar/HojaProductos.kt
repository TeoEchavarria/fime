package com.fime.exportar

/**
 * Un producto del banco por fila: tarjetas, créditos y cuentas.
 *
 * Es la hoja de la que cuelga el resto. La tasa de cada deuda y de cada crédito
 * se busca aquí con `INDEX`/`MATCH`, así que subir una tasa en esta hoja re-precia
 * el plan completo, el escenario con prepago y todos los totales.
 *
 * Las dos últimas columnas son un control de cuadre: si la deuda registrada no
 * suma el saldo del producto, es que falta importar algo, y vale más verlo que
 * proyectar sobre una cifra incompleta.
 */
internal object HojaProductos {

    fun escribir(libro: LibroExcel, plano: Plano) {
        libro.hoja(Hojas.PRODUCTOS) {
            anchos(26.0, 18.0, 10.0, 14.0, 15.0, 13.0, 13.0, 14.0, 16.0, 30.0, 13.0, 15.0, 15.0, 13.0, 13.0, 16.0, 15.0)

            encabezarTabla(
                rotulo = "Productos",
                explicacion = "Las celdas en amarillo son editables; las demás son fórmulas. La tasa de esta hoja es la que usa todo el libro.",
                columnas = listOf(
                    "Producto",
                    "Tipo",
                    "Últimos 4",
                    "Emisor",
                    "Cupo total",
                    "Tasa mensual",
                    "Tasa efectiva anual",
                    "Cargos fijos del mes",
                    "Saldo hoy",
                    "Cómo de al día está el saldo",
                    "Último corte",
                    "Pago mínimo del corte",
                    "Intereses del corte",
                    "Tasa implícita del corte",
                    "Diferencia con la nominal",
                    "Deuda registrada",
                    "Sin explicar",
                ),
            )

            filasDeTabla(plano.productos, plano.filasProductos) { f, producto ->
                val nombre = enFila(f, ColProducto.NOMBRE)
                val tasa = enFila(f, ColProducto.TASA_MENSUAL)
                val saldo = enFila(f, ColProducto.SALDO)
                val intereses = enFila(f, ColProducto.INTERES_CORTE)
                val implicita = enFila(f, ColProducto.TASA_IMPLICITA)
                val extracto = producto?.extracto

                listOf(
                    texto(producto?.nombre.orEmpty(), Formato.EDITABLE_TEXTO),
                    texto(producto?.let { Etiquetas.de(it.instrumento.tipo) }.orEmpty()),
                    texto(producto?.instrumento?.last4.orEmpty()),
                    texto(producto?.instrumento?.emisor.orEmpty()),
                    producto?.instrumento?.cupoTotal
                        ?.let { moneda(it, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),
                    porcentaje(producto?.tasaMensual ?: 0.0, Formato.EDITABLE_PORCENTAJE),

                    // La efectiva anual se deriva de la mensual y no al revés: si
                    // fueran dos celdas escribibles podrían decir cosas distintas
                    // y ninguna de las dos sería la que usa el plan.
                    formula("IF($tasa<=0,0,(1+$tasa)^12-1)", Formato.PORCENTAJE),

                    moneda(producto?.cargosFijos ?: 0.0, Formato.EDITABLE_MONEDA),

                    // El saldo no es un número suelto: es la suma de sus sumandos,
                    // que están abiertos uno por fila en la hoja «Saldos». En
                    // tarjeta y crédito no puede quedar negativo, igual que en la app.
                    formula(saldoDelProducto(nombre, producto), Formato.MONEDA),

                    texto(producto?.let { Etiquetas.de(it.saldo.confianza) }.orEmpty()),

                    extracto?.let { fecha(diaDe(it.periodoFin)) } ?: nada,
                    extracto?.let { moneda(it.pagoMinimo) } ?: nada,
                    extracto?.let { moneda(it.interesesCorrientes) } ?: nada,

                    formula("IF($saldo>0,$intereses/$saldo,0)", Formato.PORCENTAJE),
                    formula("IF(OR($tasa<=0,$saldo<=0),0,$implicita-$tasa)", Formato.PORCENTAJE),

                    formula(
                        "SUMIF(${Nombres.DEUDAS_PRODUCTO},$nombre,${Nombres.DEUDAS_SALDO})" +
                            "+SUMIF(${Nombres.CREDITOS_NOMBRE},$nombre,${Nombres.CREDITOS_SALDO})"
                    ),
                    formula("$saldo-${enFila(f, ColProducto.DEUDAS_REGISTRADAS)}"),
                )
            }

            pie(
                "Columna «Tasa implícita del corte»: los intereses que cobró el banco divididos por el saldo. Casi nunca es igual a la nominal, y no es un error del banco:",
                "en una tarjeta solo la parte diferida causa intereses, así que la tasa efectiva sobre el saldo total siempre sale por debajo.",
                "Columna «Sin explicar»: lo que el saldo tiene y las hojas «Deudas» y «Créditos» no. Si no es cero, falta importar movimientos de ese producto.",
                "Columna «Saldo hoy»: suma las filas de la hoja «Saldos», donde está abierto en facturado, compras sin facturar y pagos posteriores.",
            )
        }

        with(plano) {
            libro.nombrar(Nombres.PRODUCTOS_NOMBRE, rangoProductos(ColProducto.NOMBRE))
            libro.nombrar(Nombres.PRODUCTOS_TIPO, rangoProductos(ColProducto.TIPO))
            libro.nombrar(Nombres.PRODUCTOS_TASA, rangoProductos(ColProducto.TASA_MENSUAL))
            libro.nombrar(Nombres.PRODUCTOS_CARGOS, rangoProductos(ColProducto.CARGOS_FIJOS))
            libro.nombrar(Nombres.PRODUCTOS_SALDO, rangoProductos(ColProducto.SALDO))
            libro.nombrar(Nombres.PRODUCTOS_CUPO, rangoProductos(ColProducto.CUPO))
        }
    }

    /**
     * Una cuenta **sí** puede quedar en negativo —salió más de lo que entró— y
     * recortarla a cero mostraría $0 en una cuenta con movimientos. Una tarjeta o
     * un crédito no: ahí el saldo es deuda, y una deuda negativa no existe.
     */
    private fun saldoDelProducto(nombre: String, producto: ProductoResuelto?): String {
        val suma = "SUMIF(${Nombres.SALDOS_PRODUCTO},$nombre,${Nombres.SALDOS_VALOR})"
        val esCuenta = producto?.let { Etiquetas.de(it.instrumento.tipo) } == Etiquetas.CUENTA
        return if (esCuenta) suma else "MAX(0,$suma)"
    }
}
