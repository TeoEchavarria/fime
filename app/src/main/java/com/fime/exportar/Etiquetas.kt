package com.fime.exportar

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.Confianza
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Cómo se nombra cada cosa dentro del libro.
 *
 * Están juntas y son constantes porque varias fórmulas las comparan como texto
 * —`SUMIF(Productos_tipo,"Tarjeta de crédito",…)`—, así que cambiar una etiqueta
 * suelta rompería en silencio la suma que la busca.
 */
internal object Etiquetas {

    const val TARJETA = "Tarjeta de crédito"
    const val CREDITO = "Crédito"
    const val CUENTA = "Cuenta"

    fun de(tipo: TipoInstrumento): String = when (tipo) {
        TipoInstrumento.TARJETA_CREDITO -> TARJETA
        TipoInstrumento.CREDITO -> CREDITO
        TipoInstrumento.CUENTA -> CUENTA
    }

    fun de(tipo: TipoMovimiento): String = when (tipo) {
        TipoMovimiento.COMPRA -> "Compra"
        TipoMovimiento.AVANCE -> "Avance de efectivo"
        TipoMovimiento.ABONO -> "Pago o abono"
        TipoMovimiento.CARGO -> "Cargo del banco"
        TipoMovimiento.TRANSFERENCIA_SALIDA -> "Transferencia enviada"
        TipoMovimiento.TRANSFERENCIA_ENTRADA -> "Consignación recibida"
        TipoMovimiento.OTRO -> "Otro"
    }

    fun de(fuente: FuenteMovimiento): String = when (fuente) {
        FuenteMovimiento.SMS -> "SMS del banco"
        FuenteMovimiento.EXTRACTO -> "Extracto importado"
        FuenteMovimiento.MANUAL -> "Registrado a mano"
    }

    fun de(confianza: Confianza): String = when (confianza) {
        Confianza.ALTA -> "Al día"
        Confianza.MEDIA -> "Del corte, sin movimientos posteriores"
        Confianza.STALE -> "Desactualizado: revísalo contra el banco"
    }

    fun si(valor: Boolean): String = if (valor) "Sí" else "No"
}

/** Una fecha del modelo (epoch millis) en el calendario del teléfono. */
internal fun diaDe(epochMillis: Long): LocalDate =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()
