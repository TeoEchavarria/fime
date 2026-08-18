package com.fime.exportar

/**
 * El plan sosteniendo un pago fijo, con el excedente prepagando capital.
 *
 * Es el escenario que responde "¿y si no dejo bajar la cuota?". Como las cuotas
 * exigidas van bajando solas, lo que sobra del presupuesto crece mes a mes: es
 * el efecto bola de nieve.
 *
 * A diferencia del plan base, **este escenario no tiene fórmula cerrada**. El
 * prepago se reparte entre las deudas por orden de interés evitado y eso cambia
 * las cuotas que quedan, que cambian el excedente del mes siguiente, que cambia
 * el reparto. Hay que arrastrar el estado de cada deuda mes a mes, y por eso la
 * hoja tiene una columna por deuda: son las de la derecha.
 *
 * El orden del reparto es por **interés evitado por peso**, `i·(r+1)/2`, no por
 * tasa. Una deuda barata pero larga puede ahorrar más por peso que una cara a
 * punto de terminarse, así que la "avalancha" clásica —ordenar por tasa— deja
 * plata sobre la mesa. Las compras a una cuota quedan fuera: están al 0 % y
 * prepagarlas no ahorra nada, solo mueve dinero de sitio.
 */
internal object HojaSosteniendo {

    private const val SEPARADOR = ColSostener.TOTAL

