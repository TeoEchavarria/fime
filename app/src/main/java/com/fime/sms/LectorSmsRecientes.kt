package com.fime.sms

import android.content.Context
import android.provider.Telephony

/** Un SMS tal como está en la bandeja del teléfono. */
data class SmsCrudo(
    val remitente: String,
    val cuerpo: String,
    val recibidoEn: Long,
)

/**
 * Relee la bandeja de SMS del teléfono para recuperar lo que no se procesó.
 *
 * Hace falta porque el receptor en vivo se pierde mensajes por razones que no
 * dependen de la app: el teléfono estaba apagado, la app recién instalada, el
 * permiso concedido después, o —lo más común— un formato que el parser todavía
 * no cubría y que ya sí. Sin esta relectura, el único arreglo era esperar al
 * extracto de fin de mes.
 *
 * La ventana es acotada a propósito. Releer el histórico completo tardaría, y todo
 * lo viejo ya debería venir del extracto, que es la fuente certificada; el SMS
 * solo cubre el hueco entre el último corte y hoy. Se dejan 45 días para que ese
 * hueco quepa entero aunque el último extracto sea de hace más de un mes.
 */
object LectorSmsRecientes {

    const val DIAS_POR_DEFECTO = 45

    private const val UN_DIA_MS = 24L * 60 * 60 * 1000

    /**
     * @return los mensajes recibidos en los últimos [dias], del más nuevo al más
     *   viejo. Vacío si falta el permiso de lectura, sin lanzar: quedarse sin
     *   releer no puede tumbar la pantalla.
     */
    fun leer(
        context: Context,
        dias: Int = DIAS_POR_DEFECTO,
        ahora: Long = System.currentTimeMillis(),
    ): List<SmsCrudo> {
        val desde = ahora - dias * UN_DIA_MS

        return runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(desde.toString()),
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                val iRemitente = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val iCuerpo = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val iFecha = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)

                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            SmsCrudo(
                                remitente = cursor.getString(iRemitente).orEmpty(),
                                cuerpo = cursor.getString(iCuerpo).orEmpty(),
                                recibidoEn = cursor.getLong(iFecha),
                            )
                        )
                    }
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }
}
