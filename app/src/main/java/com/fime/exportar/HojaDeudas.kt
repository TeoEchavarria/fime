package com.fime.exportar

import com.fime.data.db.entity.Categoria

/**
 * Una deuda por fila. Es el corazón del libro.
 *
 * **La unidad de deuda no es la tarjeta, es la compra.** Una tarjeta es un
 * contenedor de N obligaciones, cada una con su plazo y su tasa pactada al
 * origen; las de una sola cuota van al 0 %. Modelarla como una deuda única con
 * tasa promedio da un interés muy por encima del que cobra el banco y un plazo
 * que no respeta el calendario de ninguna compra.
 *
 * Las hojas de proyección suman sobre esta tabla con `SUMPRODUCT`, no sobre una
 * lista fija: añadir una fila la mete al plan, borrarla la saca, y cambiar las
 * cuotas restantes de una compra recalcula el plazo entero.
 */
internal object HojaDeudas {

    fun escribir(libro: LibroExcel, datos: DatosExportacion, plano: Plano) {
        val categoria = datos.categorias.associateBy { it.id }

        libro.hoja(Hojas.DEUDAS) {
            anchos(22.0, 34.0, 16.0, 15.0, 15.0, 12.0, 12.0, 12.0, 12.0, 13.0, 16.0, 15.0, 15.0, 16.0, 16.0, 14.0)

            encabezarTabla(
                rotulo = "Deudas",
                explicacion = "Una fila por compra viva. Añade, borra o edita filas: el plan, los escenarios y los totales se recalculan solos.",
                columnas = listOf(
                    "Producto",
                    "Descripción",
                    "Categoría",
                    "Valor original",
                    "Cuota de capital",
                    "Cuotas restantes",
                    "Cuotas totales",
                    "Cuota actual",
                    "¿Causa intereses?",
                    "Tasa mensual",
                    "Capital pendiente",
                    "Interés por cuota pendiente",
                    "Interés del próximo mes",
                    "Cuota del próximo mes",
                    "Interés que falta",
                    "Ahorro por peso abonado",
                ),
            )

            filasDeTabla(plano.obligaciones, plano.filasDeudas) { f, deuda ->
                val producto = enFila(f, ColDeuda.PRODUCTO)
                val capital = enFila(f, ColDeuda.CUOTA_CAPITAL)
                val restantes = enFila(f, ColDeuda.RESTANTES)
                val totales = enFila(f, ColDeuda.TOTALES)
                val financiada = enFila(f, ColDeuda.FINANCIADA)
                val tasa = enFila(f, ColDeuda.TASA)
                val saldo = enFila(f, ColDeuda.SALDO)

                listOf(
                    texto(deuda?.let { plano.nombreDe(it.instrumentoId) }.orEmpty(), Formato.EDITABLE_TEXTO),
                    texto(deuda?.descripcion.orEmpty(), Formato.EDITABLE_TEXTO),
                    texto(
                        deuda?.let { categoria[it.categoriaId]?.nombre ?: VARIOS }.orEmpty(),
                        Formato.EDITABLE_TEXTO,
                    ),
                    deuda?.let { moneda(it.valorOriginal, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),

                    // El capital de la cuota es fijo durante toda la vida de la
                    // compra; lo que decrece mes a mes es el interés, porque el
                    // saldo baja. Por eso el pago total de una compra diferida
                    // baja aunque la "cuota" del banco se anuncie constante.
                    deuda?.let { moneda(it.cuotaCapital, Formato.EDITABLE_MONEDA) }
                        ?: Celda.Vacia(Formato.EDITABLE_MONEDA),

                    deuda?.let { entero(it.cuotasRestantes, Formato.EDITABLE_ENTERO) }
                        ?: Celda.Vacia(Formato.EDITABLE_ENTERO),
                    deuda?.cuotasTotales?.let { entero(it, Formato.EDITABLE_ENTERO) }
                        ?: Celda.Vacia(Formato.EDITABLE_ENTERO),
                    formula("IF($totales=0,0,$totales-$restantes+1)", Formato.ENTERO),

                    // No se deduce del número de cuotas. Lo normal es que una
                    // compra a una cuota vaya al 0 %, pero una tarjeta sin
                    // detalle se reconstruye como una sola cuota que **sí** causa
                    // intereses, calibrada contra lo que el extracto ya cobró.
                    texto(Etiquetas.si(deuda?.generaIntereses ?: true), Formato.EDITABLE_TEXTO),

                    formula(
                        "IF($financiada<>\"${Etiquetas.si(true)}\",0," +
                            "IFERROR(INDEX(${Nombres.PRODUCTOS_TASA}," +
                            "MATCH($producto,${Nombres.PRODUCTOS_NOMBRE},0)),0))",
                        Formato.PORCENTAJE,
                    ),

                    formula("$capital*$restantes"),

                    // Las dos columnas que permiten que el plan calcule el interés
                    // de cualquier mes sin recorrer las deudas una por una: el
                    // interés del mes m es `interés del próximo mes − (m−1) ×
                    // interés por cuota`.
                    formula("IF($restantes<=0,0,$tasa*$capital)"),
                    formula("IF($restantes<=0,0,$tasa*$saldo)"),

                    formula(
                        "IF($restantes<=0,0,$capital+${enFila(f, ColDeuda.INTERES_DEL_MES)})"
                    ),

                    // I = i·S·(r+1)/2, de sumar los saldos decrecientes: cada mes
                    // el saldo baja en una cuota de capital, así que
                    // Σ c·(r−m+1) = S·(r+1)/2.
                    formula("IF($restantes<=0,0,$tasa*$saldo*($restantes+1)/2)"),

                    // Interés evitado por cada peso abonado a **esta** deuda. Es
                    // la métrica correcta para priorizar un abono, y no la tasa
                    // sola: una deuda barata pero larga puede ahorrar más por peso
                    // que una cara a punto de terminarse.
                    formula("IF($restantes<=0,0,$tasa*($restantes+1)/2)", Formato.DECIMAL),
                )
            }

            pie(
                "«Capital pendiente» = cuota de capital × cuotas restantes. De ahí sale la deuda total del libro.",
                "«Tasa mensual» no se escribe aquí: se busca en la hoja «Productos» por el nombre del producto. Cambiarla allí re-precia todas las deudas de esa tarjeta.",
                "«¿Causa intereses?» en «No» pone la tasa en cero: es el caso de las compras a una cuota, que el banco no financia.",
                "«Ahorro por peso abonado» ordena la cascada de prepago de la hoja «Sosteniendo»: primero la deuda que más interés evita por cada peso, que no siempre es la de mayor tasa.",
            )
        }

        with(plano) {
            libro.nombrar(Nombres.DEUDAS_PRODUCTO, rangoDeudas(ColDeuda.PRODUCTO))
            libro.nombrar(Nombres.DEUDAS_CATEGORIA, rangoDeudas(ColDeuda.CATEGORIA))
            libro.nombrar(Nombres.DEUDAS_CAPITAL, rangoDeudas(ColDeuda.CUOTA_CAPITAL))
            libro.nombrar(Nombres.DEUDAS_RESTANTES, rangoDeudas(ColDeuda.RESTANTES))
            libro.nombrar(Nombres.DEUDAS_TASA, rangoDeudas(ColDeuda.TASA))
            libro.nombrar(Nombres.DEUDAS_SALDO, rangoDeudas(ColDeuda.SALDO))
            libro.nombrar(Nombres.DEUDAS_INTERES_CUOTA, rangoDeudas(ColDeuda.INTERES_POR_CUOTA))
            libro.nombrar(Nombres.DEUDAS_INTERES_MES, rangoDeudas(ColDeuda.INTERES_DEL_MES))
            libro.nombrar(Nombres.DEUDAS_CUOTA, rangoDeudas(ColDeuda.CUOTA_DEL_MES))
            libro.nombrar(Nombres.DEUDAS_INTERES, rangoDeudas(ColDeuda.INTERES_REMANENTE))
            libro.nombrar(Nombres.DEUDAS_AHORRO, rangoDeudas(ColDeuda.AHORRO_POR_PESO))
        }
    }

    private const val VARIOS = "Varios"

    init {
        // El nombre de la categoría por defecto se escribe como texto en las
        // filas sin categoría; si dejara de coincidir con la de la app, la hoja
        // de categorías tendría dos filas "Varios" que no se suman entre sí.
        check(Categoria.BASE.first { it.id == Categoria.VARIOS }.nombre == VARIOS)
    }
}
