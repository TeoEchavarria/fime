package com.fime.sms

import com.fime.data.db.dao.SmsNoReconocidoDao
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.SmsNoReconocido
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository

/** Qué pasó con un SMS. Se usa para el log y, más adelante, para avisar en pantalla. */
sealed interface ResultadoSms {
    /** No es del banco: se descarta sin guardar nada. */
    data object Ignorado : ResultadoSms

    /** Es del banco pero ningún patrón lo entendió: queda en la bandeja para revisar. */
    data object NoReconocido : ResultadoSms

    /** Ya existía un movimiento equivalente (llegó dos veces, o ya vino del extracto). */
    data object Duplicado : ResultadoSms

    data class Registrado(val movimientoId: Long, val instrumentoId: Long) : ResultadoSms
}

/**
 * Convierte un SMS en un registro de la base de datos.
 *
 * Se separa del `BroadcastReceiver` para poder probarlo sin el framework de Android
 * y para poder reprocesar mensajes de la bandeja cuando se agregue un patrón nuevo.
 */
class SmsProcessor(
    private val instrumentos: InstrumentoRepository,
    private val movimientos: MovimientoRepository,
    private val noReconocidos: SmsNoReconocidoDao,
) {

    suspend fun procesar(
        remitente: String,
        cuerpo: String,
        recibidoEn: Long = System.currentTimeMillis(),
    ): ResultadoSms {
        // Los mensajes personales ni se miran: no deben acabar en la bandeja.
        if (!SmsParser.esDelBanco(remitente, cuerpo)) return ResultadoSms.Ignorado

        val datos = SmsParser.parse(cuerpo)
            ?: run {
                noReconocidos.insertar(
                    SmsNoReconocido(
                        remitente = remitente,
                        cuerpo = cuerpo,
                        recibidoEn = recibidoEn,
                    )
                )
                return ResultadoSms.NoReconocido
            }

        // Si la tarjeta o cuenta todavía no existe se crea sola: perder el
        // movimiento por no tenerla registrada sería peor que un alias provisional.
        val instrumento = instrumentos.obtenerOCrearPorLast4(
            last4 = datos.last4,
            tipo = datos.tipoInstrumento,
        )

        val id = movimientos.registrar(
            Movimiento(
                instrumentoId = instrumento.id,
                tipo = datos.tipo,
                fechaHora = datos.fechaHora,
                valor = datos.valor,
                contraparte = datos.contraparte,
                fuente = FuenteMovimiento.SMS,
                rawSms = cuerpo,
            )
        )

        return if (id != null) {
            ResultadoSms.Registrado(movimientoId = id, instrumentoId = instrumento.id)
        } else {
            ResultadoSms.Duplicado
        }
    }
}