    fun escribir(libro: LibroExcel, plano: Plano) {
        val deudas = plano.ranurasDeudas
        val prestamos = plano.ranurasCreditos

        // Bloques de estado, uno detrás de otro. Cada uno tiene una columna por
        // deuda (o por crédito) y se recalcula entero cada mes.
        val colRestantes = SEPARADOR + 1
        val colPrepagable = colRestantes + deudas
        val colAplicado = colPrepagable + deudas
        val colRestantesFin = colAplicado + deudas
        val colSaldoCredito = colRestantesFin + deudas
        val colInteresCredito = colSaldoCredito + prestamos
        val colCapitalCredito = colInteresCredito + prestamos
        val colCargosCredito = colCapitalCredito + prestamos
        val colPrepagableCredito = colCargosCredito + prestamos
        val colPrepagoCredito = colPrepagableCredito + prestamos
        val colSaldoCreditoFin = colPrepagoCredito + prestamos

        // Los parámetros de cada ranura van **debajo** de la proyección: arriba
        // desplazarían la primera fila de datos, que el resto del libro da por
        // fija. Excel resuelve las referencias en cualquier orden.
        val filaRanura = Plano.PRIMERA_FILA + plano.meses + 1
        val filaCuota = filaRanura + 1
        val filaTasa = filaCuota + 1
        val filaAhorro = filaTasa + 1
        val filaOrden = filaAhorro + 1
        val filaEtiquetaRanura = filaOrden + 1

        libro.hoja(Hojas.SOSTENIENDO) {
            anchos(8.0, 14.0, 10.0, 17.0, 17.0, 17.0, 17.0, 15.0, 18.0, 17.0, 17.0, 17.0, 18.0, 18.0)

            val nombresDeuda = (0 until deudas).map { ranura ->
                plano.obligaciones.getOrNull(ranura)?.descripcion ?: "Ranura libre ${ranura + 1}"
            }
            val nombresCredito = (0 until prestamos).map { ranura ->
                plano.creditos.getOrNull(ranura)?.let { plano.nombreDe(it.id) }
                    ?: "Ranura libre ${ranura + 1}"
            }

            encabezarTabla(
                rotulo = "Sosteniendo el pago",
                explicacion = "Girando cada mes el «Presupuesto mensual» de la hoja «Parámetros». Lo que sobra después de lo exigido prepaga capital.",
                columnas = listOf(
                    "Mes",
                    "Corresponde a",
                    "Deudas vivas",
                    "Capital de tarjetas",
                    "Interés de tarjetas",
                    "Capital de créditos",
                    "Interés de créditos",
                    "Cargos fijos",
                    "Total exigido",
                    "Presupuesto",
                    "Excedente",
                    "Prepago aplicado",
                    "Total girado",
                    "Deuda al cerrar el mes",
                    "¿Queda deuda?",
                    "",
                ) +
                    nombresDeuda.map { "Cuotas al iniciar · $it" } +
                    nombresDeuda.map { "Prepagable · $it" } +
                    nombresDeuda.map { "Prepago aplicado · $it" } +
                    nombresDeuda.map { "Cuotas al cerrar · $it" } +
                    nombresCredito.map { "Saldo al iniciar · $it" } +
                    nombresCredito.map { "Interés · $it" } +
                    nombresCredito.map { "Capital · $it" } +
                    nombresCredito.map { "Seguros · $it" } +
                    nombresCredito.map { "Prepagable · $it" } +
                    nombresCredito.map { "Prepago aplicado · $it" } +
                    nombresCredito.map { "Saldo al cerrar · $it" },
            )
            filaDeFiltro = null

            // Rangos de los parámetros, con fila fija: los lee cada mes.
            val cuotas = fijo(filaCuota, colRestantes, deudas)
            val tasas = fijo(filaTasa, colRestantes, deudas)
            val ahorros = fijo(filaAhorro, colRestantes, deudas)
            val ordenes = fijo(filaOrden, colRestantes, deudas)
            val ranurasDeuda = fijo(filaRanura, colRestantes, deudas)
            val tasasCredito = fijo(filaTasa, colSaldoCredito, prestamos)
            val ordenesCredito = fijo(filaOrden, colSaldoCredito, prestamos)
            val ranurasCredito = fijo(filaRanura, colSaldoCredito, prestamos)

            (1..plano.meses).forEach { mes ->
                val f = plano.filaDelMes(mes)
                val anterior = f - 1

                val restantes = rangoEnFila(f, colRestantes, colRestantes + deudas - 1)
                val prepagables = rangoEnFila(f, colPrepagable, colPrepagable + deudas - 1)
                val aplicados = rangoEnFila(f, colAplicado, colAplicado + deudas - 1)
                val restantesFin = rangoEnFila(f, colRestantesFin, colRestantesFin + deudas - 1)
                val saldos = rangoEnFila(f, colSaldoCredito, colSaldoCredito + prestamos - 1)
                val intereses = rangoEnFila(f, colInteresCredito, colInteresCredito + prestamos - 1)
                val capitales = rangoEnFila(f, colCapitalCredito, colCapitalCredito + prestamos - 1)
                val cargos = rangoEnFila(f, colCargosCredito, colCargosCredito + prestamos - 1)
                val prepagablesCredito =
                    rangoEnFila(f, colPrepagableCredito, colPrepagableCredito + prestamos - 1)
                val prepagos = rangoEnFila(f, colPrepagoCredito, colPrepagoCredito + prestamos - 1)
                val saldosFin = rangoEnFila(f, colSaldoCreditoFin, colSaldoCreditoFin + prestamos - 1)

                val vivas = enFila(f, ColSostener.VIVAS)
                val excedente = enFila(f, ColSostener.EXCEDENTE)

                val celdas = mutableListOf<Celda>()

                celdas += entero(mes)
                celdas += formula(
                    "EDATE(${Nombres.PRIMERA_CUOTA},${enFila(f, ColSostener.MES)}-1)",
                    Formato.FECHA,
                )
                celdas += formula("COUNTIF($restantes,\">0\")", Formato.ENTERO)
                celdas += formula("SUMIF($restantes,\">0\",$cuotas)")

                // El interés se cobra sobre lo que aún queda por amortizar, que
                // aquí no es (restantes iniciales − m + 1) como en el plan base:
                // el prepago recortó cuotas por el camino. No hace falta filtrar
                // las deudas muertas: con cero cuotas restantes su término es cero.
                celdas += formula("SUMPRODUCT($tasas,$cuotas,$restantes)")

                celdas += formula("SUM($capitales)")
                celdas += formula("SUM($intereses)")
                celdas += formula(
                    "IF(OR($vivas>0,SUM($saldos)>0.005),${Nombres.CARGOS_TARJETAS}+SUM($cargos),0)"
                )
                celdas += formula(
                    "${enFila(f, ColSostener.CAPITAL)}+${enFila(f, ColSostener.INTERES)}" +
                        "+${enFila(f, ColSostener.CAPITAL_CREDITO)}" +
                        "+${enFila(f, ColSostener.INTERES_CREDITO)}+${enFila(f, ColSostener.FIJOS)}"
                )
                celdas += formula(Nombres.PRESUPUESTO)

                // Solo se prepaga lo que sobra: si el presupuesto no llega a lo
                // exigido, el mes se paga igual y no hay excedente negativo que
                // repartir.
                celdas += formula(
                    "MAX(0,${enFila(f, ColSostener.PRESUPUESTO)}-${enFila(f, ColSostener.EXIGIDO)})"
                )
                celdas += formula("SUM($aplicados)+SUM($prepagos)")
                celdas += formula(
                    "${enFila(f, ColSostener.EXIGIDO)}+${enFila(f, ColSostener.PREPAGO)}",
                    Formato.MONEDA_FUERTE,
                )
                celdas += formula("SUMPRODUCT($restantesFin,$cuotas)+SUM($saldosFin)")
                celdas += formula(
                    "IF(${enFila(f, ColSostener.CAPITAL)}+${enFila(f, ColSostener.CAPITAL_CREDITO)}" +
                        "+${enFila(f, ColSostener.PREPAGO)}>0.005,1,0)",
                    Formato.ENTERO,
                )
                celdas += nada

                // --- Cuotas que le quedan a cada deuda al empezar el mes ---
                (0 until deudas).forEach { ranura ->
                    celdas += if (mes == 1) {
                        formula(
                            "IFERROR(INDEX(${Nombres.DEUDAS_RESTANTES},${ranura + 1}),0)",
                            Formato.ENTERO,
                        )
                    } else {
                        formula(enFila(anterior, colRestantesFin + ranura), Formato.ENTERO)
                    }
                }

                // --- Cuánto se le podría prepagar ---
                // Se prepaga sobre las cuotas **futuras**: la de este mes ya se
                // está pagando aparte, y descontarla dos veces adelantaría el plan
                // más de lo real.
                (0 until deudas).forEach { ranura ->
                    val cuotasQuedan = enFila(f, colRestantes + ranura)
                    val cuota = fijaEn(filaCuota, colRestantes + ranura)
                    val tasa = fijaEn(filaTasa, colRestantes + ranura)
                    celdas += formula(
                        "IF(AND($cuotasQuedan>1,$tasa>0),$cuota*($cuotasQuedan-1),0)"
                    )
                }

                // --- Cuánto le tocó del excedente ---
                // Cascada: cada deuda recibe lo que quede después de servir a las
                // que ahorran más por peso, y nunca más de lo que le cabe.
                // MEDIAN(0; sobrante; tope) es ese recorte en una sola función.
                (0 until deudas).forEach { ranura ->
                    val orden = fijaEn(filaOrden, colRestantes + ranura)
                    val prepagable = enFila(f, colPrepagable + ranura)
                    celdas += formula(
                        "MEDIAN(0,$excedente-SUMIF($ordenes,\"<\"&$orden,$prepagables),$prepagable)"
                    )
                }

                // --- Cuotas que quedan al cerrar el mes ---
                // El prepago recorta cuotas enteras hacia arriba y después se
                // descuenta la del mes, igual que en el motor de la app.
                (0 until deudas).forEach { ranura ->
                    val cuotasQuedan = enFila(f, colRestantes + ranura)
                    val prepagable = enFila(f, colPrepagable + ranura)
                    val aplicado = enFila(f, colAplicado + ranura)
                    val cuota = fijaEn(filaCuota, colRestantes + ranura)
                    celdas += formula(
                        "MAX(0,IF($prepagable>0," +
                            "CEILING(($prepagable-$aplicado)/$cuota,1)+1,$cuotasQuedan)-1)",
                        Formato.ENTERO,
                    )
                }

                // --- Créditos ---
                (0 until prestamos).forEach { ranura ->
                    celdas += if (mes == 1) {
                        formula("IFERROR(INDEX(${Nombres.CREDITOS_SALDO},${ranura + 1}),0)")
                    } else {
                        formula(enFila(anterior, colSaldoCreditoFin + ranura))
                    }
                }

                (0 until prestamos).forEach { ranura ->
                    celdas += formula(
                        "${enFila(f, colSaldoCredito + ranura)}" +
                            "*${fijaEn(filaTasa, colSaldoCredito + ranura)}"
                    )
                }

                (0 until prestamos).forEach { ranura ->
                    val saldo = enFila(f, colSaldoCredito + ranura)
                    val interes = enFila(f, colInteresCredito + ranura)
                    celdas += formula(
                        "IF($saldo<=0.005,0,MIN(MAX(IFERROR(INDEX(${Nombres.CREDITOS_DISPONIBLE}," +
                            "${ranura + 1}),0)-$interes,0),$saldo))"
                    )
                }

                (0 until prestamos).forEach { ranura ->
                    val saldo = enFila(f, colSaldoCredito + ranura)
                    celdas += formula(
                        "IF($saldo<=0.005,0,IFERROR(INDEX(${Nombres.CREDITOS_CARGOS},${ranura + 1}),0))"
                    )
                }

                // Lo que le queda a cada crédito después de la cuota del mes: es
                // todo prepagable, a diferencia de una compra diferida, donde la
                // cuota de este mes ya se está pagando aparte.
                (0 until prestamos).forEach { ranura ->
                    celdas += formula(
                        "${enFila(f, colSaldoCredito + ranura)}" +
                            "-${enFila(f, colCapitalCredito + ranura)}"
                    )
                }

                // El crédito se prepaga con lo que sobre **después** de todas las
                // deudas de tarjeta, y entre créditos manda la tasa.
                (0 until prestamos).forEach { ranura ->
                    val orden = fijaEn(filaOrden, colSaldoCredito + ranura)
                    celdas += formula(
                        "MEDIAN(0,$excedente-SUM($prepagables)" +
                            "-SUMIF($ordenesCredito,\"<\"&$orden,$prepagablesCredito)," +
                            "${enFila(f, colPrepagableCredito + ranura)})"
                    )
                }

                (0 until prestamos).forEach { ranura ->
                    celdas += formula(
                        "MAX(0,${enFila(f, colSaldoCredito + ranura)}" +
                            "-${enFila(f, colCapitalCredito + ranura)}" +
                            "-${enFila(f, colPrepagoCredito + ranura)})"
                    )
                }

                fila(celdas)
            }

            blanco()

            val ranuras = fila(
                parametros("Número de ranura", deudas, prestamos, colRestantes, colSaldoCredito) {
                    entero(it + 1)
                }
            )
            check(ranuras == filaRanura) { "Las ranuras quedaron en la fila $ranuras y se esperaban en la $filaRanura" }

            fila(
                parametros("Cuota de capital", deudas, prestamos, colRestantes, colSaldoCredito, soloDeudas = true) {
                    formula("IFERROR(INDEX(${Nombres.DEUDAS_CAPITAL},${it + 1}),0)")
                }
            )

            fila(
                parametrosMixtos(
                    "Tasa mensual", deudas, prestamos, colRestantes, colSaldoCredito,
                    deuda = { formula("IFERROR(INDEX(${Nombres.DEUDAS_TASA},${it + 1}),0)", Formato.PORCENTAJE) },
                    credito = { formula("IFERROR(INDEX(${Nombres.CREDITOS_TASA},${it + 1}),0)", Formato.PORCENTAJE) },
                )
            )

            fila(
                parametros("Ahorro por peso abonado", deudas, prestamos, colRestantes, colSaldoCredito, soloDeudas = true) {
                    formula("IFERROR(INDEX(${Nombres.DEUDAS_AHORRO},${it + 1}),0)", Formato.DECIMAL)
                }
            )

            // El orden del reparto. El empate se rompe por número de ranura, que
            // es el mismo criterio del motor: allí la lista se ordena de forma
            // estable, así que dos deudas que ahorran lo mismo conservan el orden
            // en que aparecen en la hoja «Deudas».
            fila(
                parametrosMixtos(
                    "Orden de prepago", deudas, prestamos, colRestantes, colSaldoCredito,
                    deuda = { ranura ->
                        val mio = fijaEn(filaAhorro, colRestantes + ranura)
                        val numero = fijaEn(filaRanura, colRestantes + ranura)
                        formula(
                            "COUNTIF($ahorros,\">\"&$mio)" +
                                "+COUNTIFS($ahorros,$mio,$ranurasDeuda,\"<\"&$numero)+1",
                            Formato.ENTERO,
                        )
                    },
                    credito = { ranura ->
                        val mia = fijaEn(filaTasa, colSaldoCredito + ranura)
                        val numero = fijaEn(filaRanura, colSaldoCredito + ranura)
                        formula(
                            "COUNTIF($tasasCredito,\">\"&$mia)" +
                                "+COUNTIFS($tasasCredito,$mia,$ranurasCredito,\"<\"&$numero)+1",
                            Formato.ENTERO,
                        )
                    },
                )
            )

            val etiquetas = fila(
                parametrosMixtos(
                    "Deuda", deudas, prestamos, colRestantes, colSaldoCredito,
                    deuda = { texto(nombresDeuda[it]) },
                    credito = { texto(nombresCredito[it]) },
                )
            )
            check(etiquetas == filaEtiquetaRanura)

            pie(
                "Estos parámetros salen de las hojas «Deudas» y «Créditos»: no se escriben aquí.",
                "«Orden de prepago» ordena por interés evitado por peso, no por tasa: una deuda barata pero larga puede ahorrar más por cada peso abonado que una cara a punto de terminarse.",
                "Cada mes el excedente se reparte en ese orden, sin darle a ninguna deuda más de lo que le queda por amortizar.",
                "Las «ranuras libres» esperan a que añadas deudas en la hoja «Deudas»: entran solas a este escenario. Si añades más de las que hay ranuras, el plan base sí las cuenta y este escenario no.",
            )
        }

        with(plano) {
            libro.nombrar(Nombres.SOST_CAPITAL, rangoMeses(Hojas.SOSTENIENDO, ColSostener.CAPITAL))
            libro.nombrar(Nombres.SOST_INTERES, rangoMeses(Hojas.SOSTENIENDO, ColSostener.INTERES))
            libro.nombrar(
                Nombres.SOST_INTERES_CREDITO,
                rangoMeses(Hojas.SOSTENIENDO, ColSostener.INTERES_CREDITO),
            )
            libro.nombrar(
                Nombres.SOST_CAPITAL_CREDITO,
                rangoMeses(Hojas.SOSTENIENDO, ColSostener.CAPITAL_CREDITO),
            )
            libro.nombrar(Nombres.SOST_PAGADO, rangoMeses(Hojas.SOSTENIENDO, ColSostener.PAGADO))
            libro.nombrar(Nombres.SOST_ACTIVO, rangoMeses(Hojas.SOSTENIENDO, ColSostener.ACTIVO))
        }
    }

