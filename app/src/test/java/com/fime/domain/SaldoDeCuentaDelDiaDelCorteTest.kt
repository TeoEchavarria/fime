package com.fime.domain

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * El saldo que certifica el extracto de una cuenta es el de la noche del último
 * día. `periodoFin` se guarda a las 00:00, así que un SMS de ese mismo día —que
 * lleva su hora— parecía posterior al corte y se contaba dos veces.
 */
class SaldoDeCuentaDelDiaDelCorteTest {

    private val zona = ZoneId.systemDefault()
    private fun epoch(f: LocalDateTime) = f.atZone(zona).toInstant().toEpochMilli()

    private val corte = epoch(LocalDate.of(2026, 9, 30).atStartOfDay())

    private val extracto = Statement(
        id = 1,
        instrumentoId = 12,
        periodoInicio = epoch(LocalDate.of(2026, 6, 30).atStartOfDay()),
        periodoFin = corte,
        pagarAntesDe = corte,
        pagoMinimo = 0.0,
        pagoTotal = 0.0,
        saldoTotal = 1_239_870.69,
    )

    private fun salida(fecha: LocalDateTime, valor: Double) = Movimiento(
        instrumentoId = 12,
        tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
        fechaHora = epoch(fecha),
        valor = valor,
        contraparte = "x",
        fuente = FuenteMovimiento.SMS,
    )

    private fun saldo(vararg movs: Movimiento) = CalculadoraSaldo.calcular(
        TipoInstrumento.CUENTA, extracto, movs.toList(),
        hoy = epoch(LocalDateTime.of(2026, 10, 10, 12, 0)),
    ).valor

    @Test
    fun `lo del mismo dia del corte ya esta en el saldo certificado`() {
        val delDiaDelCorte = salida(LocalDateTime.of(2026, 9, 30, 16, 53), 145_522.68)

        assertEquals(1_239_870.69, saldo(delDiaDelCorte), 0.001)
    }

    @Test
    fun `lo del dia siguiente si se descuenta`() {
        val despues = salida(LocalDateTime.of(2026, 10, 1, 0, 0), 200_000.0)

        assertEquals(1_039_870.69, saldo(despues), 0.001)
    }

    @Test
    fun `el primer instante del dia siguiente ya es posterior`() {
        val despues = salida(LocalDateTime.of(2026, 10, 1, 0, 0, 1), 1_000.0)

        assertEquals(1_238_870.69, saldo(despues), 0.001)
    }
}
