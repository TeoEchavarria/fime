package com.fime.domain.mensual

import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoInstrumento
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * Lo que entró y salió de una cuenta en un mes, y con qué saldo quedó.
 *
 * La deuda y la cuenta responden preguntas distintas: la tarjeta dice cuánto hay
 * que girar, la cuenta dice con qué se gira. Sin esto, la vista del mes contaba
 * lo que se debe pero no si había plata para pagarlo.
 *
 * Los movimientos van por id: la pantalla ya los tiene todos y así la foto del
 * mes no duplica en memoria una lista que puede traer cientos de filas.
 */
data class FlujoDeCuenta(
    val instrumentoId: Long,
    val nombre: String,
    /** Saldo derivado **de hoy**, no del cierre del mes que se esté mirando. */
    val saldo: Double,
    val entradas: List<Long>,
    val salidas: List<Long>,
    val totalEntradas: Double,
    val totalSalidas: Double,
) {
    /** Lo que la cuenta ganó o perdió en el mes. */
    val neto: Double get() = totalEntradas - totalSalidas

    val hayMovimiento: Boolean get() = entradas.isNotEmpty() || salidas.isNotEmpty()
}

object FlujoDeCuentas {

    /**
     * El flujo de cada cuenta en [mes].
     *
     * @param saldoDe saldo derivado por instrumento, tal como lo calcula
     *   `CalculadoraSaldo`. Se recibe hecho para no derivarlo dos veces: la
     *   pantalla ya lo necesita para la vista global.
     */
    fun delMes(
        cuentas: List<Instrumento>,
        movimientos: List<Movimiento>,
        mes: YearMonth,
        saldoDe: (Long) -> Double,
        zona: ZoneId = ZoneId.systemDefault(),
    ): List<FlujoDeCuenta> {
        val porInstrumento = movimientos
            .filter { mesDe(it.fechaHora, zona) == mes }
            .groupBy { it.instrumentoId }

        return cuentas
            .filter { it.tipo == TipoInstrumento.CUENTA }
            .map { cuenta ->
                val delMes = porInstrumento[cuenta.id].orEmpty()
                // El signo lo decide el tipo, no el valor: `valor` siempre es
                // positivo (ver Movimiento.valor).
                val entradas = delMes.filter { it.tipo.signo > 0 }
                val salidas = delMes.filter { it.tipo.signo < 0 }

                FlujoDeCuenta(
                    instrumentoId = cuenta.id,
                    nombre = cuenta.alias,
                    saldo = saldoDe(cuenta.id),
                    entradas = entradas.map { it.id },
                    salidas = salidas.map { it.id },
                    totalEntradas = entradas.sumOf { it.valor },
                    totalSalidas = salidas.sumOf { it.valor },
                )
            }
    }

    private fun mesDe(epochMillis: Long, zona: ZoneId): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(epochMillis).atZone(zona))
}
