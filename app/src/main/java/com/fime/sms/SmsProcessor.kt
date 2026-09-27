package com.fime.sms

import com.fime.data.db.dao.SmsNoReconocidoDao
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.SmsNoReconocido
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.domain.PeriodoDeCorte
import com.fime.domain.PeriodoImputado
import com.fime.ubicacion.Ubicacion

/** Qué pasó con un SMS. Se usa para el log y, más adelante, para avisar en pantalla. */
sealed interface ResultadoSms {
    /** No es del banco: se descarta sin guardar nada. */
    data object Ignorado : ResultadoSms

    /** Es del banco pero ningún patrón lo entendió: queda en la bandeja para revisar. */
    data object NoReconocido : ResultadoSms

    /** Ya existía un movimiento equivalente (llegó dos veces, o ya vino del extracto). */
    data object Duplicado : ResultadoSms

    /**
     * Se guardó el movimiento. Lleva encima los datos ya parseados y el alias del
     * producto porque quien avisa al usuario (la notificación) los necesita y no
     * tiene por qué volver a consultar la base de datos para armar una frase.
     */
    data class Registrado(
        val movimientoId: Long,
        val instrumentoId: Long,
        val datos: MovimientoSms,
        val alias: String,
        /**
         * A qué corte va y cuándo se paga. Null cuando no hay extracto del que
         * derivar el ciclo: ahí no se puede afirmar nada de fechas.
         */
        val periodo: PeriodoImputado? = null,
    ) : ResultadoSms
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
    /**
     * Opcional: sin él el movimiento se registra igual, solo que el aviso no
     * puede decir a qué corte va. Se deja con default para no obligar a las
     * pruebas que no miran fechas a construirlo.
     */
    private val statements: StatementRepository? = null,
    /**
     * Dónde está el usuario ahora, si activó guardar la ubicación. El SMS llega unos
     * segundos después de pagar, así que casi siempre sigue en el sitio. Se consulta
     * **después** de guardar el movimiento: sin señal o sin permiso el movimiento ya
     * quedó registrado y solo falta el lugar.
     */
    private val ubicar: (suspend () -> Ubicacion?)? = null,
) {

    suspend fun procesar(
        remitente: String,
        cuerpo: String,
        recibidoEn: Long = System.currentTimeMillis(),
    ): ResultadoSms {
        // Los mensajes personales ni se miran: no deben acabar en la bandeja.
        if (!SmsParser.esDelBanco(remitente, cuerpo)) return ResultadoSms.Ignorado

        // Del banco, pero sin plata de por medio: promociones, avisos de
        // seguridad, puntos. No son un movimiento que se haya perdido, así que no
        // van a la bandeja ni disparan aviso.
        if (!SmsParser.pareceTransaccion(cuerpo)) return ResultadoSms.Ignorado

        val datos = SmsParser.parse(cuerpo)
            ?: run {
                // Solo si no estaba ya: reprocesar la bandeja no puede apilar
                // tres copias del mismo mensaje.
                if (noReconocidos.contarCon(cuerpo) == 0) {
                    noReconocidos.insertar(
                        SmsNoReconocido(
                            remitente = remitente,
                            cuerpo = cuerpo,
                            recibidoEn = recibidoEn,
                        )
                    )
                }
                return ResultadoSms.NoReconocido
            }

        // Este mensaje ya se entiende: si estaba en la bandeja, deja de estarlo.
        noReconocidos.marcarResuelto(cuerpo)

        // Si la tarjeta o cuenta todavía no existe se crea sola: perder el
        // movimiento por no tenerla registrada sería peor que un alias provisional.
        // Sin número de producto —"en tu cuenta de Ahorros"— manda la principal.
        val instrumento = datos.last4
            ?.let { instrumentos.obtenerOCrearPorLast4(it, datos.tipoInstrumento) }
            ?: instrumentos.cuentaPrincipal(SmsParser.EMISOR)
            ?: return ResultadoSms.NoReconocido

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

        if (id != null && ubicar != null) {
            runCatching { ubicar?.invoke() }.getOrNull()?.let { lugar ->
                runCatching { movimientos.guardarUbicacion(id, lugar) }
            }
        }

        return if (id != null) {
            ResultadoSms.Registrado(
                movimientoId = id,
                instrumentoId = instrumento.id,
                datos = datos,
                alias = instrumento.alias,
                periodo = PeriodoDeCorte.de(
                    fechaHora = datos.fechaHora,
                    ancla = statements?.ultimo(instrumento.id),
                ),
            )
        } else {
            ResultadoSms.Duplicado
        }
    }
}
