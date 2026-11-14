package com.fime.reloj

import android.util.Log
import com.fime.data.db.dao.BolsilloDao
import com.fime.data.db.dao.CategoriaDao
import com.fime.data.db.dao.MovimientoDao
import com.fime.data.repo.InstrumentoRepository
import com.fime.domain.bolsillos.ConstructorDeResumen
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.protocolo.ResumenDto
import com.fime.ui.PALETA
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Lo que Fime le cuenta al reloj: el resumen de bolsillos y el aviso de cada
 * movimiento.
 *
 * Lee los datos en el momento y los empaqueta con [ConstructorDeResumen]; el
 * transporte es de [PuenteReloj].
 */
class ServicioReloj(
    private val puente: PuenteReloj,
    private val movimientos: MovimientoDao,
    private val categorias: CategoriaDao,
    private val bolsillos: BolsilloDao,
    private val instrumentos: InstrumentoRepository,
) {

    suspend fun resumenActual(): ResumenDto = ConstructorDeResumen.resumen(
        bolsillos = bolsillos.todos(),
        categorias = categorias.todas(),
        reglas = categorias.reglas(),
        movimientos = movimientos.todos(),
        hoy = LocalDate.now(),
        ahora = System.currentTimeMillis(),
        colorArgb = ::colorArgb,
    )

    suspend fun publicarResumen(): Boolean = puente.publicarResumen(resumenActual())

    /**
     * El aviso de un movimiento ya guardado, tal como lo ve el reloj y como lo
     * muestra el teléfono: a qué bolsillo o categoría pertenece y cómo va ese
     * bolsillo. Null si el movimiento ya no existe.
     */
    suspend fun avisoDe(movimientoId: Long, producto: String? = null): AvisoMovimientoDto? {
        val movimiento = movimientos.porId(movimientoId) ?: return null
        val nombreProducto = producto
            ?: instrumentos.porId(movimiento.instrumentoId)?.alias
            ?: ""
        return ConstructorDeResumen.aviso(
            movimiento = movimiento,
            producto = nombreProducto,
            bolsillos = bolsillos.todos(),
            categorias = categorias.todas(),
            reglas = categorias.reglas(),
            movimientos = movimientos.todos(),
            hoy = LocalDate.now(),
            colorArgb = ::colorArgb,
        )
    }

    /** @return true si algún reloj recibió el aviso. */
    suspend fun enviarAlReloj(aviso: AvisoMovimientoDto): Boolean = puente.enviarAviso(aviso)

    /**
     * Mantiene el reloj al día mientras la app esté viva: cada vez que cambian
     * los movimientos, las categorías o los bolsillos, republica el resumen.
     *
     * Se espera un instante antes de publicar porque una importación escribe
     * cientos de filas seguidas y cada una dispararía una publicación. Y no se
     * publica si el contenido es igual al último: sin eso, abrir la app
     * despertaría el Bluetooth a cada rato para decirle al reloj lo que ya sabe.
     */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    fun mantenerSincronizado(alcance: CoroutineScope) {
        alcance.launch {
            combine(
                movimientos.observarTodos(),
                categorias.observarTodas(),
                categorias.observarReglas(),
                bolsillos.observarTodos(),
            ) { _, _, _, _ -> Unit }
                .debounce(ESPERA_MS)
                .map {
                    // Sin la marca de tiempo, que cambia siempre: lo que se
                    // compara es lo que el reloj mostraría.
                    resumenActual().copy(generadoEn = 0L)
                }
                .distinctUntilChanged()
                .collect { sinMarca ->
                    if (!puente.publicarResumen(sinMarca.copy(generadoEn = System.currentTimeMillis()))) {
                        Log.d(TAG, "Resumen no entregado; se reintentará con el próximo cambio")
                    }
                }
        }
    }

    private fun colorArgb(indice: Int): Int = PALETA[indice.mod(PALETA.size)].color.toArgb()

    private companion object {
        const val TAG = "FimeReloj"
        const val ESPERA_MS = 1_500L
    }
}
