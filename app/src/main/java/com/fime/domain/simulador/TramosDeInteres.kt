package com.fime.domain.simulador

import kotlin.math.sqrt

/**
 * Un trecho del plan en que el interés mensual se mantiene parecido.
 *
 * @param desde primer mes del trecho, contando desde 1.
 * @param hasta último mes del trecho, incluido.
 */
data class TramoDeInteres(
    val desde: Int,
    val hasta: Int,
    val interesPromedio: Double,
    val pagoPromedio: Double,
) {
    val meses: Int get() = hasta - desde + 1
}

/**
 * Resume la tabla de amortización en dos o tres frases.
 *
 * Ciento veinte filas de "mes, capital, interés" no se leen: lo que el usuario
 * necesita es "vas a pagar unos 300 mil de intereses al mes durante nueve meses
 * y luego unos 150 mil durante seis años". Se parte la serie de intereses en
 * pocos trechos casi constantes —el corte óptimo por mínimos cuadrados— y de
 * cada uno se da el promedio.
 *
 * Se usan los menos trechos que bastan para que el promedio no se aleje más de
 * [TOLERANCIA] del valor de cada mes, con un máximo de [MAX_TRAMOS]: más
 * trechos serían otra vez una tabla.
 */
object TramosDeInteres {

    const val MAX_TRAMOS = 3

    /** Error típico admitido, como fracción del interés medio. */
    private const val TOLERANCIA = 0.2

    fun de(proyeccion: Proyeccion, maxTramos: Int = MAX_TRAMOS): List<TramoDeInteres> {
        // Hasta el último mes que todavía cobra intereses: la cola de meses que
        // solo pagan cuota de manejo no es parte de la deuda.
        val ultimo = proyeccion.meses.indexOfLast { it.interes > 0.5 }
        if (ultimo < 0) return emptyList()
        val meses = proyeccion.meses.subList(0, ultimo + 1)
        val x = meses.map { it.interes }
        val n = x.size

        val suma = DoubleArray(n + 1)
        val cuadrados = DoubleArray(n + 1)
        for (i in 0 until n) {
            suma[i + 1] = suma[i] + x[i]
            cuadrados[i + 1] = cuadrados[i] + x[i] * x[i]
        }
        // Error cuadrático de resumir x[a..b) con su promedio.
        fun costo(a: Int, b: Int): Double {
            val s = suma[b] - suma[a]
            return (cuadrados[b] - cuadrados[a]) - s * s / (b - a)
        }

        // Un trecho de un solo mes es ruido —el primer corte, una compra que se
        // acaba—, no una etapa del plan. Se evita cuando la serie da para ello.
        val minimo = if (n >= 3 * maxTramos) 2 else 1
        val media = suma[n] / n

        var mejor: List<IntRange> = listOf(0 until n)
        for (k in 1..maxTramos.coerceAtMost(n / minimo).coerceAtLeast(1)) {
            val cortes = particion(n, k, minimo, ::costo) ?: continue
            mejor = cortes
            val error = cortes.sumOf { costo(it.first, it.last + 1) }
            if (sqrt(error / n) <= TOLERANCIA * media) break
        }

        return mejor.map { r ->
            val trecho = meses.subList(r.first, r.last + 1)
            TramoDeInteres(
                desde = r.first + 1,
                hasta = r.last + 1,
                interesPromedio = trecho.sumOf { it.interes } / trecho.size,
                pagoPromedio = trecho.sumOf { it.pago } / trecho.size,
            )
        }
    }

    /** Partición óptima de [0, n) en exactamente [k] trechos de al menos [minimo]. */
    private fun particion(
        n: Int,
        k: Int,
        minimo: Int,
        costo: (Int, Int) -> Double,
    ): List<IntRange>? {
        if (k * minimo > n) return null
        val inf = Double.MAX_VALUE
        // dp[j][i]: menor error cubriendo los primeros i meses con j trechos.
        val dp = Array(k + 1) { DoubleArray(n + 1) { inf } }
        val desde = Array(k + 1) { IntArray(n + 1) }
        dp[0][0] = 0.0
        for (j in 1..k) {
            for (i in j * minimo..n) {
                for (a in (j - 1) * minimo..i - minimo) {
                    if (dp[j - 1][a] == inf) continue
                    val c = dp[j - 1][a] + costo(a, i)
                    if (c < dp[j][i]) {
                        dp[j][i] = c
                        desde[j][i] = a
                    }
                }
            }
        }
        if (dp[k][n] == inf) return null

        val cortes = ArrayDeque<IntRange>()
        var fin = n
        for (j in k downTo 1) {
            val a = desde[j][fin]
            cortes.addFirst(a until fin)
            fin = a
        }
        return cortes.toList()
    }
}
