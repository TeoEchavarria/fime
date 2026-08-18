package com.fime.exportar

/**
 * Los créditos de cuota fija: consumo, libre inversión, vehículo.
 *
 * Se modelan aparte de las tarjetas porque amortizan al revés. En una compra
 * diferida el capital de la cuota es constante y el pago total baja; aquí el
 * pago es constante y lo que cambia es el reparto entre capital e interés.
 *
 * El seguro y los otros conceptos **no atacan la deuda**: son cargos fijos por
 * cada mes de vida del crédito. Restarlos de la cuota antes de amortizar es la
 * diferencia entre un plazo real y uno optimista.
 */
internal object HojaCreditos {

    fun escribir(libro: LibroExcel, datos: DatosExportacion, plano: Plano) {
        val categoria = datos.categorias.associateBy { it.id }

        libro.hoja(Hojas.CREDITOS) {
            anchos(24.0, 16.0, 18.0, 13.0, 16.0, 16.0, 18.0, 16.0, 30.0, 15.0, 18.0, 12.0)

            encabezarTabla(
                rotulo = "Créditos de cuota fija",
                explicacion = "Solo la parte disponible de la cuota amortiza. El seguro se paga todos los meses y no baja la deuda ni un peso.",
                columnas = listOf(
                    "Producto",
                    "Categoría",
                    "Saldo de capital",
                    "Tasa mensual",
                    "Cuota que cobra el banco",
                    "Seguro y otros",
                    "Disponible para amortizar",
                    "Interés del mes",
                    "¿La cuota cubre el interés?",
                    "Meses restantes",
                    "Interés que falta",
                    "Cuota actual",
                ),
            )

            filasDeTabla(plano.creditos, plano.filasCreditos) { f, credito ->
                val producto = enFila(f, ColCredito.PRODUCTO)
                val saldo = enFila(f, ColCredito.SALDO)
                val tasa = enFila(f, ColCredito.TASA)
                val cuota = enFila(f, ColCredito.CUOTA_TOTAL)
                val cargos = enFila(f, ColCredito.CARGOS)
                val disponible = enFila(f, ColCredito.DISPONIBLE)
                val interes = enFila(f, ColCredito.INTERES_MES)
                val meses = enFila(f, ColCredito.MESES)

                listOf(
                    texto(credito?.let { plano.nombreDe(it.id) }.orEmpty(), Formato.EDITABLE_TEXTO),
                    texto(
                        credito?.let { categoria[it.categoriaId]?.nombre ?: "Varios" }.orEmpty(),
                        Formato.EDITABLE_TEXTO,
                    ),
                    credito?.let { moneda(it.saldoCapital, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),

                    formula(
                        "IFERROR(INDEX(${Nombres.PRODUCTOS_TASA}," +
                            "MATCH($producto,${Nombres.PRODUCTOS_NOMBRE},0)),0)",
                        Formato.PORCENTAJE,
                    ),

                    credito?.let { moneda(it.cuotaTotal, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),
                    credito?.let { moneda(it.seguro + it.otrosConceptos, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),

                    formula("MAX(0,$cuota-$cargos)"),
                    formula("$saldo*$tasa"),

                    // Con disponible ≤ interés la deuda es perpetua. Hay que
                    // decirlo, no devolver un plazo enorme que parezca una fecha.
                    formula(
                        "IF($saldo<=0,\"—\",IF($disponible>$interes,\"Sí\"," +
                            "\"NO: así la deuda nunca baja\"))",
                        Formato.NORMAL,
                    ),

                    // n = −ln(1 − S·i/D) / ln(1+i). Sin intereses es un reparto
                    // simple, y sin cuota disponible no hay plazo que calcular.
                    formula(
                        "IF($saldo<=0,0,IF($disponible<=0,\"\"," +
                            "IF($tasa<=0,CEILING($saldo/$disponible,1)," +
                            "IF($disponible<=$saldo*$tasa,\"\"," +
                            "CEILING(-LN(1-$saldo*$tasa/$disponible)/LN(1+$tasa),1)))))",
                        Formato.ENTERO,
                    ),

                    formula("IF(NOT(ISNUMBER($meses)),0,MAX(0,$disponible*$meses-$saldo))"),

                    credito?.cuotaActual?.let { entero(it) } ?: nada,
                )
            }

            pie(
                "«Disponible para amortizar» = cuota del banco − seguro y otros. Es lo único que baja el capital.",
                "«Meses restantes» sale de n = −ln(1 − S·i/D) / ln(1+i). Queda vacío cuando la cuota no cubre ni el interés: ahí no hay plazo, hay una deuda que no se extingue.",
                "«Interés que falta» = disponible × meses − saldo: todo lo que se va a girar menos lo que era capital.",
                "El detalle mes a mes de cada crédito está en la hoja «Créditos mes a mes».",
            )
        }

        with(plano) {
            libro.nombrar(Nombres.CREDITOS_NOMBRE, rangoCreditos(ColCredito.PRODUCTO))
            libro.nombrar(Nombres.CREDITOS_CATEGORIA, rangoCreditos(ColCredito.CATEGORIA))
            libro.nombrar(Nombres.CREDITOS_SALDO, rangoCreditos(ColCredito.SALDO))
            libro.nombrar(Nombres.CREDITOS_TASA, rangoCreditos(ColCredito.TASA))
            libro.nombrar(Nombres.CREDITOS_CUOTA, rangoCreditos(ColCredito.CUOTA_TOTAL))
            libro.nombrar(Nombres.CREDITOS_CARGOS, rangoCreditos(ColCredito.CARGOS))
            libro.nombrar(Nombres.CREDITOS_DISPONIBLE, rangoCreditos(ColCredito.DISPONIBLE))
            libro.nombrar(Nombres.CREDITOS_MESES, rangoCreditos(ColCredito.MESES))
            libro.nombrar(Nombres.CREDITOS_INTERES, rangoCreditos(ColCredito.INTERES_REMANENTE))
        }
    }
}
