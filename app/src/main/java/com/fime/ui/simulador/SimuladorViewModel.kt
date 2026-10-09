package com.fime.ui.simulador

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.di.AppContainer
import com.fime.domain.simulador.ConstructorPortafolio
import com.fime.domain.simulador.Meta
import com.fime.domain.simulador.PlanDePago
import com.fime.domain.simulador.PlanesDePago
import com.fime.domain.simulador.Proyeccion
import com.fime.domain.simulador.ResultadoPlan
import com.fime.domain.simulador.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** Con qué criterio se arma el plan propio. */
enum class TipoDeMeta(val etiqueta: String) {
    MESES("Por meses"),
    INTERESES("Por intereses"),
    LIBRE("Lo que te queda"),
}

/** Una deuda a la que va primero lo que se gira de más, con el producto del que es. */
data class DeudaAtacada(val descripcion: String, val producto: String)

data class EstadoSimulador(
    val snapshot: Snapshot = Snapshot(),
    /** Pagar solo lo exigido: la referencia de todo plan. */
    val referencia: Proyeccion? = null,
    val deudaTotal: Double = 0.0,
    /** Salir en 1, 2 y 3 años, armados sin que el usuario pregunte. */
    val sugeridos: List<PlanDePago> = emptyList(),
    /** Las primeras deudas que recibirían un abono, en orden. */
    val ataque: List<DeudaAtacada> = emptyList(),

    // Plan propio
    val tipo: TipoDeMeta = TipoDeMeta.MESES,
    val meses: Int? = null,
    val topeInteres: Double? = null,
    val ingreso: Double? = null,
    val porcentajeLibre: Int = PreferenciasPlan.PORCENTAJE_POR_DEFECTO,
    val resultado: ResultadoPlan? = null,

    val faltaLaTasa: Boolean = false,
) {
    val hayDeudas: Boolean get() = snapshot.obligaciones.isNotEmpty() || snapshot.creditos.isNotEmpty()
}

/**
 * Arma planes de pago sobre lo que ya se debe.
 *
 * Antes la pantalla eran cuatro simuladores y una tabla mes a mes que había que
 * leer de corrido. Ahora el usuario dice qué quiere —salir en tantos meses, no
 * pasar de tantos intereses, que le quede libre tal parte del sueldo— y recibe
 * **una cifra mensual** con lo que gana con ella.
 */
class SimuladorViewModel(
    private val instrumentos: InstrumentoRepository,
    private val movimientos: MovimientoRepository,
    private val statements: StatementRepository,
    private val preferencias: PreferenciasPlan? = null,
) : ViewModel() {

    private data class Entradas(
        val tipo: TipoDeMeta = TipoDeMeta.MESES,
        val meses: Int? = null,
        val topeInteres: Double? = null,
        val ingreso: Double? = null,
        val porcentajeLibre: Int = PreferenciasPlan.PORCENTAJE_POR_DEFECTO,
    )

    private val entradas = MutableStateFlow(
        Entradas(
            ingreso = preferencias?.ingreso,
            porcentajeLibre = preferencias?.porcentajeLibre
                ?: PreferenciasPlan.PORCENTAJE_POR_DEFECTO,
        )
    )

    /** Lo que solo cambia cuando cambian los datos, no al teclear. */
    private data class Base(
        val snapshot: Snapshot,
        val referencia: Proyeccion,
        val deudaTotal: Double,
        val sugeridos: List<PlanDePago>,
        val ataque: List<DeudaAtacada>,
        val faltaLaTasa: Boolean,
    )

    private val base = combine(
        instrumentos.observarActivos(),
        movimientos.observarTodos(),
        statements.observarUltimos(),
    ) { productos, movs, extractos ->
        val portafolio = ConstructorPortafolio.construir(
            productos = productos,
            movimientos = movs,
            extractos = extractos,
        )
        val snapshot = portafolio.snapshot
        val nombres = productos.associate { it.id to it.alias }

        Base(
            snapshot = snapshot,
            referencia = portafolio.base,
            deudaTotal = portafolio.deudaTotal,
            sugeridos = PlanesDePago.sugeridos(snapshot),
            ataque = PlanesDePago.ordenDeAtaque(snapshot)
                .take(3)
                .map { DeudaAtacada(it.descripcion, nombres[it.instrumentoId].orEmpty()) },
            faltaLaTasa = tasaVigente(productos) <= 0.0 && snapshot.obligaciones.isNotEmpty(),
        )
    }.flowOn(Dispatchers.Default)

    val estado: StateFlow<EstadoSimulador> = combine(base, entradas) { b, e ->
        EstadoSimulador(
            snapshot = b.snapshot,
            referencia = b.referencia,
            deudaTotal = b.deudaTotal,
            sugeridos = b.sugeridos,
            ataque = b.ataque,
            tipo = e.tipo,
            meses = e.meses,
            topeInteres = e.topeInteres,
            ingreso = e.ingreso,
            porcentajeLibre = e.porcentajeLibre,
            resultado = meta(e)?.let { PlanesDePago.armar(b.snapshot, it) },
            faltaLaTasa = b.faltaLaTasa,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoSimulador())

    /** La meta que pidió el usuario, o null si todavía no escribió lo que hace falta. */
    private fun meta(e: Entradas): Meta? = when (e.tipo) {
        TipoDeMeta.MESES -> e.meses?.takeIf { it > 0 }?.let { Meta.SalirEn(it) }
        TipoDeMeta.INTERESES -> e.topeInteres?.takeIf { it > 0 }?.let { Meta.InteresMaximo(it) }
        TipoDeMeta.LIBRE -> e.ingreso?.takeIf { it > 0 }
            ?.let { Meta.DejarLibre(it, e.porcentajeLibre / 100.0) }
    }

    private fun tasaVigente(productos: List<Instrumento>): Double =
        productos.firstOrNull { it.tipo == TipoInstrumento.TARJETA_CREDITO && it.tasaMensual != null }
            ?.tasaMensual ?: 0.0

    fun cambiarTipo(t: TipoDeMeta) { entradas.value = entradas.value.copy(tipo = t) }

    fun cambiarMeses(n: Int?) {
        entradas.value = entradas.value.copy(meses = n?.coerceIn(1, MAX_MESES))
    }

    fun cambiarTopeInteres(v: Double?) { entradas.value = entradas.value.copy(topeInteres = v) }

    fun cambiarIngreso(v: Double?) {
        entradas.value = entradas.value.copy(ingreso = v)
        preferencias?.ingreso = v
    }

    fun cambiarPorcentajeLibre(p: Int) {
        val acotado = p.coerceIn(0, 95)
        entradas.value = entradas.value.copy(porcentajeLibre = acotado)
        preferencias?.porcentajeLibre = acotado
    }

    /** Abre un plan sugerido en el armador, para verlo con todo su detalle. */
    fun elegirSugerido(plan: PlanDePago) {
        val meta = plan.meta as? Meta.SalirEn ?: return
        entradas.value = entradas.value.copy(tipo = TipoDeMeta.MESES, meses = meta.meses)
    }

    companion object {
        /** Más de 30 años no es un plan. */
        private const val MAX_MESES = 360

        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SimuladorViewModel(
                    instrumentos = container.instrumentos,
                    movimientos = container.movimientos,
                    statements = container.statements,
                    preferencias = container.preferenciasPlan,
                ) as T
        }
    }
}
