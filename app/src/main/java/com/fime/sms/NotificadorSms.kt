package com.fime.sms

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.fime.MainActivity
import com.fime.R
import com.fime.data.db.entity.TipoMovimiento
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.ui.comoPesos

/**
 * Avisa al usuario de que un SMS del banco ya quedó registrado.
 *
 * Es solo confirmación: el movimiento ya está guardado cuando esto corre, así que
 * si el aviso falla —permiso denegado, canal silenciado— no se pierde nada. Por
 * eso [avisar] nunca propaga errores hacia el receptor de SMS.
 */
class NotificadorSms(private val context: Context) {

    /**
     * @param aviso a qué bolsillo o categoría pertenece el movimiento y cómo va
     *   ese bolsillo. Si viene, **eso** es el título: lo primero que se quiere
     *   saber de un gasto es de dónde se descuenta. Null cuando no se pudo
     *   resolver, y entonces queda el título genérico de antes.
     * @param soloTelefono true cuando el reloj ya mostró su propio aviso: la
     *   notificación se marca como local para que Wear OS no la duplique en la
     *   muñeca.
     */
    fun avisar(
        resultado: ResultadoSms.Registrado,
        aviso: AvisoMovimientoDto? = null,
        soloTelefono: Boolean = false,
    ) {
        val gestor = NotificationManagerCompat.from(context)
        crearCanal(gestor)

        val detalle = detalle(resultado)
        // El periodo va en la línea larga y no en el título: lo primero que se
        // quiere ver es cuánto y dónde, y el corte se lee al desplegar. En una
        // tarjeta es la diferencia entre pagarlo este mes o el otro.
        val conPeriodo = resultado.periodo
            ?.let { "$detalle\n${it.descripcion}" }
            ?: detalle

        val constructor = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(aviso?.let { "${it.emoji} ${it.destino}".trim() } ?: titulo(resultado.datos.tipo))
            .setContentText(detalle)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(listOfNotNull(conPeriodo, aviso?.let(::lineaDeBolsillo)).joinToString("\n"))
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setLocalOnly(soloTelefono)
            .setContentIntent(abrirLaApp())

        if (aviso != null) {
            constructor.setColor(aviso.color)
            // «Compra · Alimentación»: el tipo y, si el título es un bolsillo, la
            // categoría de la que viene.
            constructor.setSubText(
                if (aviso.esBolsillo) "${aviso.tipo} · ${aviso.categoria}" else aviso.tipo
            )
            val gastado = aviso.gastado
            val tope = aviso.tope
            if (gastado != null && tope != null && tope > 0.0) {
                val porcentaje = (gastado / tope * 100).toInt().coerceIn(0, 100)
                constructor.setProgress(100, porcentaje, false)
            }
        }
        val notificacion = constructor.build()

        try {
            // En Android 13+ sin POST_NOTIFICATIONS esto no muestra nada; no es error.
            gestor.notify(resultado.movimientoId.toInt(), notificacion)
        } catch (e: SecurityException) {
            // Algunos fabricantes lanzan en vez de ignorar. Un aviso perdido no
            // puede tumbar la recepción del SMS.
        }
    }

