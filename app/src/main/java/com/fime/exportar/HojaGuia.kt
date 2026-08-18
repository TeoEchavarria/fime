package com.fime.exportar

/**
 * De dónde sale cada cifra y por qué se calcula así.
 *
 * Una fórmula dice **cómo** se calcula algo, pero no por qué se eligió esa
 * fórmula y no otra, que es lo que hay que saber antes de cambiarla. Aquí queda
 * el razonamiento que en la app vive en los comentarios del código: qué error
 * concreto se estaba cometiendo antes y qué lo corrigió.
 */
internal object HojaGuia {

    private data class Concepto(
        val nombre: String,
        val donde: String,
        val comoSeCalcula: String,
        val deDondeSale: String,
        val porQue: String,
    )

    fun escribir(libro: LibroExcel) {
        libro.hoja(Hojas.GUIA) {
            anchos(30.0, 26.0, 52.0, 42.0, 96.0)

            encabezarTabla(
                rotulo = "Cómo se calcula cada cosa",
                explicacion = "Una fila por concepto. La columna «Por qué» es la que importa si vas a cambiar una fórmula.",
                columnas = listOf(
                    "Concepto",
                    "Dónde está",
                    "Cómo se calcula",
                    "De dónde salen los datos",
                    "Por qué así y no de otra forma",
                ),
            )

            CONCEPTOS.forEach { concepto ->
                fila(
                    texto(concepto.nombre, Formato.ETIQUETA),
                    texto(concepto.donde),
                    texto(concepto.comoSeCalcula),
                    texto(concepto.deDondeSale),
                    texto(concepto.porQue),
                )
            }

            pie(
                "Este libro se recalcula solo al abrirse: las fórmulas se guardaron sin resultado para que lo que veas sea siempre lo que dicen, y no una cifra vieja.",
                "Si una celda sale en blanco al abrir, dile a tu programa de hojas de cálculo que recalcule (en Excel, Ctrl+Alt+F9).",
            )
        }
    }

