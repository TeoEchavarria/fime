package com.fime.ui.cuentas

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.db.dao.SmsNoReconocidoDao
import com.fime.sms.LectorSmsRecientes
import com.fime.sms.ResultadoSms
import com.fime.sms.SmsProcessor
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.data.repo.CategoriaRepository
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.di.AppContainer
import com.fime.reloj.ServicioReloj
import com.fime.domain.CalculadoraSaldo
import com.fime.domain.PagoConOrigen
import com.fime.domain.SaldoDerivado
import com.fime.domain.categorias.Categorizador
import com.fime.domain.mensual.CalendarioMensual
import com.fime.domain.mensual.Distribucion
import com.fime.domain.mensual.FlujoDeCuenta
import com.fime.domain.mensual.FlujoDeCuentas
import com.fime.domain.mensual.MesDelPlan
import com.fime.domain.simulador.ConstructorPortafolio
import com.fime.domain.simulador.Portafolio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
    /**
     * Lo que el banco exige este periodo: la cuota fija en un crédito, el pago
     * mínimo en una tarjeta. Null si no se ha importado ningún extracto.
     */
    val cuotaDelPeriodo: Double? = null,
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

/** Las dos maneras de mirar la deuda. */
enum class Vista(val etiqueta: String) {
    /** Lo que hay que pagar en un mes concreto, navegable hacia atrás y adelante. */
    MES("Mes"),

    /** Todo lo que se debe y en cuánto tiempo se sale de ello. */
    GLOBAL("Global"),
}

data class EstadoCuentas(
    val resumen: Portafolio = Portafolio.VACIO,
    val tarjetas: List<InstrumentoConSaldo> = emptyList(),
    val creditos: List<InstrumentoConSaldo> = emptyList(),
    val cuentas: List<InstrumentoConSaldo> = emptyList(),
    val movimientos: List<Movimiento> = emptyList(),
    val sinReconocer: Int = 0,
    // --- Vista mensual ---
    val vista: Vista = Vista.MES,
    /** 0 = mes en curso. Ver `CalendarioMensual`. */
    val desplazamiento: Int = 0,
    val mes: MesDelPlan? = null,
    /** Lo que entró y salió de cada cuenta en el mes que se está mirando. */
    val flujoDeCuentas: List<FlujoDeCuenta> = emptyList(),
    val distribucionDelMes: Distribucion = Distribucion.VACIA,
    val distribucionGlobal: Distribucion = Distribucion.VACIA,
    val categorias: List<Categoria> = emptyList(),
    /**
     * Todos los movimientos indexados por id, **sin truncar**.
     *
     * [movimientos] se recorta a 200 para la lista de pantalla, y las hojas que
     * desglosan un bloque agregado resolvían contra ese recorte: "Compras a una
     * cuota" decía 17 compras cuando eran 25, y las salidas de la cuenta se
     * quedaban sin las más grandes. Un bloque tiene que poder abrirse completo
     * por viejo que sea lo que resume.
     */
    val movimientoPorId: Map<Long, Movimiento> = emptyMap(),
    /**
     * Resuelve la categoría de una compra con las reglas del usuario aplicadas.
     * La necesita el listado de un bloque agregado, que dibuja compras sueltas
     * que no pasaron por el modelo de deuda.
     */
    val categorizador: Categorizador = Categorizador(),
    /**
     * Productos que el usuario sacó de la cuenta del plazo. Se guarda lo excluido
     * y no lo elegido para que un producto nuevo entre contado por defecto.
     */
    val excluidosDelPlazo: Set<Long> = emptySet(),
) {
    /** El portafolio con solo las deudas elegidas: de él salen plazo e intereses. */
    val seleccion: Portafolio by lazy {
        resumen.soloDe(resumen.productos.map { it.instrumentoId }.toSet() - excluidosDelPlazo)
    }

    val instrumentos: List<InstrumentoConSaldo> get() = tarjetas + creditos + cuentas

    fun categoria(id: Long): Categoria? = categorias.firstOrNull { it.id == id }

    val puedeRetroceder: Boolean get() = desplazamiento > -CalendarioMensual.MESES_ATRAS
    val puedeAvanzar: Boolean get() = desplazamiento < CalendarioMensual.MESES_ADELANTE
}

/**
 * Lo que sale de la base de datos, ya masticado.
 *
 * Se separa del estado de pantalla porque construirlo es lo caro —recorre todos
 * los movimientos para derivar las obligaciones— y no depende del mes que se
 * esté mirando. Sin esta división, pasar de agosto a septiembre reconstruiría el
 * portafolio entero.
 */
