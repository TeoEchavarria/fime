package com.fime.domain

/** Lo que hay que pagar en un mes concreto. */
data class MesDeCuotas(
    val numero: Int,
    /** Suma de las cuotas de las compras que siguen vigentes ese mes. */
    val cuotasDeCompras: Double,
    val interes: Double,
    val otrosCargos: Double,
    /** Saldo de capital antes de pagar. */
    val saldoInicial: Double,
    val saldoFinal: Double,
    /** Cuántas compras siguen aportando cuota. */
    val comprasVigentes: Int,
    /** Compras que se terminan de pagar justo este mes. */
    val comprasQueTerminan: List<String>,
) {
    /** Total a pagar en el mes: capital + intereses + cargos fijos. */
    val total: Double get() = cuotasDeCompras + interes + otrosCargos
}

/**
 * Resultado del calendario, con los totales que interesa ver de un vistazo.
 */
data class Calendario(
    val meses: List<MesDeCuotas>,
    val interesTotal: Double,
    val cargosTotal: Double,
    val capitalTotal: Double,
) {
    val duracionMeses: Int get() = meses.size
    val totalAPagar: Double get() = capitalTotal + interesTotal + cargosTotal

    /** La cuota del próximo mes, que es la que hay que tener lista. */
    val cuotaProximoMes: Double get() = meses.firstOrNull()?.total ?: 0.0

    /** La cuota más alta de todo el plan. */
    val cuotaMaxima: Double get() = meses.maxOfOrNull { it.total } ?: 0.0
}

/**
 * Arma el plan de pagos mes a mes a partir de las compras diferidas.
 *
 * Refleja cómo factura realmente una tarjeta de crédito: cada compra aporta su
 * cuota mientras le queden meses, y encima se cobran los intereses del saldo y
 * los cargos fijos. Por eso **la cuota baja a medida que las compras se acaban**,
 * en vez de ser un valor constante.
 */
object CalendarioCuotas {

    /** Tope de seguridad: 10 años. */
    private const val MAX_MESES = 120

    fun calcular(
        compras: List<CompraDiferida>,
        tasaMensual: Double,
        otrosCargos: Double = 0.0,
        /**
         * Deuda no diferida (compras a una cuota, intereses ya causados). Se paga
         * completa el primer mes, que es como la cobra el banco.
         */
        saldoNoDiferido: Double = 0.0,
    ): Calendario {
        if (compras.isEmpty() && saldoNoDiferido <= 0.0) {
            return Calendario(emptyList(), 0.0, 0.0, 0.0)
        }

        val restantes = compras.map { it.cuotasRestantes }.toMutableList()
        var saldo = AmortizationEngine.saldoDiferido(compras) + saldoNoDiferido

        val meses = mutableListOf<MesDeCuotas>()
        var interesAcumulado = 0.0
        var cargosAcumulados = 0.0
        var mes = 1

        while (saldo > 0.005 && mes <= MAX_MESES) {
            val saldoInicial = saldo
            val interes = AmortizationEngine.interesDelMes(saldo, tasaMensual)

            val vigentes = compras.indices.filter { restantes[it] > 0 }
            val cuotas = vigentes.sumOf { compras[it].valorCuota }

            // Lo no diferido se salda de una en el primer mes.
            val extra = if (mes == 1) saldoNoDiferido else 0.0
            val capitalDelMes = minOf(cuotas + extra, saldo)

            val terminan = vigentes
                .filter { restantes[it] == 1 }
                .map { compras[it].descripcion }

            saldo -= capitalDelMes

            meses += MesDeCuotas(
                numero = mes,
                cuotasDeCompras = capitalDelMes,
                interes = interes,
                otrosCargos = otrosCargos,
                saldoInicial = saldoInicial,
                saldoFinal = saldo.coerceAtLeast(0.0),
                comprasVigentes = vigentes.size,
                comprasQueTerminan = terminan,
            )

            interesAcumulado += interes
            cargosAcumulados += otrosCargos

            vigentes.forEach { restantes[it]-- }
            mes++

            // Sin compras vigentes y con saldo pendiente, el plan no avanzaría:
            // se cobra el resto de una para no ciclar sin fin.
            if (restantes.none { it > 0 } && saldo > 0.005) {
                val interesFinal = AmortizationEngine.interesDelMes(saldo, tasaMensual)
                meses += MesDeCuotas(
                    numero = mes,
                    cuotasDeCompras = saldo,
                    interes = interesFinal,
                    otrosCargos = otrosCargos,
                    saldoInicial = saldo,
                    saldoFinal = 0.0,
                    comprasVigentes = 0,
                    comprasQueTerminan = emptyList(),
                )
                interesAcumulado += interesFinal
                cargosAcumulados += otrosCargos
                saldo = 0.0
            }
        }

        return Calendario(
            meses = meses,
            interesTotal = interesAcumulado,
            cargosTotal = cargosAcumulados,
            capitalTotal = meses.sumOf { it.cuotasDeCompras },
        )
    }
}
