package com.fime.reloj

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.fime.protocolo.AvisoMovimientoDto
import java.util.Locale

/**
 * El aviso de un movimiento en la muñeca.
 *
 * Lo más grande es **a qué pertenece**: el bolsillo, o la categoría si no hay
 * bolsillo. En un reloj el título es lo que se lee de reojo, así que va ahí y en
 * mayúsculas; el monto y el comercio son el contexto.
 */
object NotificadorReloj {

    private const val CANAL = "movimientos"

    fun avisar(contexto: Context, aviso: AvisoMovimientoDto) {
        val gestor = NotificationManagerCompat.from(contexto)
        gestor.createNotificationChannel(
            NotificationChannel(CANAL, "Movimientos", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Cada movimiento que Fime registra, con su bolsillo."
                enableVibration(true)
            }
        )

        // Sin permiso no se muestra nada; no es un error, solo hay que pedirlo al
        // abrir la app del reloj.
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(contexto, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val linea = buildString {
            append(aviso.valor.comoPesos())
            if (aviso.comercio.isNotBlank()) append(" · ").append(aviso.comercio)
        }
        val contextoDelBolsillo = bolsillo(aviso)

        val abrir = PendingIntent.getActivity(
            contexto,
            0,
            Intent(contexto, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val constructor = NotificationCompat.Builder(contexto, CANAL)
            .setSmallIcon(R.drawable.ic_notificacion)
            .setContentTitle("${aviso.emoji} ${aviso.destino.uppercase(Locale.getDefault())}".trim())
            .setContentText(linea)
            .setSubText(if (aviso.esBolsillo) "${aviso.tipo} · ${aviso.categoria}" else aviso.tipo)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(listOfNotNull(linea, aviso.producto.takeIf { it.isNotBlank() }, contextoDelBolsillo)
                        .joinToString("\n"))
            )
            .setColor(aviso.color)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(abrir)

        val gastado = aviso.gastado
        val tope = aviso.tope
        if (gastado != null && tope != null && tope > 0.0) {
            constructor.setProgress(100, (gastado / tope * 100).toInt().coerceIn(0, 100), false)
        }

        try {
            gestor.notify(aviso.movimientoId.toInt(), constructor.build())
        } catch (e: SecurityException) {
            // Algunos fabricantes lanzan en vez de ignorar; un aviso perdido no es grave.
        }
    }

    /** `Quedan $ 412.000 de $ 800.000`, o cuánto se pasó. */
    private fun bolsillo(aviso: AvisoMovimientoDto): String? {
        val gastado = aviso.gastado ?: return null
        val tope = aviso.tope ?: return null
        val resto = tope - gastado
        return if (resto >= 0) {
            "Quedan ${resto.comoPesos()} de ${tope.comoPesos()}"
        } else {
            "Te pasaste ${(-resto).comoPesos()} del tope de ${tope.comoPesos()}"
        }
    }
}
