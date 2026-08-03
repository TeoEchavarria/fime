package com.fime.ui.amortizacion

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.db.dao.ReglaConceptoDao
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaConcepto
import com.fime.data.db.entity.TipoMovimiento
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.di.AppContainer
import com.fime.importer.MovimientoCuenta
import com.fime.importer.MovimientoExportado
import com.fime.importer.ResultadoImportacion
import com.fime.importer.StatementImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Estado de la importación de extractos: progreso, avisos y las preguntas que
 * hay que hacerle al usuario a mitad de camino.
 *
 * Las cifras y proyecciones de la deuda no viven aquí: las calcula
 * `SimuladorViewModel`, que trabaja sobre todas las deudas y no sobre una sola
 * tarjeta.
 */
data class EstadoAmortizacion(
    val mensaje: String? = null,
    val importando: Boolean = false,
    /** PDF cifrado esperando la contraseña del usuario. */
    val pdfProtegido: PdfProtegido? = null,
    /** Se pide elegir tarjeta cuando el archivo no dice a cuál pertenece. */
    val seleccionPendiente: SeleccionTarjeta? = null,
    /** Pagos de tarjeta detectados que faltan por atribuir. */
    val pagosPorAsignar: PagosPorAsignar? = null,
)

/**
 * Movimientos leídos que esperan a que el usuario diga de qué tarjeta son.
 */
data class SeleccionTarjeta(
    val nombreArchivo: String?,
    val candidatos: List<Instrumento>,
    val cantidad: Int,
    /** Cuántos todavía no entraron a un corte. Solo aplica a tarjetas. */
    val sinFacturar: Int = 0,
    val esCuenta: Boolean = false,
    internal val deTarjeta: List<MovimientoExportado> = emptyList(),
    internal val deCuenta: List<MovimientoCuenta> = emptyList(),
)

/**
 * Pagos a tarjeta salidos de la cuenta que hay que atribuir a una tarjeta
 * concreta. Solo se pide cuando hay al menos dos candidatas.
 */
/** Un PDF que no se puede leer hasta que el usuario dé la contraseña. */
data class PdfProtegido(
    val bytes: ByteArray,
    val nombreArchivo: String?,
    val intentoFallido: Boolean,
)

data class PagosPorAsignar(
    val pagos: List<MovimientoCuenta>,
    val tarjetas: List<Instrumento>,
)

