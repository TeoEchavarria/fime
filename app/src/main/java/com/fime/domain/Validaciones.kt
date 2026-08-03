package com.fime.domain

import com.fime.importer.ExtractoAhorros
import com.fime.importer.ExtractoCabecera
import com.fime.importer.ExtractoCredito
import kotlin.math.abs

/**
 * Resultado de un checksum interno del extracto.
 *
 * Cuando falla casi siempre es **un error de parseo, no del banco**. Por eso
 * estas validaciones corren antes de que el motor de reglas opine: sin ellas,
 * un número mal leído se convertiría en una alerta falsa y en una pregunta
 * inútil al usuario.
 */
data class Validacion(
    val id: String,
    val descripcion: String,
    val paso: Boolean,
    val esperado: Double,
    val obtenido: Double,
    val tolerancia: Double,
) {
    val diferencia: Double get() = obtenido - esperado

    /** Mensaje listo para mostrar cuando falla. */
    val detalle: String
        get() = "$id: esperado %.2f, obtenido %.2f (dif %.2f)"
            .format(esperado, obtenido, diferencia)
}

/**
 * Checksums que el propio extracto permite verificar.
 *
 * Todos comparan dos caminos hacia la misma cifra: si no coinciden, alguno de
 * los dos se leyó mal.
 */
object Validaciones {

    private fun revisar(
        id: String,
        descripcion: String,
        esperado: Double,
        obtenido: Double,
        tolerancia: Double,
    ) = Validacion(
        id = id,
        descripcion = descripcion,
        paso = abs(obtenido - esperado) <= tolerancia,
        esperado = esperado,
        obtenido = obtenido,
        tolerancia = tolerancia,
    )

    /**
     * V1 — Extracto de cuenta: `saldo anterior + abonos − cargos = saldo actual`.
     *
     * Es el checksum más fuerte que existe en estos archivos. Si el lector pierde
     * filas —como pasaba al extraer el PDF sin seguir la matriz de texto—, esta
     * cuenta no da.
     */
    fun v1(extracto: ExtractoAhorros): Validacion = revisar(
        id = "V1",
        descripcion = "El saldo del extracto cuadra con sus abonos y cargos",
        esperado = extracto.saldoActual ?: 0.0,
        obtenido = extracto.saldoAnterior + extracto.totalAbonos - extracto.totalCargos,
        tolerancia = 0.01,
    )

    /**
     * V1b — La suma de los movimientos leídos reproduce el saldo final.
     *
     * Complementa a V1: aquella valida los totales declarados; esta valida que
     * se hayan leído **todas** las filas.
     */
    fun v1Movimientos(extracto: ExtractoAhorros): Validacion = revisar(
        id = "V1b",
        descripcion = "Los movimientos leídos reproducen el saldo final",
        esperado = extracto.saldoActual ?: 0.0,
        obtenido = extracto.saldoAnterior + extracto.movimientos.sumOf { it.valor },
        tolerancia = 0.02,
    )

    /**
     * V2 — Extracto de tarjeta:
     * `saldo anterior + compras + intereses + otros − pagos = pago total`.
     */
    fun v2(cabecera: ExtractoCabecera): Validacion = revisar(
        id = "V2",
        descripcion = "El pago total cuadra con el movimiento del periodo",
        esperado = cabecera.pagoTotal,
        obtenido = cabecera.saldoAnterior + cabecera.comprasDelMes +
            cabecera.interesesCorrientes + cabecera.interesesMora +
            cabecera.otrosCargos - cabecera.pagosAbonos,
        tolerancia = 1.0,
    )

    /**
     * V3 — `cupo total − cupo disponible = saldo utilizado`.
     *
     * Devuelve null cuando el extracto no publica los cupos, que es distinto de
     * fallar: no se puede validar lo que no viene.
     */
    fun v3(cabecera: ExtractoCabecera): Validacion? {
        val total = cabecera.cupoTotal ?: return null
        val disponible = cabecera.cupoDisponible ?: return null

        return revisar(
            id = "V3",
            descripcion = "El cupo usado cuadra con el saldo del corte",
            esperado = total - disponible,
            obtenido = cabecera.pagoTotal,
            tolerancia = 1.0,
        )
    }

    /**
     * V5 — El desglose del crédito suma su cuota.
     *
     * `abono a capital + intereses + mora + seguro + otros = total`.
     */
    fun v5(credito: ExtractoCredito): Validacion = revisar(
        id = "V5",
        descripcion = "El desglose de la cuota suma el total",
        esperado = credito.cuotaTotal,
        obtenido = credito.abonoCapital + credito.interesCorriente +
            credito.interesMora + credito.seguroVida + credito.otrosConceptos,
        tolerancia = 1.0,
    )

    /**
     * Un extracto sin ninguna cifra no es "saldo cero": es que no se leyó, o que
     * corresponde a otra moneda.
     *
     * El extracto Amex de julio 2026 es exactamente este caso: trae la sección en
     * dólares con todo en cero, y tomarlo al pie de la letra daría un saldo
     * negativo al restarle los pagos hechos en pesos.
     */
    fun extractoVacio(cabecera: ExtractoCabecera): Boolean =
        cabecera.pagoTotal == 0.0 &&
            cabecera.saldoAnterior == 0.0 &&
            cabecera.comprasDelMes == 0.0 &&
            cabecera.interesesCorrientes == 0.0
}
