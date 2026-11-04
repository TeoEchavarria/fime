package com.fime.ui.organizar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.repo.BolsilloRepository
import com.fime.data.repo.CategoriaRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.di.AppContainer
import com.fime.domain.categorias.OrigenCategoria
import com.fime.domain.organizar.MovimientoPorOrganizar
import com.fime.domain.organizar.Organizador
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth

data class EstadoOrganizar(
    /** null = todo el historial. */
    val mes: YearMonth? = YearMonth.now(),
    val soloPendientes: Boolean = true,
    val unoPorUno: Boolean = false,
    val items: List<MovimientoPorOrganizar> = emptyList(),
    /** Cuántos faltan por organizar en el periodo que se mira, y cuánta plata es. */
    val pendientes: Int = 0,
    val totalPendiente: Double = 0.0,
    val organizados: Int = 0,
    /** De los pendientes, los que la app ya reconoció sola y solo falta confirmar. */
    val porConfirmar: Int = 0,
    /** El siguiente por decidir en el modo uno por uno; null cuando no queda ninguno. */
    val siguiente: MovimientoPorOrganizar? = null,
    /** Posición del [siguiente] dentro de lo que se está recorriendo, para «3 de 40». */
    val posicion: Int = 0,
    val categorias: List<Categoria> = emptyList(),
    val bolsillos: List<Bolsillo> = emptyList(),
    val cargado: Boolean = false,
    /** Cuántos movimientos tienen guardado dónde se hicieron. */
    val conUbicacion: Int = 0,
)

