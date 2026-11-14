package com.fime.reloj

import android.content.Context
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.degrees
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Arc
import androidx.wear.protolayout.LayoutElementBuilders.ArcLine
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.TileService
import com.fime.protocolo.BolsilloDto
import com.fime.protocolo.ResumenDto
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Los tiles de Fime: el widget del reloj, **uno por bolsillo, a pantalla completa**.
 *
 * Un tile no se puede deslizar por dentro, así que «pasar de un bolsillo a otro»
 * son dos tiles vecinos del carrusel: [TileBolsillo1] y [TileBolsillo2]. Cada
 * uno dibuja lo mismo que el detalle de la app —el arco grande, el monto y lo
 * que queda— para que se lea igual en los dos sitios.
 *
 * Muestran los bolsillos que el usuario destacó en el teléfono (máximo dos); si no
 * destacó ninguno, los dos primeros del reloj. Siempre es el periodo vigente: para
 * mirar meses anteriores está la app, a la que lleva tocar el tile.
 */
abstract class TileDeBolsillo(private val posicion: Int) : TileService() {

    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onTileRequest(peticion: RequestBuilders.TileRequest): ListenableFuture<Tile> =
        CallbackToFutureAdapter.getFuture { completador ->
            alcance.launch {
                val resumen = runCatching { RepositorioReloj(applicationContext).ultimoResumen() }.getOrNull()
                completador.set(
                    Tile.Builder()
                        .setResourcesVersion(VERSION_RECURSOS)
                        .setFreshnessIntervalMillis(FRESCURA_MS)
                        .setTileTimeline(
                            Timeline.fromLayoutElement(
                                disenar(applicationContext, resumen, elegir(resumen).getOrNull(posicion))
                            )
                        )
                        .build()
                )
            }
            "tile de bolsillo $posicion"
        }

