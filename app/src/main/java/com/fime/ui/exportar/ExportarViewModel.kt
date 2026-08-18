package com.fime.ui.exportar

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fime.data.repo.CategoriaRepository
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.di.AppContainer
import com.fime.domain.categorias.Categorizador
import com.fime.domain.simulador.ConstructorPortafolio
import com.fime.exportar.DatosExportacion
import com.fime.exportar.ExportadorExcel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class EstadoExportar(
    val hayAlgoQueExportar: Boolean = false,
    val productos: Int = 0,
    val deudas: Int = 0,
    val movimientos: Int = 0,
    val generando: Boolean = false,
    val mensaje: String? = null,
)

/**
 * Genera el libro de Excel con todo lo que la app calcula.
 *
 * El archivo se escribe directamente sobre el `Uri` que devuelve el selector del
 * sistema, así que el usuario elige dónde queda y la app no necesita permiso de
 * almacenamiento ni un `FileProvider`: nunca hay una copia intermedia en el
 * disco de la app que alguien pudiera olvidar borrar.
 */
class ExportarViewModel(
    private val instrumentos: InstrumentoRepository,
    private val movimientos: MovimientoRepository,
    private val statements: StatementRepository,
    private val categorias: CategoriaRepository,
) : ViewModel() {

    private val avisos = MutableStateFlow<String?>(null)
    private val generando = MutableStateFlow(false)

    /**
     * El archivo listo para pasarle al menú de compartir.
     *
     * Se expone como estado en vez de lanzar el intent desde aquí porque abrir
     * una pantalla es cosa de la Activity: el ViewModel sobrevive a los giros y
     * quedarse con un `Context` para arrancar actividades es la forma clásica de
     * filtrarlo.
     */
    private val paraCompartir = MutableStateFlow<Uri?>(null)
    val archivoParaCompartir: StateFlow<Uri?> = paraCompartir

    /**
     * Los datos vivos, listos para escribirse.
     *
     * Se mantienen en un flujo y no se consultan al pulsar el botón para que el
     * libro salga con lo que el usuario está viendo en pantalla, sin una lectura
     * asíncrona en medio que pudiera devolver otra cosa.
     */
    private val datos: StateFlow<DatosExportacion> = combine(
        instrumentos.observarActivos(),
        movimientos.observarTodos(),
        statements.observarTodos(),
        categorias.observarTodas(),
        categorias.observarReglas(),
    ) { productos, movs, extractos, categorias, reglas ->
        val categorizador = Categorizador(reglas, categorias.map { it.id }.toSet())

        // Solo el último extracto de cada producto alimenta el portafolio, igual
        // que en el resto de la app; los demás se conservan para poder decir de
        // qué archivo salió cada movimiento.
        val ultimos = extractos
            .groupBy { it.instrumentoId }
            .mapNotNull { (_, cortes) -> cortes.maxByOrNull { it.periodoFin } }

        DatosExportacion(
            productos = productos,
            movimientos = movs,
            extractos = extractos,
            categorias = categorias,
            portafolio = ConstructorPortafolio.construir(
                productos = productos,
                movimientos = movs,
                extractos = ultimos,
                categorizador = categorizador,
            ),
            categorizador = categorizador,
            ingresoMensual = null,
            hoy = LocalDate.now(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DatosExportacion.VACIO)

    val estado: StateFlow<EstadoExportar> = combine(
        datos, generando, avisos,
    ) { datos, generando, mensaje ->
        EstadoExportar(
            hayAlgoQueExportar = datos.productos.isNotEmpty(),
            productos = datos.productos.size,
            deudas = datos.portafolio.snapshot.obligaciones.size +
                datos.portafolio.snapshot.creditos.size,
            movimientos = datos.movimientos.size,
            generando = generando,
            mensaje = mensaje,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EstadoExportar())

    /** El nombre con el que se propone guardar, con la fecha delante. */
    fun nombreSugerido(): String = ExportadorExcel.nombreDeArchivo(LocalDate.now())

    fun exportar(context: Context, destino: Uri) {
        if (generando.value) return

        viewModelScope.launch {
            generando.value = true
            val instantanea = datos.value

            avisos.value = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(destino)
                        ?.use { ExportadorExcel.escribir(instantanea, it) }
                        ?: error("No se pudo abrir el archivo para escribir")
                }
                "Listo: el Excel quedó guardado"
            } catch (e: Exception) {
                // Se muestra el motivo y no un "algo salió mal": aquí lo que
                // falla suele ser el destino (sin espacio, permiso revocado), y
                // eso el usuario sí lo puede resolver.
                "No se pudo guardar el Excel: ${e.message ?: e::class.simpleName}"
            }

            generando.value = false
        }
    }

    /**
     * Genera el libro y lo deja listo para el menú de compartir.
     *
     * A diferencia de descargar, aquí el archivo tiene que existir en algún sitio
     * al que la otra app pueda llegar, así que pasa por la caché y se entrega
     * como `content://` con permiso temporal. No queda en Descargas: si el
     * usuario también lo quiere allí, para eso está el otro botón.
     */
    fun compartir(context: Context) {
        if (generando.value) return

        viewModelScope.launch {
            generando.value = true
            val instantanea = datos.value

            try {
                paraCompartir.value = withContext(Dispatchers.IO) {
                    enCache(context, instantanea)
                }
            } catch (e: Exception) {
                avisos.value =
                    "No se pudo preparar el Excel: ${e.message ?: e::class.simpleName}"
            }

            generando.value = false
        }
    }

    /** Se llama cuando el menú de compartir ya se abrió, para no repetirlo. */
    fun yaSeCompartio() {
        paraCompartir.value = null
    }

    private fun enCache(context: Context, datos: DatosExportacion): Uri {
        val carpeta = java.io.File(context.cacheDir, CARPETA_EXPORTADOS).apply { mkdirs() }

        // Se borra lo anterior antes de escribir. Son los movimientos y las
        // deudas del usuario: no hay razón para que queden copias viejas en la
        // caché esperando a que el sistema decida limpiarla.
        carpeta.listFiles()?.forEach { it.delete() }

        val archivo = java.io.File(carpeta, ExportadorExcel.nombreDeArchivo(LocalDate.now()))
        archivo.outputStream().use { ExportadorExcel.escribir(datos, it) }

        return FileProvider.getUriForFile(context, "${context.packageName}.archivos", archivo)
    }

    fun descartarMensaje() {
        avisos.value = null
    }

    companion object {
        /** El tipo con el que se le pide al sistema crear el archivo. */
        const val TIPO_MIME = ExportadorExcel.TIPO_MIME

        /** La única carpeta que el `FileProvider` deja ver. Ver `rutas_compartidas.xml`. */
        private const val CARPETA_EXPORTADOS = "exportados"

        fun factory(container: AppContainer) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ExportarViewModel(
                instrumentos = container.instrumentos,
                movimientos = container.movimientos,
                statements = container.statements,
                categorias = container.categorias,
            ) as T
        }
    }
}