private data class Base(
    val resumen: Portafolio = Portafolio.VACIO,
    val conSaldo: List<InstrumentoConSaldo> = emptyList(),
    val movimientos: List<Movimiento> = emptyList(),
    val extractos: List<Statement> = emptyList(),
    val sinReconocer: Int = 0,
    val categorias: List<Categoria> = emptyList(),
    val categorizador: Categorizador = Categorizador(),
)

class CuentasViewModel(
    private val instrumentosRepo: InstrumentoRepository,
    private val movimientosRepo: MovimientoRepository,
    private val statementsRepo: StatementRepository,
    private val categoriasRepo: CategoriaRepository,
    private val noReconocidosDao: SmsNoReconocidoDao,
    /** Para avisar al reloj de lo que se anota a mano. Opcional: sin él no se avisa. */
    private val reloj: ServicioReloj? = null,
    /** Dónde está el usuario ahora, para anotar dónde se hizo lo que registra a mano. */
    private val ubicar: (suspend () -> com.fime.ubicacion.Ubicacion?)? = null,
) : ViewModel() {

    private val vista = MutableStateFlow(Vista.MES)
    private val desplazamiento = MutableStateFlow(0)
    private val excluidosDelPlazo = MutableStateFlow<Set<Long>>(emptySet())

    /** Resultado de releer los SMS, para mostrarlo y descartarlo. */
    private val _mensaje = MutableStateFlow<String?>(null)
    val mensaje: StateFlow<String?> = _mensaje

    fun descartarMensaje() {
        _mensaje.value = null
    }

    /**
     * Relee los SMS recientes del teléfono y registra lo que se haya perdido.
     *
     * Existe porque el receptor en vivo no es infalible: un formato que el parser
     * no cubría en su momento, la app recién instalada, el permiso concedido
     * después. Lo ya registrado no se duplica —la de-duplicación lo descarta— así
     * que se puede pulsar tantas veces como se quiera sin miedo.
     */
    fun procesarSmsRecientes(context: android.content.Context) {
        viewModelScope.launch {
            val procesador = SmsProcessor(
                instrumentos = instrumentosRepo,
                movimientos = movimientosRepo,
                noReconocidos = noReconocidosDao,
                statements = statementsRepo,
            )

            val mensajes = withContext(Dispatchers.IO) {
                LectorSmsRecientes.leer(context)
            }

            var registrados = 0
            var duplicados = 0
            var sinReconocer = 0

            mensajes.forEach { sms ->
                when (procesador.procesar(sms.remitente, sms.cuerpo, sms.recibidoEn)) {
                    is ResultadoSms.Registrado -> registrados++
                    ResultadoSms.Duplicado -> duplicados++
                    ResultadoSms.NoReconocido -> sinReconocer++
                    ResultadoSms.Ignorado -> Unit
                }
            }

            _mensaje.value = when {
                mensajes.isEmpty() ->
                    "No pude leer los SMS. Revisa el permiso de mensajes."

                registrados == 0 && sinReconocer == 0 ->
                    "Nada nuevo: los ${LectorSmsRecientes.DIAS_POR_DEFECTO} últimos días ya estaban al día."

                else -> buildString {
                    append(if (registrados == 1) "1 movimiento nuevo" else "$registrados movimientos nuevos")
                    if (duplicados > 0) append(", $duplicados ya estaban")
                    if (sinReconocer > 0) append(", $sinReconocer sin reconocer")
                }
            }
        }
    }

    private val base: Flow<Base> = combine(
        instrumentosRepo.observarActivos(),
        movimientosRepo.observarSaldos(),
        // Sin truncar: la proyección necesita las compras diferidas viejas, que
        // siguen cobrando cuota. La lista de pantalla se recorta más abajo.
        movimientosRepo.observarTodos(),
        statementsRepo.observarUltimos(),
        statementsRepo.observarInteresesPorInstrumento(),
        noReconocidosDao.contarPendientes(),
        // Todos los cortes, no solo el último: la vista mensual necesita el
        // extracto del mes que se esté mirando para poder certificarlo.
        statementsRepo.observarTodos(),
        categoriasRepo.observarTodas(),
        categoriasRepo.observarReglas(),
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

        @Suppress("UNCHECKED_CAST")
        val todosLosExtractos = valores[6] as List<Statement>

        @Suppress("UNCHECKED_CAST")
        val categorias = valores[7] as List<Categoria>

        @Suppress("UNCHECKED_CAST")
        val reglas = valores[8] as List<com.fime.data.db.entity.ReglaCategoria>

        val categorizador = Categorizador(
            reglas = reglas,
            existentes = categorias.map { it.id }.toSet(),
        )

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
                // Misma expresión que usa el simulador para la cuota exigida
                // (ver ConstructorPortafolio): con dos criterios distintos, las
                // pantallas ofrecerían pagar cifras que no coinciden.
                cuotaDelPeriodo = extracto
                    ?.let { it.pagoMinimo.takeIf { m -> m > 0.0 } ?: it.pagoTotal }
                    ?.takeIf { it > 0.0 },
            )
        }

        Base(
            // El mismo motor que el simulador: cada compra diferida es una deuda
            // con su plazo y su tasa. Con dos motores distintos las pantallas
            // daban 125 y 124 meses para la misma deuda.
            resumen = ConstructorPortafolio.construir(
                productos = instrumentos,
                movimientos = movimientos,
                extractos = extractos.values.toList(),
                interesesPagados = intereses,
                categorizador = categorizador,
            ),
            conSaldo = conSaldo,
            movimientos = movimientos,
            extractos = todosLosExtractos,
            sinReconocer = sinReconocer,
            categorias = categorias,
            categorizador = categorizador,
        )
    }

    val estado: StateFlow<EstadoCuentas> = combine(
        base,
        vista,
        desplazamiento,
        excluidosDelPlazo,
    ) { datos, vistaActual, offset, excluidos ->
        val mes = CalendarioMensual.mes(
            portafolio = datos.resumen,
            desplazamiento = offset,
            extractos = datos.extractos,
            movimientos = datos.movimientos,
        )

        val saldos = datos.conSaldo.associate { it.instrumento.id to it.derivado.valor }
        val flujo = FlujoDeCuentas.delMes(
            cuentas = datos.conSaldo.map { it.instrumento },
            movimientos = datos.movimientos,
            mes = mes.mes,
            saldoDe = { saldos[it] ?: 0.0 },
        )

        EstadoCuentas(
            resumen = datos.resumen,
            tarjetas = datos.conSaldo.filter { it.esTarjeta },
            creditos = datos.conSaldo.filter { it.esCredito },
            cuentas = datos.conSaldo.filter { it.esCuenta },
            movimientos = datos.movimientos.take(MOVIMIENTOS_EN_PANTALLA),
            sinReconocer = datos.sinReconocer,
            vista = vistaActual,
            desplazamiento = offset,
            mes = mes,
            distribucionDelMes = Distribucion.delMes(mes),
            distribucionGlobal = Distribucion.deLaDeuda(datos.resumen),
            flujoDeCuentas = flujo,
            movimientoPorId = datos.movimientos.associateBy { it.id },
            categorias = datos.categorias,
            categorizador = datos.categorizador,
            excluidosDelPlazo = excluidos,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = EstadoCuentas(),
    )

    fun cambiarVista(nueva: Vista) {
        vista.value = nueva
    }

    /**
     * Mueve la vista un mes. Se topa en los límites del calendario en vez de
     * envolver: proyectar 30 años adelante no dice nada que se pueda usar.
     */
    fun moverMes(pasos: Int) {
        desplazamiento.value = (desplazamiento.value + pasos)
            .coerceIn(-CalendarioMensual.MESES_ATRAS, CalendarioMensual.MESES_ADELANTE)
    }

    fun volverAlMesActual() {
        desplazamiento.value = 0
    }

    /** Mete o saca un producto de la cuenta del plazo en la vista global. */
    fun alternarEnPlazo(instrumentoId: Long) {
        val actual = excluidosDelPlazo.value
        excluidosDelPlazo.value =
            if (instrumentoId in actual) actual - instrumentoId else actual + instrumentoId
    }

    /** Cuenta para el plazo solo los productos de [ids]; el resto queda fuera. */
    fun contarSoloEnPlazo(ids: Set<Long>) {
        excluidosDelPlazo.value = estado.value.resumen.productos
            .map { it.instrumentoId }
            .filterNot { it in ids }
            .toSet()
    }

    /**
     * Cambia la categoría de una compra.
     *
     * @param recordarComercio true guarda la decisión para todas las compras de
     *   ese comercio, que es lo normal; false la deja solo en esta, para la
     *   excepción (el mercado hecho en la tienda de la gasolinera).
     */
    fun recategorizar(
        movimientoId: Long,
        comercio: String,
        categoriaId: Long,
        recordarComercio: Boolean,
    ) {
        viewModelScope.launch {
            if (recordarComercio) {
                categoriasRepo.asignarACompra(movimientoId, comercio, categoriaId)
            } else {
                categoriasRepo.asignarSoloAEstaCompra(movimientoId, categoriaId)
            }
        }
    }

    /** Etiqueta un crédito entero: su cuota no viene de ningún comercio. */
    fun categorizarProducto(instrumento: Instrumento, categoriaId: Long) {
        viewModelScope.launch {
            instrumentosRepo.actualizar(instrumento.copy(categoriaId = categoriaId))
        }
    }

    fun crearCategoria(nombre: String, colorIndex: Int) {
        viewModelScope.launch { categoriasRepo.crear(nombre, colorIndex) }
    }

    fun eliminarCategoria(categoria: Categoria) {
        viewModelScope.launch { categoriasRepo.eliminar(categoria) }
    }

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

    /**
     * Alta manual desde el botón central.
     *
     * @param descripcion puede venir vacía: obligar a escribir algo para poder
     *   guardar solo consigue descripciones puestas a la fuerza. Sin ella el
     *   movimiento se nombra con su fecha y hora, tomadas del **mismo** instante
     *   que se graba en la fila para que el texto y el dato no puedan discrepar.
     */
    fun registrarManual(
        instrumentoId: Long,
        tipo: TipoMovimiento,
        valor: Double,
        descripcion: String,
        categoriaId: Long = Categoria.VARIOS,
    ) {
        viewModelScope.launch {
            val ahora = System.currentTimeMillis()
            val id = movimientosRepo.registrar(
                Movimiento(
                    instrumentoId = instrumentoId,
                    tipo = tipo,
                    fechaHora = ahora,
                    valor = valor,
                    contraparte = descripcion.ifBlank { nombrePorFecha(ahora) },
                    categoriaId = categoriaId,
                    fuente = FuenteMovimiento.MANUAL,
                )
            )
            // Dónde se hizo: el usuario está en el sitio, así que el fix es bueno. Se
            // anota después de guardar para no demorar ni arriesgar el registro.
            if (id != null && ubicar != null) {
                withContext(Dispatchers.IO) {
                    runCatching { ubicar?.invoke() }.getOrNull()?.let { lugar ->
                        runCatching { movimientosRepo.guardarUbicacion(id, lugar) }
                    }
                }
            }

            // El reloj también se entera de lo que se anota a mano: es un
            // movimiento que Fime registra y cuenta contra un bolsillo.
            if (id != null && reloj != null) {
                withContext(Dispatchers.IO) {
                    runCatching { reloj.avisoDe(id)?.let { reloj.enviarAlReloj(it) } }
                    runCatching { reloj.publicarResumen() }
                }
            }
        }
    }

    /**
     * Registra un pago a una tarjeta o crédito con su contrapartida.
     *
     * Las dos patas entran por separado a propósito: si el usuario ya había
     * importado el extracto de la cuenta, la de-duplicación por día+valor+signo
     * descarta la salida repetida sin perder el abono.
     */
    fun registrarPago(destino: Instrumento, valor: Double, origen: Instrumento?) {
        if (valor <= 0.0) return
        viewModelScope.launch {
            PagoConOrigen.movimientos(
                destino = destino,
                origen = origen,
                valor = valor,
                ahora = System.currentTimeMillis(),
            ).forEach { movimientosRepo.registrar(it) }
        }
    }

    companion object {
        /** Cuántos movimientos se listan. No afecta al cálculo, solo a la vista. */
        private const val MOVIMIENTOS_EN_PANTALLA = 200

        private val FORMATO_NOMBRE: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM 'a las' HH:mm", Locale.forLanguageTag("es-CO"))

        /** "Movimiento del 6 ago a las 17:12", para lo que se guarda sin nombre. */
        private fun nombrePorFecha(epochMillis: Long): String =
            "Movimiento del " + Instant.ofEpochMilli(epochMillis)
                .atZone(ZoneId.systemDefault())
                .format(FORMATO_NOMBRE)

        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CuentasViewModel(
                    instrumentosRepo = container.instrumentos,
                    movimientosRepo = container.movimientos,
                    statementsRepo = container.statements,
                    categoriasRepo = container.categorias,
                    noReconocidosDao = container.smsNoReconocidoDao,
                    reloj = container.reloj,
                    ubicar = { container.ubicacionDelGasto() },
                ) as T
        }
    }
}
