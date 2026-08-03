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
import com.fime.domain.simulador.DesglosePago
import com.fime.domain.simulador.Estrategia
import com.fime.domain.simulador.ModoAbono
import com.fime.domain.simulador.Obligacion
import com.fime.domain.simulador.Proyeccion
import com.fime.domain.simulador.ResultadoSimulacion
import com.fime.domain.simulador.SimuladorAbono
import com.fime.domain.simulador.SimuladorAnadir
import com.fime.domain.simulador.SimuladorRediferir
import com.fime.domain.simulador.SimuladorSostener
import com.fime.domain.simulador.Snapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Cuál de los simuladores está abierto. */
enum class Simulador(val etiqueta: String) {
    ANADIR("Si compro"),
    ABONAR("Si abono"),
    SOSTENER("Si pago fijo"),
    REDIFERIR("Si redifiero"),
}

data class EstadoSimulador(
    val snapshot: Snapshot = Snapshot(),
    val proyeccionBase: Proyeccion? = null,
    /** De qué producto sale cada peso de la cuota del próximo mes. */
    val desglose: DesglosePago = DesglosePago.VACIO,
    val simuladorActivo: Simulador = Simulador.ANADIR,
    val resultado: ResultadoSimulacion? = null,

    // Entradas del usuario
    val monto: Double = 0.0,
    val cuotas: Int = 12,
    val estrategia: Estrategia = Estrategia.AHORRO_OPTIMO,
    val modo: ModoAbono = ModoAbono.REDUCIR_PLAZO,
    val obligacionElegida: Long? = null,
    val nuevoPlazo: Int = 24,

    val tasaVigente: Double = 0.0,
    val ingresoBase: Double? = null,
    val faltaLaTasa: Boolean = false,
) {
    val obligaciones: List<Obligacion> get() = snapshot.obligaciones
    val hayDeudas: Boolean get() = snapshot.obligaciones.isNotEmpty() || snapshot.creditos.isNotEmpty()
}

/**
 * Construye el snapshot del portafolio y corre los simuladores sobre él.
 *
 * El snapshot es inmutable: cada simulación es una función pura que devuelve una
 * proyección nueva, así que nunca toca los datos reales.
 */
class SimuladorViewModel(
    private val instrumentos: InstrumentoRepository,
    private val movimientos: MovimientoRepository,
    private val statements: StatementRepository,
) : ViewModel() {

    private val entradas = MutableStateFlow(EntradasUsuario())

    private data class EntradasUsuario(
        val simulador: Simulador = Simulador.ANADIR,
        val monto: Double = 0.0,
        val cuotas: Int = 12,
        val estrategia: Estrategia = Estrategia.AHORRO_OPTIMO,
        val modo: ModoAbono = ModoAbono.REDUCIR_PLAZO,
        val obligacion: Long? = null,
        val nuevoPlazo: Int = 24,
        val ingreso: Double? = null,
    )

    val estado: StateFlow<EstadoSimulador> = combine(
        instrumentos.observarActivos(),
        movimientos.observarTodos(),
        statements.observarUltimos(),
        entradas,
    ) { productos, movs, extractos, e ->
        val portafolio = ConstructorPortafolio.construir(
            productos = productos,
            movimientos = movs,
            extractos = extractos,
            ingreso = e.ingreso,
        )
        val snapshot = portafolio.snapshot

        EstadoSimulador(
            snapshot = snapshot,
            proyeccionBase = portafolio.base,
            desglose = portafolio.desglose,
            simuladorActivo = e.simulador,
            resultado = ejecutar(snapshot, e),
            monto = e.monto,
            cuotas = e.cuotas,
            estrategia = e.estrategia,
            modo = e.modo,
            obligacionElegida = e.obligacion ?: snapshot.obligaciones.firstOrNull()?.id,
            nuevoPlazo = e.nuevoPlazo,
            tasaVigente = tasaVigente(productos),
            ingresoBase = e.ingreso,
            faltaLaTasa = tasaVigente(productos) <= 0.0 && snapshot.obligaciones.isNotEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoSimulador())


    private fun tasaVigente(productos: List<Instrumento>): Double =
        productos.firstOrNull { it.tipo == TipoInstrumento.TARJETA_CREDITO && it.tasaMensual != null }
            ?.tasaMensual ?: 0.0

    private fun ejecutar(snapshot: Snapshot, e: EntradasUsuario): ResultadoSimulacion? {
        if (e.monto <= 0 && e.simulador != Simulador.REDIFERIR) return null

        val tasa = snapshot.obligaciones.firstOrNull()?.tasaMensual ?: 0.0

        return when (e.simulador) {
            Simulador.ANADIR -> SimuladorAnadir.simular(snapshot, e.monto, e.cuotas, tasa)
            Simulador.ABONAR -> SimuladorAbono.simular(snapshot, e.monto, e.estrategia, e.modo)
            Simulador.SOSTENER -> SimuladorSostener.simular(snapshot, e.monto)
            Simulador.REDIFERIR -> {
                val id = e.obligacion ?: snapshot.obligaciones.firstOrNull()?.id ?: return null
                SimuladorRediferir.simular(snapshot, id, e.nuevoPlazo, tasa)
            }
        }
    }

    fun cambiarSimulador(s: Simulador) { entradas.value = entradas.value.copy(simulador = s) }
    fun cambiarMonto(v: Double) { entradas.value = entradas.value.copy(monto = v) }
    fun cambiarCuotas(v: Int) { entradas.value = entradas.value.copy(cuotas = v.coerceIn(1, 48)) }
    fun cambiarEstrategia(v: Estrategia) { entradas.value = entradas.value.copy(estrategia = v) }
    fun cambiarModo(v: ModoAbono) { entradas.value = entradas.value.copy(modo = v) }
    fun elegirObligacion(id: Long) { entradas.value = entradas.value.copy(obligacion = id) }
    fun cambiarPlazo(v: Int) { entradas.value = entradas.value.copy(nuevoPlazo = v.coerceIn(1, 48)) }
    fun cambiarIngreso(v: Double?) { entradas.value = entradas.value.copy(ingreso = v) }

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                SimuladorViewModel(
                    instrumentos = container.instrumentos,
                    movimientos = container.movimientos,
                    statements = container.statements,
                ) as T
        }
    }
}