class OrganizarViewModel(
    private val categoriasRepo: CategoriaRepository,
    private val movimientosRepo: MovimientoRepository,
    private val bolsillosRepo: BolsilloRepository,
) : ViewModel() {

    private data class Filtros(
        val mes: YearMonth?,
        val soloPendientes: Boolean,
        val unoPorUno: Boolean,
        val saltados: Set<Long>,
    )

    private val mes = MutableStateFlow<YearMonth?>(YearMonth.now())
    private val soloPendientes = MutableStateFlow(true)
    private val unoPorUno = MutableStateFlow(false)
    private val saltados = MutableStateFlow<Set<Long>>(emptySet())

    private val _mensaje = MutableStateFlow<String?>(null)
    val mensaje: StateFlow<String?> = _mensaje

    private data class Datos(
        val movimientos: List<com.fime.data.db.entity.Movimiento>,
        val categorias: List<Categoria>,
        val reglas: List<com.fime.data.db.entity.ReglaCategoria>,
        val bolsillos: List<Bolsillo>,
    )

    private val datos = combine(
        movimientosRepo.observarTodos(),
        categoriasRepo.observarTodas(),
        categoriasRepo.observarReglas(),
        bolsillosRepo.observarTodos(),
    ) { m, c, r, b -> Datos(m, c, r, b) }

    private val filtros = combine(mes, soloPendientes, unoPorUno, saltados) { m, s, u, sa ->
        Filtros(m, s, u, sa)
    }

    val estado: StateFlow<EstadoOrganizar> = combine(datos, filtros) { d, f ->
        // Se calcula todo el periodo y luego se corta: así los contadores no
        // cambian cuando el usuario alterna entre «por organizar» y «todos».
        val delPeriodo = Organizador.lista(
            d.movimientos, d.categorias, d.reglas, d.bolsillos, f.mes, soloPendientes = false,
        )
        val pendientes = delPeriodo.filter { !it.organizado }
        val recorrido = pendientes.filter { it.movimiento.id !in f.saltados }
        EstadoOrganizar(
            mes = f.mes,
            soloPendientes = f.soloPendientes,
            unoPorUno = f.unoPorUno,
            items = if (f.soloPendientes) pendientes else delPeriodo,
            pendientes = pendientes.size,
            totalPendiente = pendientes.sumOf { it.movimiento.valor },
            organizados = delPeriodo.size - pendientes.size,
            porConfirmar = pendientes.count {
                it.origen == OrigenCategoria.REGLA || it.origen == OrigenCategoria.AUTOMATICA
            },
            siguiente = recorrido.firstOrNull(),
            posicion = (pendientes.size - recorrido.size) + 1,
            categorias = d.categorias,
            bolsillos = d.bolsillos,
            cargado = true,
            conUbicacion = d.movimientos.count { it.tieneUbicacion },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoOrganizar())

    fun moverMes(delta: Int) {
        val actual = mes.value ?: return
        val nuevo = actual.plusMonths(delta.toLong())
        // No se navega al futuro: no hay movimientos que organizar.
        if (nuevo <= YearMonth.now()) mes.value = nuevo
        saltados.value = emptySet()
    }

    fun mesActual() {
        mes.value = YearMonth.now()
        saltados.value = emptySet()
    }

    fun todoElHistorial(activo: Boolean) {
        mes.value = if (activo) null else YearMonth.now()
        saltados.value = emptySet()
    }

    fun soloPendientes(activo: Boolean) {
        soloPendientes.value = activo
    }

    fun unoPorUno(activo: Boolean) {
        unoPorUno.value = activo
        saltados.value = emptySet()
    }

    fun saltar(movimientoId: Long) {
        saltados.value = saltados.value + movimientoId
    }

    /**
     * Fija la categoría de un gasto.
     *
     * @param recordarComercio aplica la decisión a todo lo de ese comercio. Solo
     *   debe usarse en compras: una transferencia a Nequi puede ser el bus o el
     *   almuerzo, y se decide una por una.
     */
    fun asignar(movimientoId: Long, comercio: String, categoriaId: Long, recordarComercio: Boolean) {
        viewModelScope.launch {
            if (recordarComercio) {
                categoriasRepo.asignarACompra(movimientoId, comercio, categoriaId)
            } else {
                categoriasRepo.asignarSoloAEstaCompra(movimientoId, categoriaId)
            }
        }
    }

    /** Confirma de una vez lo que la app ya había reconocido sola en el periodo. */
    fun confirmarReconocidas() {
        val reconocidas = estado.value.items
            .filter { !it.organizado && (it.origen == OrigenCategoria.REGLA || it.origen == OrigenCategoria.AUTOMATICA) }
            .mapNotNull { item -> item.categoria?.let { item.movimiento.id to it.id } }
            .toMap()
        if (reconocidas.isEmpty()) return
        viewModelScope.launch {
            categoriasRepo.confirmar(reconocidas)
            _mensaje.value = "${reconocidas.size} confirmados."
        }
    }

    /** Olvida todas las ubicaciones guardadas. Los gastos y sus categorías no cambian. */
    fun borrarUbicaciones() {
        viewModelScope.launch {
            movimientosRepo.borrarUbicaciones()
            _mensaje.value = "Ubicaciones borradas."
        }
    }

    /** Lee la ubicación ahora, sin guardarla, para comprobar que funciona y con qué precisión. */
    fun probarUbicacion(contexto: android.content.Context) {
        viewModelScope.launch {
            val lugar = com.fime.ubicacion.LocalizadorDeGasto.capturar(contexto, esperaMs = 8_000L)
            _mensaje.value = if (lugar != null) {
                "Ubicación leída con precisión de ±${lugar.precisionMetros.toInt()} m."
            } else {
                "No se pudo leer la ubicación: revisa el permiso, el GPS y que estés al aire libre."
            }
        }
    }

    fun crearCategoria(nombre: String, colorIndex: Int) {
        viewModelScope.launch { categoriasRepo.crear(nombre, colorIndex) }
    }

    fun descartarMensaje() {
        _mensaje.value = null
    }

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                OrganizarViewModel(
                    categoriasRepo = container.categorias,
                    movimientosRepo = container.movimientos,
                    bolsillosRepo = container.bolsillos,
                ) as T
        }
    }
}
