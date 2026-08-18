package com.fime.exportar

/**
 * El plan pagando cada mes lo que el banco exija.
 *
 * Es el escenario de referencia: no se abona un peso de más, así que la cuota
 * baja sola a medida que las compras se van terminando de pagar.
 *
 * **No hay iteración aquí.** Como el capital de cada cuota es constante, en el
 * mes `m` una compra viva aporta siempre su cuota de capital y un interés de
 * `tasa × cuota × (restantes − m + 1)`. Eso es una fórmula cerrada, así que cada
 * fila se calcula sola con un `SUMPRODUCT` sobre la tabla de deudas: no depende
 * de la fila de arriba y no hay tope de cuántas deudas caben. Añadir una compra
 * en la hoja «Deudas» la mete en los 72 meses de golpe.
 *
 * Los créditos sí necesitan arrastre —su interés se calcula sobre el saldo que
 * dejó el mes anterior—, y por eso vienen resueltos de la hoja «Créditos mes a
 * mes» en vez de calcularse aquí.
 */
internal object HojaPlanBase {

    fun escribir(libro: LibroExcel, plano: Plano) {
        libro.hoja(Hojas.PLAN) {
            anchos(8.0, 14.0, 10.0, 17.0, 17.0, 17.0, 17.0, 15.0, 18.0, 18.0, 10.0, 12.0)

            encabezarTabla(
                rotulo = "Plan base: pagando lo exigido",
                explicacion = "Mes a mes, sin abonar de más. Cada fila se calcula sobre la hoja «Deudas», así que editar una deuda mueve el plan completo.",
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
                    "Deuda al cerrar el mes",
                    "¿Queda deuda?",
                    "% del ingreso",
                ),
            )
            filaDeFiltro = null

            (1..plano.meses).forEach { mes ->
                val f = plano.filaDelMes(mes)
                val m = enFila(f, ColPlan.MES)
                val vivas = enFila(f, ColPlan.VIVAS)
                val enCredito = { columna: Int -> Ref.en(Hojas.CREDITOS_MES, enFila(f, columna)) }

                // "Le quedan al menos m cuotas por cobrarse", que es lo que
                // define que una deuda siga viva en el mes m.
                val viva = "\">=\"&$m"

                fila(
                    entero(mes),
                    formula("EDATE(${Nombres.PRIMERA_CUOTA},$m-1)", Formato.FECHA),

                    formula("COUNTIF(${Nombres.DEUDAS_RESTANTES},$viva)", Formato.ENTERO),
                    formula("SUMIF(${Nombres.DEUDAS_RESTANTES},$viva,${Nombres.DEUDAS_CAPITAL})"),

                    // Cada deuda con **su** tasa: aplicar una tasa única al saldo
                    // agregado mete un error sistemático en cuanto las compras se
                    // originaron en momentos distintos.
                    //
                    // El interés de una deuda en el mes m es tasa·c·(r − m + 1),
                    // que se abre en tasa·c·r − (m−1)·tasa·c. Los dos términos ya
                    // vienen calculados por deuda en la hoja «Deudas», así que el
                    // mes entero sale de dos sumas condicionadas y no hace falta
                    // recorrer las deudas una por una.
                    formula(
                        "SUMIF(${Nombres.DEUDAS_RESTANTES},$viva,${Nombres.DEUDAS_INTERES_MES})" +
                            "-($m-1)*SUMIF(${Nombres.DEUDAS_RESTANTES},$viva,${Nombres.DEUDAS_INTERES_CUOTA})"
                    ),

                    formula(enCredito(ColCreditoMes.CAPITAL)),
                    formula(enCredito(ColCreditoMes.INTERES)),

                    // La cuota de manejo se paga mientras el producto esté
                    // abierto, aunque ya no se deba nada. Se corta cuando no queda
                    // ninguna deuda viva: mezclarla con la deuda haría creer que
                    // desaparece antes, y dejarla suelta, que se paga para siempre.
                    formula(
                        "IF(OR($vivas>0,${enCredito(ColCreditoMes.SALDO_INICIO)}>0.005)," +
                            "${Nombres.CARGOS_TARJETAS}+${enCredito(ColCreditoMes.CARGOS)},0)"
                    ),

                    formula(
                        "${enFila(f, ColPlan.CAPITAL)}+${enFila(f, ColPlan.INTERES)}" +
                            "+${enFila(f, ColPlan.CAPITAL_CREDITO)}+${enFila(f, ColPlan.INTERES_CREDITO)}" +
                            "+${enFila(f, ColPlan.FIJOS)}",
                        Formato.MONEDA_FUERTE,
                    ),

                    // Lo que queda por amortizar de las deudas que sobreviven al
                    // mes: Σ c·(r − m) sobre las que tienen r > m, abierto igual
                    // que el interés en dos sumas condicionadas.
                    formula(
                        "SUMIF(${Nombres.DEUDAS_RESTANTES},\">\"&$m,${Nombres.DEUDAS_SALDO})" +
                            "-$m*SUMIF(${Nombres.DEUDAS_RESTANTES},\">\"&$m,${Nombres.DEUDAS_CAPITAL})" +
                            "+${enCredito(ColCreditoMes.SALDO_CIERRE)}"
                    ),

                    formula(
                        "IF(${enFila(f, ColPlan.CAPITAL)}+${enFila(f, ColPlan.CAPITAL_CREDITO)}>0.005,1,0)",
                        Formato.ENTERO,
                    ),

                    // Vacío y no cero cuando no hay ingreso declarado: un 0 % de
                    // carga diría que la cuota no pesa, que es lo contrario de
                    // "no se sabe".
                    formula(
                        "IF(${Nombres.INGRESO}>0,${enFila(f, ColPlan.EXIGIDO)}/${Nombres.INGRESO},\"\")",
                        Formato.PORCENTAJE_CORTO,
                    ),
                )
            }

            pie(
                "Capital del mes m = suma de las cuotas de capital de las deudas que todavía tienen cuotas por cobrarse.",
                "Interés del mes m = suma de tasa × cuota de capital × (cuotas restantes − m + 1), deuda por deuda y cada una con su tasa.",
                "Deuda al cerrar = lo que aún queda por amortizar de las tarjetas más el saldo de los créditos.",
                "La cuota de manejo aparece mientras quede algo por pagar, y desaparece el mes en que la última deuda se extingue.",
            )
        }

        with(plano) {
            libro.nombrar(Nombres.PLAN_CAPITAL, rangoMeses(Hojas.PLAN, ColPlan.CAPITAL))
            libro.nombrar(Nombres.PLAN_INTERES, rangoMeses(Hojas.PLAN, ColPlan.INTERES))
            libro.nombrar(Nombres.PLAN_INTERES_CREDITO, rangoMeses(Hojas.PLAN, ColPlan.INTERES_CREDITO))
            libro.nombrar(Nombres.PLAN_CAPITAL_CREDITO, rangoMeses(Hojas.PLAN, ColPlan.CAPITAL_CREDITO))
            libro.nombrar(Nombres.PLAN_FIJOS, rangoMeses(Hojas.PLAN, ColPlan.FIJOS))
            libro.nombrar(Nombres.PLAN_EXIGIDO, rangoMeses(Hojas.PLAN, ColPlan.EXIGIDO))
            libro.nombrar(Nombres.PLAN_ACTIVO, rangoMeses(Hojas.PLAN, ColPlan.ACTIVO))
            libro.nombrar(Nombres.PLAN_CARGA, rangoMeses(Hojas.PLAN, ColPlan.CARGA))
        }
    }
}
