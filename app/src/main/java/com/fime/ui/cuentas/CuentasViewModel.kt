package com.fime.ui.cuentas

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.db.dao.SmsNoReconocidoDao
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.di.AppContainer
import com.fime.domain.CalculadoraSaldo
import com.fime.domain.SaldoDerivado
import com.fime.domain.simulador.ConstructorPortafolio
import com.fime.domain.simulador.Portafolio
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Un instrumento con la deuda que hay que mostrar.
 *
 * @param saldoPorMovimientos acumulado de compras menos abonos.
 * @param saldoPorExtracto lo que dice el último extracto, si hay.
 */
data class InstrumentoConSaldo(
    val instrumento: Instrumento,
    val saldoPorMovimientos: Double,
    val saldoPorExtracto: Double? = null,
    /** Cómo se llegó a la cifra: términos, confianza y advertencias. */
    val derivado: SaldoDerivado = SaldoDerivado.SIN_DATOS,
) {
    val esTarjeta: Boolean get() = instrumento.tipo == TipoInstrumento.TARJETA_CREDITO
    val esCuenta: Boolean get() = instrumento.tipo == TipoInstrumento.CUENTA
    val esCredito: Boolean get() = instrumento.tipo == TipoInstrumento.CREDITO

    /**
     * De dónde sale la cifra que se muestra, para poder etiquetarla sin mentir.
     */
    enum class Origen { EXTRACTO, MOVIMIENTOS, SIN_DATOS }

    val origen: Origen
        get() = when {
            esCredito -> if (saldoPorExtracto != null) Origen.EXTRACTO else Origen.SIN_DATOS
            esCuenta -> when {
                instrumento.saldoInicial != null -> Origen.EXTRACTO
                saldoPorMovimientos != 0.0 -> Origen.MOVIMIENTOS
                else -> Origen.SIN_DATOS
            }
            saldoPorMovimientos > 0 -> Origen.MOVIMIENTOS
            saldoPorExtracto != null -> Origen.EXTRACTO
            else -> Origen.SIN_DATOS
        }

    /**
     * La cifra que se muestra.
     *
     * - **Tarjeta**: manda el acumulado de movimientos, que incluye las compras
     *   posteriores al corte y está más al día que el extracto.
     * - **Crédito**: manda el extracto. Ahí el único "movimiento" es la cuota del
     *   mes, y sumarla daría $467.188 en vez de los $21.851.648 que se deben.
     * - **Cuenta**: manda el saldo real del extracto si se importó. Si no, el neto
     *   de movimientos, que **puede ser negativo** (salió más de lo que entró):
     *   descartarlo por negativo mostraba $0 en cuentas que sí tenían movimientos.
     */
    val deuda: Double
        get() = if (derivado.hayAncla) derivado.valor else when {
            esCredito -> saldoPorExtracto ?: 0.0
            esCuenta -> instrumento.saldoInicial ?: saldoPorMovimientos
            else -> saldoPorMovimientos.takeIf { it > 0 } ?: saldoPorExtracto ?: 0.0
        }

    /** Porcentaje del cupo usado, 0..1. Null si no se conoce el cupo. */
    val usoDelCupo: Float?
        get() = instrumento.cupoTotal
            ?.takeIf { it > 0 }
            ?.let { (deuda / it).toFloat().coerceIn(0f, 1f) }
}

data class EstadoCuentas(
    val resumen: Portafolio = Portafolio.VACIO,
    val tarjetas: List<InstrumentoConSaldo> = emptyList(),
    val creditos: List<InstrumentoConSaldo> = emptyList(),
    val cuentas: List<InstrumentoConSaldo> = emptyList(),
    val movimientos: List<Movimiento> = emptyList(),
    val sinReconocer: Int = 0,
) {
    val instrumentos: List<InstrumentoConSaldo> get() = tarjetas + creditos + cuentas
}