    private val CONCEPTOS = listOf(
        Concepto(
            nombre = "La unidad de deuda",
            donde = "Hoja «Deudas»",
            comoSeCalcula = "Una fila por compra, no una por tarjeta",
            deDondeSale = "Detalle de cuotas del extracto («5/36»)",
            porQue = "Una tarjeta es un contenedor de N deudas, cada una con su plazo y su tasa pactada al origen, y las de una sola cuota van al 0 %. Tratarla como una sola deuda con tasa promedio da un interés muy por encima del que cobra el banco y un plazo que no respeta el calendario de ninguna compra.",
        ),
        Concepto(
            nombre = "Capital pendiente de una compra",
            donde = "«Deudas» → Capital pendiente",
            comoSeCalcula = "cuota de capital × cuotas restantes",
            deDondeSale = "Extracto: valor de la cuota y «n de N»",
            porQue = "El capital de la cuota es fijo durante toda la vida de la compra. Lo que decrece mes a mes es el interés, porque el saldo baja: por eso el pago total de una diferida baja aunque el banco anuncie una cuota constante.",
        ),
        Concepto(
            nombre = "Tasa de una deuda",
            donde = "«Deudas» → Tasa mensual",
            comoSeCalcula = "Se busca en «Productos» por el nombre del producto",
            deDondeSale = "Hoja «Productos», columna Tasa mensual",
            porQue = "Para que cambiar la tasa de una tarjeta re-precie de golpe todas sus compras. Si estuviera escrita en cada fila habría que corregirla una por una y bastaría con olvidar una para que el plan quedara mal.",
        ),
        Concepto(
            nombre = "Compras que no causan intereses",
            donde = "«Deudas» → ¿Causa intereses?",
            comoSeCalcula = "En «No», la tasa de esa fila queda en cero",
            deDondeSale = "El banco no financia las compras a una cuota",
            porQue = "No se deduce del número de cuotas. Lo normal es que una compra a una cuota vaya al 0 %, pero una tarjeta sin detalle de compras se reconstruye como una sola cuota que sí causa intereses, calibrada contra lo que el extracto ya cobró. Con la regla automática esa deuda perdería su interés.",
        ),
        Concepto(
            nombre = "Interés que le falta a una compra",
            donde = "«Deudas» → Interés que falta",
            comoSeCalcula = "tasa × capital pendiente × (cuotas restantes + 1) / 2",
            deDondeSale = "Las tres columnas de la izquierda",
            porQue = "Sale de sumar los saldos decrecientes: cada mes el saldo baja en una cuota de capital, así que la suma de los saldos es el capital pendiente por (restantes + 1) partido por dos. Multiplicar la tasa por el saldo actual y por los meses daría bastante de más.",
        ),
        Concepto(
            nombre = "Ahorro por peso abonado",
            donde = "«Deudas» → última columna",
            comoSeCalcula = "tasa × (cuotas restantes + 1) / 2",
            deDondeSale = "Tasa y cuotas restantes de esa deuda",
            porQue = "Es la métrica correcta para decidir a qué deuda abonar, y no la tasa sola: una deuda barata pero larga puede ahorrar más por cada peso que una cara a punto de terminarse. Ordenar solo por tasa —la «avalancha» clásica— deja plata sobre la mesa.",
        ),
        Concepto(
            nombre = "Cuota disponible de un crédito",
            donde = "«Créditos» → Disponible",
            comoSeCalcula = "cuota que cobra el banco − seguro y otros",
            deDondeSale = "Extracto del crédito",
            porQue = "El seguro y los otros conceptos no atacan la deuda: son cargos fijos por cada mes de vida del crédito. Amortizar con la cuota completa daría un plazo más corto que el real.",
        ),
        Concepto(
            nombre = "Plazo de un crédito",
            donde = "«Créditos» → Meses restantes",
            comoSeCalcula = "n = −ln(1 − S·i/D) / ln(1+i)",
            deDondeSale = "Saldo, tasa y cuota disponible",
            porQue = "Queda vacío a propósito cuando la cuota no cubre ni el interés: ahí no hay un plazo largo, hay una deuda que no se extingue nunca. Devolver un número grande la haría parecer un plazo.",
        ),
        Concepto(
            nombre = "Tasa mensual desde la efectiva anual",
            donde = "«Productos» → Tasa efectiva anual",
            comoSeCalcula = "mensual = (1 + anual)^(1/12) − 1",
            deDondeSale = "El extracto de crédito solo publica la efectiva anual",
            porQue = "No es dividir entre doce: eso ignora la capitalización y subestima el interés. En el libro la mensual es la que manda y la anual se deriva de ella, para que no haya dos celdas escribibles que puedan decir cosas distintas.",
        ),
        Concepto(
            nombre = "Tasa implícita del corte",
            donde = "«Productos» → penúltimas columnas",
            comoSeCalcula = "intereses del corte ÷ saldo",
            deDondeSale = "Extracto: intereses corrientes y saldo",
            porQue = "Es la forma de calibrar el modelo contra lo que el banco ya cobró en vez de confiar en la tasa nominal. Casi nunca coinciden, y no es un error: en una tarjeta solo la parte diferida causa intereses, así que la tasa efectiva sobre el saldo total siempre sale por debajo de la nominal.",
        ),
        Concepto(
            nombre = "Saldo de un producto",
            donde = "«Productos» → Saldo hoy",
            comoSeCalcula = "Suma de sus filas en la hoja «Saldos»",
            deDondeSale = "Extracto + compras sin facturar − pagos posteriores",
            porQue = "El extracto es lo único que el banco certifica; los archivos de movimientos son un delta, no un saldo. Sumar movimientos desde cero da una cifra que parece razonable pero no corresponde a nada, porque nunca se tiene el histórico completo.",
        ),
        Concepto(
            nombre = "Qué compras ya están facturadas",
            donde = "«Movimientos» → ¿Conciliado?",
            comoSeCalcula = "Lo dice el banco, no la fecha",
            deDondeSale = "Campo del extracto importado",
            porQue = "Comparar fechas falla: hay compras del 14 sin facturar cuando el corte del 15 sí incluyó otras del mismo día. Usar la fecha haría que unas compras se contaran dos veces y otras desaparecieran.",
        ),
        Concepto(
            nombre = "Capital del mes m",
            donde = "«Plan base» → Capital de tarjetas",
            comoSeCalcula = "Suma de las cuotas de capital de las deudas con cuotas restantes ≥ m",
            deDondeSale = "Hoja «Deudas»",
            porQue = "Como el capital de cada cuota es constante, no hace falta arrastrar el saldo mes a mes: cada fila del plan se calcula sola sobre la tabla de deudas. Por eso no hay tope de cuántas deudas caben, y añadir una compra la mete en todos los meses de golpe.",
        ),
        Concepto(
            nombre = "Interés del mes m",
            donde = "«Plan base» → Interés de tarjetas",
            comoSeCalcula = "Suma de tasa × cuota de capital × (cuotas restantes − m + 1)",
            deDondeSale = "Hoja «Deudas», deuda por deuda",
            porQue = "Cada deuda con su propia tasa. Aplicar una tasa única al saldo agregado mete un error sistemático en cuanto las compras se originaron en momentos distintos, y en una tarjeta siempre lo hicieron.",
        ),
        Concepto(
            nombre = "Cuota de manejo",
            donde = "«Plan base» → Cargos fijos",
            comoSeCalcula = "Se cobra mientras quede alguna deuda viva",
            deDondeSale = "«Productos» → Cargos fijos del mes",
            porQue = "Es un gasto de tener el producto abierto, no parte de la deuda. Mezclarla con la deuda haría creer que desaparece cuando se termina de pagar; dejarla suelta, que se paga para siempre.",
        ),
        Concepto(
            nombre = "Amortización de un crédito",
            donde = "«Créditos mes a mes»",
            comoSeCalcula = "interés = saldo × tasa; capital = mín(disponible − interés, saldo)",
            deDondeSale = "Hoja «Créditos»",
            porQue = "Aquí sí hay que arrastrar el saldo fila a fila: el interés de cada mes se calcula sobre lo que dejó el mes anterior. Es la razón de que esta hoja tenga una columna por crédito y el plan de tarjetas no.",
        ),
        Concepto(
            nombre = "El escenario «sosteniendo»",
            donde = "Hoja «Sosteniendo»",
            comoSeCalcula = "Se gira el presupuesto fijo; lo que sobra prepaga capital",
            deDondeSale = "«Parámetros» → Presupuesto mensual",
            porQue = "Como las cuotas exigidas van bajando solas, el sobrante crece mes a mes sin hacer nada: es el efecto bola de nieve. Es el único escenario del libro que no tiene fórmula cerrada, porque el prepago de un mes cambia las cuotas del siguiente.",
        ),
        Concepto(
            nombre = "A qué deuda va el prepago",
            donde = "«Sosteniendo» → Orden de prepago",
            comoSeCalcula = "De mayor a menor ahorro por peso; el empate lo rompe el orden de la hoja «Deudas»",
            deDondeSale = "«Deudas» → Ahorro por peso abonado",
            porQue = "Las compras a una cuota quedan fuera porque están al 0 %: prepagarlas no ahorra ni un peso, solo mueve dinero de sitio. Y se prepaga sobre las cuotas futuras, no sobre la de este mes, que ya se está pagando aparte.",
        ),
        Concepto(
            nombre = "Meses hasta quedar libre",
            donde = "«Resumen»",
            comoSeCalcula = "Cuántos meses del plan todavía amortizan algo",
            deDondeSale = "Columnas de capital de «Plan base» y «Sosteniendo»",
            porQue = "Se cuenta sobre el capital y no sobre el total girado: un mes en que solo se paga cuota de manejo no es un mes de deuda, y contarlo alargaría la fecha de salida sin que se deba nada.",
        ),
        Concepto(
            nombre = "Reparto por categoría",
            donde = "Hoja «Categorías»",
            comoSeCalcula = "Suma «Deudas» y «Créditos» por el nombre de la categoría",
            deDondeSale = "Columna Categoría de esas dos hojas",
            porQue = "Lo que no tiene comercio del que deducirse —los intereses, la cuota de manejo, la cuota de un crédito sin etiquetar— cae en «Varios» y no se reparte entre las demás: prorratearlo daría una cifra construida que el banco no cobra así.",
        ),
        Concepto(
            nombre = "Deuda sin explicar",
            donde = "«Productos» y «Resumen»",
            comoSeCalcula = "saldo del producto − lo que suman sus deudas",
            deDondeSale = "«Productos», «Deudas» y «Créditos»",
            porQue = "Es el control de que no falta nada por importar. Cuando las compras conocidas no explican el saldo, la diferencia se cobra completa en el próximo corte: así el plan sale más exigente y nunca más corto de lo real, que es el error peligroso.",
        ),
        Concepto(
            nombre = "Añadir o quitar conceptos",
            donde = "Todas las hojas de datos",
            comoSeCalcula = "Escribe en una fila vacía o borra una fila entera",
            deDondeSale = "—",
            porQue = "Las filas de reserva ya traen las fórmulas puestas, y los rangos del libro tienen nombre: al insertar una fila dentro de la tabla, el rango se estira solo y las demás hojas siguen apuntando a la tabla completa. Si necesitas más filas de las que hay, insértalas en medio de la tabla y no al final, para que queden dentro del rango.",
        ),
    )
}