    /** Referencia a un parámetro de ranura: fila y columna fijas, la leen 72 meses. */
    private fun fijaEn(fila: Int, columna: Int): String =
        Ref.celda(fila, columna, fijarColumna = true, fijarFila = true)

    /** El bloque horizontal completo de un parámetro. */
    private fun fijo(fila: Int, primeraColumna: Int, cuantas: Int): String =
        "${fijaEn(fila, primeraColumna)}:${fijaEn(fila, primeraColumna + cuantas - 1)}"

    private fun parametros(
        rotulo: String,
        deudas: Int,
        prestamos: Int,
        colDeudas: Int,
        colCreditos: Int,
        soloDeudas: Boolean = false,
        celda: (Int) -> Celda,
    ): List<Celda> = parametrosMixtos(
        rotulo, deudas, prestamos, colDeudas, colCreditos,
        deuda = celda,
        credito = if (soloDeudas) ({ nada }) else celda,
    )

    /** Una fila de parámetros, con su rótulo y un valor bajo cada ranura. */
    private fun parametrosMixtos(
        rotulo: String,
        deudas: Int,
        prestamos: Int,
        colDeudas: Int,
        colCreditos: Int,
        deuda: (Int) -> Celda,
        credito: (Int) -> Celda,
    ): List<Celda> = buildList {
        add(etiqueta(rotulo))
        while (size < colDeudas) add(nada)
        repeat(deudas) { add(deuda(it)) }
        while (size < colCreditos) add(nada)
        repeat(prestamos) { add(credito(it)) }
    }
}