class CuentasViewModel(
    private val instrumentosRepo: InstrumentoRepository,
    private val movimientosRepo: MovimientoRepository,
    private val statementsRepo: StatementRepository,
    noReconocidosDao: SmsNoReconocidoDao,
) : ViewModel() {

    val estado: StateFlow<EstadoCuentas> = combine(
        instrumentosRepo.observarActivos(),
        movimientosRepo.observarSaldos(),
        // Sin truncar: la proyección necesita las compras diferidas viejas, que
        // siguen cobrando cuota. La lista de pantalla se recorta más abajo.
        movimientosRepo.observarTodos(),
        statementsRepo.observarUltimos(),
        statementsRepo.observarInteresesPorInstrumento(),
        noReconocidosDao.contarPendientes(),
    ) { valores ->
        @Suppress("UNCHECKED_CAST")
        val instrumentos = valores[0] as List<Instrumento>

        @Suppress("UNCHECKED_CAST")
        val saldos = (valores[1] as List<com.fime.data.db.dao.SaldoPorInstrumento>)
            .associate { it.instrumentoId to it.saldo }

        @Suppress("UNCHECKED_CAST")
        val movimientos = valores[2] as List<Movimiento>

        @Suppress("UNCHECKED_CAST")
        val extractos = (valores[3] as List<com.fime.data.db.entity.Statement>)
            .associateBy { it.instrumentoId }

        @Suppress("UNCHECKED_CAST")
        val intereses = (valores[4] as List<com.fime.data.db.dao.InteresesPorInstrumento>)
            .associate { it.instrumentoId to it.intereses }

        val sinReconocer = valores[5] as Int

        val porInstrumento = movimientos.groupBy { it.instrumentoId }

        val conSaldo = instrumentos.map { instrumento ->
            val extracto = extractos[instrumento.id]
            InstrumentoConSaldo(
                instrumento = instrumento,
                saldoPorMovimientos = saldos[instrumento.id] ?: 0.0,
                saldoPorExtracto = extracto?.saldoTotal
                    ?: extracto?.saldoCapital
                    ?: extracto?.pagoTotal,
                // El saldo se deriva del extracto certificado más lo posterior,
                // no de sumar movimientos desde cero.
                derivado = CalculadoraSaldo.calcular(
                    tipo = instrumento.tipo,
                    ancla = extracto,
                    movimientos = porInstrumento[instrumento.id].orEmpty(),
                ),
            )
        }

        EstadoCuentas(
            // El mismo motor que el simulador: cada compra diferida es una deuda
            // con su plazo y su tasa. Con dos motores distintos las pantallas
            // daban 125 y 124 meses para la misma deuda.
            resumen = ConstructorPortafolio.construir(
                productos = instrumentos,
                movimientos = movimientos,
                extractos = extractos.values.toList(),
                interesesPagados = intereses,
            ),
            tarjetas = conSaldo.filter { it.esTarjeta },
            creditos = conSaldo.filter { it.esCredito },
            cuentas = conSaldo.filter { it.esCuenta },
            movimientos = movimientos.take(MOVIMIENTOS_EN_PANTALLA),
            sinReconocer = sinReconocer,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = EstadoCuentas(),
    )

    /** Guarda el nombre y el color que eligió el usuario. */
    fun personalizar(
        instrumento: Instrumento,
        alias: String,
        colorIndex: Int,
        tasaMensual: Double?,
    ) {
        if (alias.isBlank()) return
        viewModelScope.launch {
            instrumentosRepo.actualizar(
                instrumento.copy(
                    alias = alias.trim(),
                    colorIndex = colorIndex,
                    pendienteDeNombrar = false,
                    tasaMensual = tasaMensual ?: instrumento.tasaMensual,
                    tasaEfectivaAnual = tasaMensual
                        ?.let { Math.pow(1 + it, 12.0) - 1 }
                        ?: instrumento.tasaEfectivaAnual,
                )
            )
        }
    }

    /**
     * Borra los movimientos y extractos de un producto, conservándolo.
     *
     * Sirve para volver a importar desde cero cuando algo entró mal, sin perder
     * el nombre ni el color que ya se le pusieron.
     */
    fun limpiarDatos(instrumento: Instrumento) {
        viewModelScope.launch {
            movimientosRepo.eliminarTodosDe(instrumento.id)
            statementsRepo.eliminarTodosDe(instrumento.id)
        }
    }

    /**
     * Elimina el producto entero. Sus movimientos y extractos se van con él por
     * las claves foráneas en cascada.
     */
    fun eliminarInstrumento(instrumento: Instrumento) {
        viewModelScope.launch { instrumentosRepo.eliminar(instrumento) }
    }

    /** Alta manual desde el botón central. */
    fun registrarManual(
        instrumentoId: Long,
        tipo: TipoMovimiento,
        valor: Double,
        descripcion: String,
    ) {
        viewModelScope.launch {
            movimientosRepo.registrar(
                Movimiento(
                    instrumentoId = instrumentoId,
                    tipo = tipo,
                    fechaHora = System.currentTimeMillis(),
                    valor = valor,
                    contraparte = descripcion,
                    fuente = FuenteMovimiento.MANUAL,
                )
            )
        }
    }

    companion object {
        /** Cuántos movimientos se listan. No afecta al cálculo, solo a la vista. */
        private const val MOVIMIENTOS_EN_PANTALLA = 200

        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CuentasViewModel(
                    instrumentosRepo = container.instrumentos,
                    movimientosRepo = container.movimientos,
                    statementsRepo = container.statements,
                    noReconocidosDao = container.smsNoReconocidoDao,
                ) as T
        }
    }
}