    override fun onTileResourcesRequest(
        peticion: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { completador ->
            completador.set(ResourceBuilders.Resources.Builder().setVersion(VERSION_RECURSOS).build())
            "recursos del tile"
        }

    companion object {
        private const val VERSION_RECURSOS = "1"

        /** Respaldo: aunque nadie avise, el tile se vuelve a pedir cada cuarto de hora. */
        private const val FRESCURA_MS = 15 * 60 * 1000L

        private val ROJO = 0xFFFF6B6B.toInt()
        private const val BLANCO = 0xFFFFFFFF.toInt()
        private const val GRIS = 0xCCFFFFFF.toInt()

        /** Pide al sistema que vuelva a dibujar los dos tiles; se llama al llegar datos nuevos. */
        fun refrescar(contexto: Context) {
            getUpdater(contexto).requestUpdate(TileBolsillo1::class.java)
            getUpdater(contexto).requestUpdate(TileBolsillo2::class.java)
        }

        /** Los bolsillos de los tiles: los destacados, y si no hay, los dos primeros. */
        internal fun elegir(resumen: ResumenDto?): List<BolsilloDto> {
            val todos = resumen?.bolsillos.orEmpty()
            return todos.filter { it.enTile }.take(2).ifEmpty { todos.take(2) }
        }

        private fun disenar(
            contexto: Context,
            resumen: ResumenDto?,
            bolsillo: BolsilloDto?,
        ): LayoutElementBuilders.LayoutElement {
            val abrirApp = Clickable.Builder()
                .setId("abrir")
                .setOnClick(
                    ActionBuilders.LaunchAction.Builder()
                        .setAndroidActivity(
                            ActionBuilders.AndroidActivity.Builder()
                                .setPackageName(contexto.packageName)
                                .setClassName(MainActivity::class.java.name)
                                .build()
                        )
                        .build()
                )
                .build()

            if (bolsillo == null) {
                return Box.Builder()
                    .setWidth(expand())
                    .setHeight(expand())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .setModifiers(Modifiers.Builder().setClickable(abrirApp).build())
                    .addContent(
                        mensaje(
                            if (resumen == null) "Abre Fime en el teléfono para sincronizar"
                            else "Destaca otro bolsillo en Fime para verlo aquí"
                        )
                    )
                    .build()
            }

            val periodo = bolsillo.periodos.firstOrNull()
            val gastado = periodo?.gastado ?: 0.0
            val fraccion = if (bolsillo.tope > 0) gastado / bolsillo.tope else if (gastado > 0) 1.0 else 0.0
            val restante = bolsillo.tope - gastado
            val color = if (fraccion > 1.0) ROJO else bolsillo.color

            // 270° que se abren por abajo, como el detalle de la app: del 7:30 al 4:30.
            // El ancla de protolayout cuenta desde las 12, en sentido horario: 225°.
            val avance = (fraccion.coerceIn(0.0, 1.0) * 270).toFloat().coerceAtLeast(2f)

            return Box.Builder()
                .setWidth(expand())
                .setHeight(expand())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .setModifiers(
                    Modifiers.Builder()
                        .setClickable(abrirApp)
                        // El fondo tiñe el tile del color del bolsillo, muy oscuro.
                        .setBackground(
                            Background.Builder()
                                .setColor(argb(tinte(color)))
                                .build()
                        )
                        .build()
                )
                .addContent(arco(270f, color and 0x00FFFFFF or 0x52000000.toInt()))
                .addContent(arco(avance, color))
                .addContent(
                    Column.Builder()
                        .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                        .addContent(texto("${bolsillo.emoji} ${bolsillo.nombre}", 15f, BLANCO, negrita = true))
                        .addContent(texto(periodo?.etiqueta.orEmpty(), 12f, GRIS))
                        .addContent(Spacer.Builder().setHeight(dp(4f)).build())
                        .addContent(texto(gastado.comoPesos(), 27f, BLANCO, negrita = true))
                        .addContent(texto("de ${bolsillo.tope.comoPesos()}", 12f, GRIS))
                        .addContent(Spacer.Builder().setHeight(dp(4f)).build())
                        .addContent(
                            texto(
                                if (restante >= 0) "quedan ${restante.comoPesosCortos()}"
                                else "te pasaste ${(-restante).comoPesosCortos()}",
                                14f, color, negrita = true,
                            )
                        )
                        .build()
                )
                .build()
        }

        /** El color del bolsillo al 14 % sobre negro: el degradado de la app, en plano. */
        private fun tinte(color: Int): Int {
            fun canal(c: Int) = ((c and 0xFF) * 0.14f).toInt()
            return (0xFF shl 24) or (canal(color shr 16) shl 16) or (canal(color shr 8) shl 8) or canal(color)
        }

        private fun arco(grados: Float, color: Int): Arc =
            Arc.Builder()
                .setAnchorAngle(degrees(225f))
                .setAnchorType(LayoutElementBuilders.ARC_ANCHOR_START)
                .addContent(
                    ArcLine.Builder()
                        .setLength(degrees(grados))
                        .setThickness(dp(15f))
                        .setColor(argb(color))
                        .build()
                )
                .build()

        private fun texto(valor: String, tamano: Float, color: Int, negrita: Boolean = false): Text =
            Text.Builder()
                .setText(valor)
                .setMaxLines(1)
                .setFontStyle(
                    FontStyle.Builder()
                        .setSize(sp(tamano))
                        .setColor(argb(color))
                        .setWeight(
                            if (negrita) LayoutElementBuilders.FONT_WEIGHT_BOLD
                            else LayoutElementBuilders.FONT_WEIGHT_NORMAL
                        )
                        .build()
                )
                .build()

        private fun mensaje(valor: String): LayoutElementBuilders.LayoutElement =
            Text.Builder()
                .setText(valor)
                .setMaxLines(3)
                .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
                .setFontStyle(FontStyle.Builder().setSize(sp(14f)).setColor(argb(GRIS)).build())
                .build()
    }
}

/** El primer bolsillo destacado, a pantalla completa. */
class TileBolsillo1 : TileDeBolsillo(0)

/** El segundo, en el tile vecino: se llega deslizando. */
class TileBolsillo2 : TileDeBolsillo(1)