class AmortizacionViewModel(
    private val instrumentos: InstrumentoRepository,
    private val movimientos: MovimientoRepository,
    private val importer: StatementImporter,
    private val reglas: ReglaConceptoDao,
) : ViewModel() {

    private val mensaje = MutableStateFlow<String?>(null)
    private val importando = MutableStateFlow(false)
    private val seleccion = MutableStateFlow<SeleccionTarjeta?>(null)
    private val pagosPendientes = MutableStateFlow<PagosPorAsignar?>(null)
    private val pdfProtegido = MutableStateFlow<PdfProtegido?>(null)

    val estado: StateFlow<EstadoAmortizacion> =
        combine(
            mensaje,
            importando,
            seleccion,
            pagosPendientes,
            pdfProtegido,
        ) { msg, cargando, pendiente, pagos, pdf ->
            EstadoAmortizacion(
                mensaje = msg,
                importando = cargando,
                seleccionPendiente = pendiente,
                pagosPorAsignar = pagos,
                pdfProtegido = pdf,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = EstadoAmortizacion(),
        )

    fun descartarMensaje() {
        mensaje.value = null
    }

    fun cancelarSeleccion() {
        seleccion.value = null
    }

    fun cancelarPdfProtegido() {
        pdfProtegido.value = null
    }

    /** Reintenta la importación del PDF con la contraseña que dio el usuario. */
    fun abrirPdfConContrasena(contrasena: String) {
        val pendiente = pdfProtegido.value ?: return
        pdfProtegido.value = null

        viewModelScope.launch {
            importando.value = true
            try {
                val resultado = withContext(Dispatchers.IO) {
                    importer.importar(
                        input = pendiente.bytes.inputStream(),
                        nombreArchivo = pendiente.nombreArchivo,
                        contrasenaPdf = contrasena,
                    )
                }
                procesarResultado(resultado)
            } finally {
                importando.value = false
            }
        }
    }

    fun terminarAsignacion() {
        pagosPendientes.value = null
    }

    /**
     * Registra el pago como abono en la tarjeta elegida y, si el usuario lo pidió,
     * guarda la regla para no volver a preguntar por ese concepto.
     */
    fun asignarPago(pago: MovimientoCuenta, tarjetaId: Long, recordar: Boolean) {
        viewModelScope.launch {
            registrarAbono(pago, tarjetaId)
            if (recordar) {
                reglas.guardar(
                    ReglaConcepto(
                        concepto = ReglaConcepto.normalizar(pago.descripcion),
                        instrumentoId = tarjetaId,
                    )
                )
            }
        }
    }

    private suspend fun registrarAbono(pago: MovimientoCuenta, tarjetaId: Long) {
        movimientos.registrar(
            Movimiento(
                instrumentoId = tarjetaId,
                tipo = TipoMovimiento.ABONO,
                fechaHora = pago.fecha,
                valor = kotlin.math.abs(pago.valor),
                contraparte = pago.descripcion,
                numeroAutorizacion = pago.referencia,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            )
        )
    }

    /** Completa la importación de movimientos con la tarjeta que eligió el usuario. */
    fun confirmarTarjeta(instrumentoId: Long) {
        val pendiente = seleccion.value ?: return
        seleccion.value = null

        viewModelScope.launch {
            importando.value = true
            try {
                val resultado = if (pendiente.esCuenta) {
                    importer.importarMovimientosCuenta(pendiente.deCuenta, instrumentoId)
                } else {
                    importer.importarMovimientos(pendiente.deTarjeta, instrumentoId)
                }

                // Los pagos a tarjeta salen de la cuenta pero reducen la deuda de
                // una tarjeta: hay que saber de cuál.
                if (pendiente.esCuenta) {
                    val tarjetas = instrumentos.observarTarjetas().first()
                    val pagos = pendiente.deCuenta.filter { it.esPagoDeTarjeta }

                    // Los conceptos ya decididos antes se aplican solos: solo se
                    // pregunta por los que no tienen regla.
                    val (conRegla, sinRegla) = pagos.partition {
                        reglas.porConcepto(ReglaConcepto.normalizar(it.descripcion)) != null
                    }

                    conRegla.forEach { pago ->
                        val regla = reglas.porConcepto(
                            ReglaConcepto.normalizar(pago.descripcion)
                        )!!
                        registrarAbono(pago, regla.instrumentoId)
                    }

                    if (sinRegla.isNotEmpty() && tarjetas.size >= 2) {
                        pagosPendientes.value = PagosPorAsignar(sinRegla, tarjetas)
                    } else if (conRegla.isNotEmpty()) {
                        mensaje.value =
                            "${conRegla.size} pagos se asignaron con las reglas guardadas"
                    }
                }
                mensaje.value = when (resultado) {
                    is ResultadoImportacion.Ok -> buildString {
                        append("${resultado.movimientosNuevos} movimientos añadidos")
                        if (resultado.movimientosDuplicados > 0) {
                            append(", ${resultado.movimientosDuplicados} ya estaban")
                        }
                    }

                    is ResultadoImportacion.Error -> resultado.mensaje
                    else -> null
                }
            } finally {
                importando.value = false
            }
        }
    }

    /**
     * Importa un extracto desde el archivo que eligió el usuario.
     * La lectura corre en IO: el archivo puede tener cientos de movimientos.
     */
                    private suspend fun procesarResultado(resultado: ResultadoImportacion?) {
        mensaje.value = when (resultado) {
                    null -> "No se pudo abrir el archivo"

                    is ResultadoImportacion.Error -> resultado.mensaje

                    is ResultadoImportacion.RequiereContrasena -> {
                        pdfProtegido.value = PdfProtegido(
                            bytes = resultado.bytes,
                            nombreArchivo = resultado.nombreArchivo,
                            intentoFallido = resultado.intentoFallido,
                        )
                        null
                    }

                    is ResultadoImportacion.FaltaElegirTarjeta -> {
                        seleccion.value = SeleccionTarjeta(
                            nombreArchivo = resultado.nombreArchivo,
                            candidatos = instrumentos.observarTarjetas().first(),
                            cantidad = resultado.movimientos.size,
                            sinFacturar = resultado.movimientos.count { it.esActiva },
                            deTarjeta = resultado.movimientos,
                        )
                        null
                    }

                    is ResultadoImportacion.FaltaElegirCuenta -> {
                        seleccion.value = SeleccionTarjeta(
                            nombreArchivo = resultado.nombreArchivo,
                            candidatos = instrumentos.observarCuentas().first(),
                            cantidad = resultado.movimientos.size,
                            esCuenta = true,
                            deCuenta = resultado.movimientos,
                        )
                        null
                    }

                    is ResultadoImportacion.Ok -> buildString {
                        append("Importado: ${resultado.movimientosNuevos} movimientos")
                        if (resultado.movimientosDuplicados > 0) {
                            append(", ${resultado.movimientosDuplicados} ya estaban")
                        }
                        if (resultado.yaExistiaElCorte) {
                            append(". Este corte ya se había importado y se actualizó")
                        }
                        resultado.avisos.forEach { append("\n• $it") }
                    }
                }
    }

    fun importarExtracto(context: Context, uri: Uri) {
        viewModelScope.launch {
            importando.value = true
            try {
                val nombre = nombreDeArchivo(context, uri)
                val resultado = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        importer.importar(input, nombre)
                    }
                }

                procesarResultado(resultado)
            } catch (e: Exception) {
                mensaje.value = "Error al importar: ${e.message}"
            } finally {
                importando.value = false
            }
        }
    }

    private fun nombreDeArchivo(context: Context, uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) c.getString(i) else null
            }
        }.getOrNull()

    companion object {
        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AmortizacionViewModel(
                    instrumentos = container.instrumentos,
                    movimientos = container.movimientos,
                    importer = StatementImporter(
                        instrumentos = container.instrumentos,
                        movimientos = container.movimientos,
                        statements = container.statements,
                    ),
                    reglas = container.reglasConcepto,
                ) as T
        }
    }
}
