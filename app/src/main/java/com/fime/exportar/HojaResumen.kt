package com.fime.exportar

/**
 * La portada: todo lo que la app muestra en un titular, aquí como fórmula.
 *
 * Ni una cifra de esta hoja está escrita a mano. Todas apuntan a las hojas de
 * datos, así que se puede seleccionar cualquiera y pedirle a Excel que rastree
 * los precedentes hasta llegar a la compra concreta que la origina.
 */
internal object HojaResumen {

    fun escribir(libro: LibroExcel, plano: Plano) {
        libro.hoja(Hojas.RESUMEN) {
            anchos(40.0, 20.0, 84.0)

            fila(titulo("Fime · Resumen financiero"))
            fila(nota("Ninguna cifra de esta hoja está escrita: todas son fórmulas sobre las demás. Cambia un dato en «Deudas», «Créditos» o «Parámetros» y esto se mueve solo."))
            blanco()

            fila(seccion("Lo que se debe hoy"))

            val deudaTotal = renglon(
                "Deuda total",
                "SUM(${Nombres.DEUDAS_SALDO})+SUM(${Nombres.CREDITOS_SALDO})",
                "Capital pendiente de la hoja «Deudas» más el saldo de capital de la hoja «Créditos».",
                Formato.MONEDA_FUERTE,
            )
            val enTarjetas = renglon(
                "· En tarjetas",
                "SUM(${Nombres.DEUDAS_SALDO})",
                "Cada compra aporta cuota de capital × cuotas restantes.",
            )
            renglon(
                "· En créditos",
                "SUM(${Nombres.CREDITOS_SALDO})",
                "El saldo de capital, que no es la cuota del mes.",
            )
            val interesPorCausar = renglon(
                "Intereses que faltan por causarse",
                "SUM(${Nombres.DEUDAS_INTERES})+SUM(${Nombres.CREDITOS_INTERES})",
                "Lo que costará la deuda si se paga tal como está pactada, sin abonar de más.",
            )
            renglon(
                "Deudas vivas",
                "COUNTIF(${Nombres.DEUDAS_RESTANTES},\">0\")+COUNTIF(${Nombres.CREDITOS_SALDO},\">0\")",
                "Cuántas obligaciones siguen cobrando cuota. Una tarjeta no es una deuda: es un contenedor de varias.",
                Formato.ENTERO,
            )
            val cupo = renglon(
                "Cupo total de tarjetas",
                "SUMIF(${Nombres.PRODUCTOS_TIPO},\"${Etiquetas.TARJETA}\",${Nombres.PRODUCTOS_CUPO})",
                "Suma de los cupos aprobados que tengas cargados en la hoja «Productos».",
            )
            renglon(
                "Cupo disponible",
                "MAX(0,${valor(cupo)}-${valor(enTarjetas)})",
                "Cupo menos lo utilizado.",
            )

            blanco()
            fila(seccion("El próximo mes"))

            val capital = renglon(
                "Capital",
                "INDEX(${Nombres.PLAN_CAPITAL},1)+INDEX(${Nombres.PLAN_CAPITAL_CREDITO},1)",
                "Lo único del giro que baja la deuda. Primera fila de la hoja «Plan base».",
            )
            val interes = renglon(
                "Intereses",
                "INDEX(${Nombres.PLAN_INTERES},1)+INDEX(${Nombres.PLAN_INTERES_CREDITO},1)",
                "Cada deuda con su propia tasa: aplicar una tasa promedio al saldo total sobreestima esta cifra.",
            )
            val fijos = renglon(
                "Cuota de manejo y seguros",
                "INDEX(${Nombres.PLAN_FIJOS},1)",
                "Se pagan mientras el producto esté abierto, aunque no se deba nada.",
            )
            val total = renglon(
                "Total a pagar",
                "${valor(capital)}+${valor(interes)}+${valor(fijos)}",
                "Tiene que coincidir con la primera fila de «Total exigido» del plan base.",
                Formato.MONEDA_FUERTE,
            )
            renglon(
                "De cada peso, cuánto NO baja la deuda",
                "IF(${valor(total)}<=0,0,(${valor(interes)}+${valor(fijos)})/${valor(total)})",
                "Intereses más cargos sobre el giro del mes. Es la parte que se evapora.",
                Formato.PORCENTAJE_CORTO,
            )
            renglon(
                "Carga sobre el ingreso",
                "IF(${Nombres.INGRESO}>0,${valor(total)}/${Nombres.INGRESO},\"Falta el ingreso\")",
                "Escribe tu ingreso en la hoja «Parámetros» para que esta fila diga algo.",
                Formato.PORCENTAJE_CORTO,
            )

            blanco()
            fila(seccion("Pagando lo que el banco exija"))

            val mesesBase = renglon(
                "Meses hasta quedar libre",
                "SUM(${Nombres.PLAN_ACTIVO})",
                "Meses del plan base en los que todavía se amortiza algo. Se cuenta sobre el capital: un mes de pura cuota de manejo no es un mes de deuda.",
                Formato.ENTERO,
            )
            renglon(
                "Sales de deudas en",
                "IF(${valor(mesesBase)}=0,\"Ya estás\",EDATE(${Nombres.PRIMERA_CUOTA},${valor(mesesBase)}-1))",
                "El mes en que se paga la última cuota.",
                Formato.FECHA,
            )
            val giradoBase = renglon(
                "Total que vas a girar",
                "SUM(${Nombres.PLAN_EXIGIDO})",
                "Suma de la columna «Total exigido» del plan base.",
                Formato.MONEDA_FUERTE,
            )
            val interesBase = renglon(
                "· De eso, intereses",
                "SUM(${Nombres.PLAN_INTERES})+SUM(${Nombres.PLAN_INTERES_CREDITO})",
                "Debería coincidir con «Intereses que faltan por causarse» de arriba.",
            )
            renglon(
                "· Y en cuota de manejo y seguros",
                "SUM(${Nombres.PLAN_FIJOS})",
                "Lo que cuesta tener los productos abiertos hasta terminar de pagarlos.",
            )
            renglon(
                "El mes más apretado",
                "IF(${Nombres.INGRESO}>0,MAX(${Nombres.PLAN_CARGA}),\"Falta el ingreso\")",
                "La mayor proporción del ingreso que se lleva un solo mes.",
                Formato.PORCENTAJE_CORTO,
            )
            renglon(
                "Meses por encima del umbral",
                "IF(${Nombres.INGRESO}>0,COUNTIF(${Nombres.PLAN_CARGA},\">\"&${Nombres.UMBRAL_CARGA}),\"Falta el ingreso\")",
                "Cuántos meses pasan del umbral que fijaste en «Parámetros».",
                Formato.ENTERO,
            )

            blanco()
            fila(seccion("Sosteniendo el pago del primer mes"))

            renglon(
                "Cuota que sostienes",
                Nombres.PRESUPUESTO,
                "Cámbiala en la hoja «Parámetros» y todo este bloque se recalcula.",
                Formato.MONEDA_FUERTE,
            )
            val mesesSost = renglon(
                "Meses hasta quedar libre",
                "SUM(${Nombres.SOST_ACTIVO})",
                "Lo mismo, sobre la hoja «Sosteniendo». Aquí el prepago también cuenta como amortizar.",
                Formato.ENTERO,
            )
            renglon(
                "Sales de deudas en",
                "IF(${valor(mesesSost)}=0,\"Ya estás\",EDATE(${Nombres.PRIMERA_CUOTA},${valor(mesesSost)}-1))",
                "",
                Formato.FECHA,
            )
            renglon(
                "Meses que ganas",
                "MAX(0,${valor(mesesBase)}-${valor(mesesSost)})",
                "Cuánto se adelanta la salida por no dejar bajar la cuota.",
                Formato.ENTERO,
            )
            val giradoSost = renglon(
                "Total que vas a girar",
                "SUM(${Nombres.SOST_PAGADO})",
                "Incluye el prepago voluntario, no solo lo exigido.",
            )
            val interesSost = renglon(
                "· De eso, intereses",
                "SUM(${Nombres.SOST_INTERES})+SUM(${Nombres.SOST_INTERES_CREDITO})",
                "",
            )
            renglon(
                "Intereses que te ahorras",
                "MAX(0,${valor(interesBase)}-${valor(interesSost)})",
                "La diferencia de intereses entre los dos escenarios. Es el premio por sostener la cuota.",
                Formato.MONEDA_FUERTE,
            )
            renglon(
                "Diferencia en lo que giras",
                "${valor(giradoSost)}-${valor(giradoBase)}",
                "Negativo significa que sosteniendo la cuota terminas girando menos plata en total.",
            )

            blanco()
            fila(seccion("Controles de cuadre"))

            renglon(
                "Deuda de productos sin explicar",
                "SUMIF(${Nombres.PRODUCTOS_TIPO},\"${Etiquetas.TARJETA}\",${Nombres.PRODUCTOS_SALDO})" +
                    "+SUMIF(${Nombres.PRODUCTOS_TIPO},\"${Etiquetas.CREDITO}\",${Nombres.PRODUCTOS_SALDO})" +
                    "-${valor(deudaTotal)}",
                "Lo que dicen los saldos y las deudas no explican. Si no es cero, falta importar movimientos de algún producto.",
            )
            renglon(
                "Intereses del plan vs. los pactados",
                "${valor(interesBase)}-${valor(interesPorCausar)}",
                "Dos caminos distintos para la misma cifra: si difieren, es que el plan se cortó antes de terminar de pagar.",
            )

            pie(
                "Cualquier celda de esta hoja se puede rastrear: selecciónala y usa «Rastrear precedentes» para llegar hasta la compra concreta que la origina.",
                "La hoja «Cómo se calcula» explica de dónde sale cada una y por qué se calcula así.",
            )
        }
    }

    /** Una fila «concepto — cifra — de dónde sale». Devuelve su número. */
    private fun HojaExcel.renglon(
        rotulo: String,
        expresion: String,
        explicacion: String,
        formato: Formato = Formato.MONEDA,
    ): Int = fila(etiqueta(rotulo), formula(expresion, formato), nota(explicacion))

    private const val COL_VALOR = 1

    /** La celda con la cifra de una fila, para poder encadenarlas. */
    private fun valor(fila: Int): String = enFila(fila, COL_VALOR)
}
