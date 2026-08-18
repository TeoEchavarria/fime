package com.fime.exportar

/**
 * Cada crédito de cuota fija, amortizado mes a mes.
 *
 * Las tarjetas no necesitan una hoja así: como el capital de cada cuota es
 * constante, lo que se debe en el mes `m` sale de una fórmula cerrada sobre la
 * tabla de deudas y el plan las suma con `SUMPRODUCT`, sin tope de deudas.
 *
 * Un crédito francés no tiene esa suerte: el interés de cada mes se calcula
 * sobre el saldo que dejó el mes anterior, así que hay que arrastrarlo fila a
 * fila. Por eso aquí sí hay **una columna por crédito**, y las de reserva
 * existen para que un crédito nuevo escrito en la hoja `Créditos` tenga ya su
 * ranura esperándolo.
 *
 * Las columnas de la izquierda son el resumen que consume el plan; las de la
 * derecha son el detalle por crédito, que es donde se ve por qué la cuota casi
 * no baja la deuda en los primeros años.
 */
internal object HojaCreditosMesAMes {

    /** Columna en blanco que separa el resumen del detalle. */
    private const val SEPARADOR = ColCreditoMes.TOTAL

    fun escribir(libro: LibroExcel, plano: Plano) {
        val ranuras = plano.ranurasCreditos
        val colSaldo = SEPARADOR + 1
        val colInteres = colSaldo + ranuras
        val colCapital = colInteres + ranuras
        val colCargos = colCapital + ranuras

        libro.hoja(Hojas.CREDITOS_MES) {
            anchos(8.0, 13.0, 16.0, 16.0, 16.0, 18.0, 18.0)

            val nombres = (0 until ranuras).map { ranura ->
                plano.creditos.getOrNull(ranura)?.let { plano.nombreDe(it.id) }
                    ?: "Ranura libre ${ranura + 1}"
            }

            encabezarTabla(
                rotulo = "Créditos mes a mes",
                explicacion = "El saldo de cada crédito arrastrado mes a mes. Las columnas de la derecha son el detalle por crédito; las de la izquierda, lo que consume el plan.",
                columnas = listOf(
                    "Mes",
                    "Corresponde a",
                    "Capital amortizado",
                    "Interés",
                    "Seguros y otros",
                    "Saldo al iniciar",
                    "Saldo al cerrar",
                    "",
                ) +
                    nombres.map { "Saldo al iniciar · $it" } +
                    nombres.map { "Interés · $it" } +
                    nombres.map { "Capital · $it" } +
                    nombres.map { "Seguros · $it" },
            )

            // Un filtro sobre cien columnas no ayuda a nadie.
            filaDeFiltro = null

            (1..plano.meses).forEach { mes ->
                val f = plano.filaDelMes(mes)
                val anterior = f - 1

                val celdas = mutableListOf<Celda>()

                celdas += entero(mes)
                celdas += formula("EDATE(${Nombres.PRIMERA_CUOTA},${enFila(f, ColCreditoMes.MES)}-1)", Formato.FECHA)
                celdas += formula("SUM(${rangoEnFila(f, colCapital, colCapital + ranuras - 1)})")
                celdas += formula("SUM(${rangoEnFila(f, colInteres, colInteres + ranuras - 1)})")
                celdas += formula("SUM(${rangoEnFila(f, colCargos, colCargos + ranuras - 1)})")
                celdas += formula("SUM(${rangoEnFila(f, colSaldo, colSaldo + ranuras - 1)})")
                celdas += formula(
                    "${enFila(f, ColCreditoMes.SALDO_INICIO)}-${enFila(f, ColCreditoMes.CAPITAL)}"
                )
                celdas += nada

                (0 until ranuras).forEach { ranura ->
                    val indice = ranura + 1
                    celdas += if (mes == 1) {
                        formula("IFERROR(INDEX(${Nombres.CREDITOS_SALDO},$indice),0)")
                    } else {
                        // Lo que quedó del mes pasado. Nunca por debajo de cero:
                        // el último mes se paga solo lo que falta.
                        formula(
                            "MAX(0,${enFila(anterior, colSaldo + ranura)}" +
                                "-${enFila(anterior, colCapital + ranura)})"
                        )
                    }
                }

                (0 until ranuras).forEach { ranura ->
                    val saldo = enFila(f, colSaldo + ranura)
                    celdas += formula(
                        "$saldo*IFERROR(INDEX(${Nombres.CREDITOS_TASA},${ranura + 1}),0)"
                    )
                }

                (0 until ranuras).forEach { ranura ->
                    val saldo = enFila(f, colSaldo + ranura)
                    val interes = enFila(f, colInteres + ranura)
                    // Solo lo disponible ataca el capital, y nunca más de lo que
                    // queda debiéndose.
                    celdas += formula(
                        "IF($saldo<=0.005,0,MIN(MAX(IFERROR(INDEX(${Nombres.CREDITOS_DISPONIBLE}," +
                            "${ranura + 1}),0)-$interes,0),$saldo))"
                    )
                }

                (0 until ranuras).forEach { ranura ->
                    val saldo = enFila(f, colSaldo + ranura)
                    // El seguro se cobra mientras el crédito viva, no mientras
                    // quede deuda de tarjeta: por eso se decide con este saldo.
                    celdas += formula(
                        "IF($saldo<=0.005,0,IFERROR(INDEX(${Nombres.CREDITOS_CARGOS},${ranura + 1}),0))"
                    )
                }

                fila(celdas)
            }

            pie(
                "Cada mes: interés = saldo × tasa, capital = mín(disponible − interés, saldo), saldo del mes siguiente = saldo − capital.",
                "Un crédito cuya cuota no cubre el interés deja el capital quieto para siempre: se ve aquí como una columna de capital en cero mes tras mes.",
                "Las «ranuras libres» están vacías a propósito: si escribes un crédito nuevo en la hoja «Créditos», su ranura se llena sola.",
            )
        }
    }
}
