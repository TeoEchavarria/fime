package com.fime.ui.bolsillos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Periodicidad
import com.fime.data.repo.BolsilloRepository
import com.fime.data.repo.CategoriaRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.di.AppContainer
import com.fime.domain.bolsillos.CalculadoraBolsillos
import com.fime.domain.bolsillos.GastoDeBolsillo
import com.fime.domain.categorias.Categorizador
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.reloj.ServicioReloj
import com.fime.ui.PALETA
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class EstadoBolsillos(
    val gastos: List<GastoDeBolsillo> = emptyList(),
    val categorias: List<Categoria> = emptyList(),
    /** 0 = periodo vigente; 1 = el anterior, y así. */
    val atras: Int = 0,
    /** false mientras llega la primera lectura: distingue «cargando» de «sin bolsillos». */
    val cargado: Boolean = false,
) {
    val totalGastado: Double get() = gastos.sumOf { it.gastado }
    val totalTope: Double get() = gastos.sumOf { it.tope }
}

class BolsillosViewModel(
    private val bolsillosRepo: BolsilloRepository,
    private val categoriasRepo: CategoriaRepository,
    private val movimientosRepo: MovimientoRepository,
    private val reloj: ServicioReloj,
) : ViewModel() {

    private val atras = MutableStateFlow(0)

    private val _mensaje = MutableStateFlow<String?>(null)
    val mensaje: StateFlow<String?> = _mensaje

    val estado: StateFlow<EstadoBolsillos> = combine(
        bolsillosRepo.observarTodos(),
        categoriasRepo.observarTodas(),
        categoriasRepo.observarReglas(),
        movimientosRepo.observarTodos(),
        atras,
    ) { bolsillos, categorias, reglas, movimientos, desplazamiento ->
        EstadoBolsillos(
            gastos = CalculadoraBolsillos.calcular(
                bolsillos = bolsillos,
                categorias = categorias,
                movimientos = movimientos,
                categorizador = Categorizador(reglas, categorias.map { it.id }.toSet()),
                hoy = LocalDate.now(),
                atras = desplazamiento,
            ),
            categorias = categorias,
            atras = desplazamiento,
            cargado = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoBolsillos())

    /** Mueve el periodo que se mira. No se puede ir al futuro: no hay gastos que mostrar. */
    fun moverPeriodo(delta: Int) {
        atras.value = (atras.value - delta).coerceAtLeast(0)
    }

    fun periodoActual() {
        atras.value = 0
    }

    fun crear(
        nombre: String,
        tope: Double,
        periodicidad: Periodicidad,
        diaInicio: Int,
        colorIndex: Int,
        categoriaIds: Set<Long>,
        mostrarEnReloj: Boolean,
        mostrarEnTile: Boolean,
        emoji: String,
    ) {
        viewModelScope.launch {
            val creado = bolsillosRepo.crear(
                nombre, tope, periodicidad, diaInicio, colorIndex, categoriaIds, mostrarEnReloj, mostrarEnTile, emoji,
            )
            _mensaje.value = if (creado == null) {
                "No se pudo crear: revisa que el nombre no esté repetido y el tope sea mayor a cero."
            } else {
                "Bolsillo «${creado.nombre}» creado."
            }
        }
    }

    fun guardar(bolsillo: Bolsillo, categoriaIds: Set<Long>) {
        viewModelScope.launch { bolsillosRepo.guardar(bolsillo, categoriaIds) }
    }

    fun eliminar(bolsillo: Bolsillo) {
        viewModelScope.launch {
            bolsillosRepo.eliminar(bolsillo)
            _mensaje.value = "Bolsillo «${bolsillo.nombre}» eliminado. Sus categorías siguen ahí."
        }
    }

    /**
     * Manda un aviso de ejemplo al reloj, para comprobar que llega sin esperar a
     * que entre un SMS de verdad.
     */
    fun probarReloj() {
        viewModelScope.launch {
            val estadoActual = estado.value
            val ejemplo = estadoActual.gastos.firstOrNull()
            val aviso = AvisoMovimientoDto(
                movimientoId = -1,
                destino = ejemplo?.bolsillo?.nombre ?: "Prueba",
                emoji = ejemplo?.bolsillo?.emojiVisible ?: "",
                categoria = ejemplo?.porCategoria?.firstOrNull()?.first?.nombre ?: "Varios",
                esBolsillo = ejemplo != null,
                color = PALETA[(ejemplo?.bolsillo?.colorIndex ?: 0).mod(PALETA.size)].color.toArgb(),
                tipo = "Compra",
                valor = 25_000.0,
                comercio = "AVISO DE PRUEBA",
                producto = "Fime",
                gastado = ejemplo?.let { it.gastado + 25_000.0 },
                tope = ejemplo?.tope,
            )
            val entregado = withContext(Dispatchers.IO) {
                runCatching { reloj.enviarAlReloj(aviso) }.getOrDefault(false)
            }
            // Se republica el resumen de paso: es lo que el reloj consulta.
            withContext(Dispatchers.IO) { runCatching { reloj.publicarResumen() } }
            _mensaje.value = if (entregado) {
                "Aviso enviado al reloj."
            } else {
                "No hay un reloj al alcance con Fime instalada."
            }
        }
    }

    fun descartarMensaje() {
        _mensaje.value = null
    }

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                BolsillosViewModel(
                    bolsillosRepo = container.bolsillos,
                    categoriasRepo = container.categorias,
                    movimientosRepo = container.movimientos,
                    reloj = container.reloj,
                ) as T
        }
    }
}