    /**
     * Avisa de un mensaje del banco que ningún patrón supo leer.
     *
     * Es la red de seguridad del parser. El banco cambia los textos sin avisar y
     * estrena formatos —el de código QR llevaba semanas llegando sin registrarse—,
     * y sin este aviso la única señal era un contador discreto en el panel que es
     * fácil no mirar: el movimiento simplemente no aparecía, y el hueco salía a la
     * luz al cuadrar el extracto un mes después.
     *
     * Lleva el monto aunque no se haya podido interpretar el mensaje: con eso el
     * usuario lo registra a mano en el momento, que es cuando todavía recuerda
     * qué fue.
     */
    fun avisarNoReconocido(cuerpo: String) {
        val gestor = NotificationManagerCompat.from(context)
        crearCanal(gestor)

        val monto = SmsParser.montoAproximado(cuerpo)
        val producto = SmsParser.productoAproximado(cuerpo)

        val titulo = when {
            monto != null && producto != null ->
                "Sin registrar: ${monto.comoPesos()} de *$producto"

            monto != null -> "Sin registrar: ${monto.comoPesos()}"
            else -> "Mensaje del banco sin registrar"
        }

        val detalle = SmsParser.resumen(cuerpo)

        val notificacion = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle(titulo)
            .setContentText(detalle)
            // El texto del banco no cabe en una línea y es justo lo que el
            // usuario necesita leer para saber qué fue.
            .setStyle(NotificationCompat.BigTextStyle().bigText(detalle))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(abrirLaApp())
            .build()

        try {
            // Id derivado del texto: si el mismo mensaje se reprocesa no se apila
            // dos veces, pero dos mensajes distintos sí se ven por separado.
            gestor.notify(cuerpo.hashCode(), notificacion)
        } catch (e: SecurityException) {
            // Igual que en `avisar`: un aviso perdido no puede tumbar la recepción.
        }
    }

    /** `Mercado: $ 388.000 de $ 800.000 · quedan $ 412.000`, o cuánto se pasó. */
    private fun lineaDeBolsillo(aviso: AvisoMovimientoDto): String? {
        val gastado = aviso.gastado ?: return null
        val tope = aviso.tope ?: return null
        val resto = tope - gastado
        val cierre = if (resto >= 0) "quedan ${resto.comoPesos()}" else "te pasaste ${(-resto).comoPesos()}"
        return "${aviso.destino}: ${gastado.comoPesos()} de ${tope.comoPesos()} · $cierre"
    }

    private fun titulo(tipo: TipoMovimiento): String = when (tipo) {
        TipoMovimiento.COMPRA -> "Compra registrada"
        TipoMovimiento.AVANCE -> "Avance registrado"
        TipoMovimiento.ABONO -> "Pago registrado"
        TipoMovimiento.CARGO -> "Cargo registrado"
        TipoMovimiento.TRANSFERENCIA_SALIDA -> "Transferencia registrada"
        TipoMovimiento.TRANSFERENCIA_ENTRADA -> "Ingreso registrado"
        TipoMovimiento.OTRO -> "Movimiento registrado"
    }

    /** Ej.: `$ 5.600 en NOVAVENTA · Visa *5678`. */
    private fun detalle(resultado: ResultadoSms.Registrado): String {
        val datos = resultado.datos
        val comercio = datos.contraparte.takeIf { it.isNotBlank() }
        return buildString {
            append(datos.valor.comoPesos())
            if (comercio != null) append(" en ").append(comercio)
            append(" · ").append(resultado.alias)
            // El alias provisional ya trae los dígitos ("Tarjeta *5678"); solo se
            // añaden cuando el usuario la renombró a algo como "Visa principal".
            // Sin dígitos —el banco dijo "tu cuenta de Ahorros"— no hay nada que añadir.
            val last4 = datos.last4
            if (last4 != null && !resultado.alias.contains(last4)) {
                append(" *").append(last4)
            }
        }
    }

    /**
     * Toque en la notificación: abre Fime. `CLEAR_TOP` reusa la actividad si ya
     * estaba abierta en vez de apilar otra copia.
     */
    private fun abrirLaApp(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        return PendingIntent.getActivity(
            context,
            0,
            intent,
            // IMMUTABLE es obligatorio desde Android 12.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Crear el canal es idempotente: repetirlo no reescribe lo que el usuario haya
     * cambiado (sonido, importancia), así que no hace falta memorizarlo.
     */
    private fun crearCanal(gestor: NotificationManagerCompat) {
        gestor.createNotificationChannel(
            NotificationChannel(
                CANAL,
                "Movimientos registrados",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Confirma cada transacción capturada desde los SMS del banco."
            }
        )
    }

    private companion object {
        const val CANAL = "movimientos_sms"
    }
}
