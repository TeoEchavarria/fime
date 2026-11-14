package com.fime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fime.ui.Destino
import com.fime.ui.FimeNavHost
import com.fime.ui.amortizacion.AmortizacionViewModel
import com.fime.ui.bolsillos.BolsillosScreen
import com.fime.ui.bolsillos.BolsillosViewModel
import com.fime.ui.bolsillos.ResumenDeBolsillosCard
import com.fime.ui.organizar.EstadoUbicacion
import com.fime.ui.organizar.OrganizarScreen
import com.fime.ubicacion.LocalizadorDeGasto
import com.fime.ubicacion.PreferenciasUbicacion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fime.ui.organizar.OrganizarViewModel
import com.fime.ui.simulador.SimuladorScreen
import com.fime.ui.simulador.SimuladorViewModel
import com.fime.ui.cuentas.CuentasScreen
import com.fime.ui.cuentas.CuentasViewModel
import com.fime.ui.cuentas.DetalleDeudaSheet
import com.fime.ui.cuentas.InstrumentoConSaldo
import com.fime.domain.simulador.DetalleObligacion
import com.fime.ui.amortizacion.ContrasenaPdfDialog
import com.fime.ui.amortizacion.ElegirTarjetaDialog
import com.fime.ui.categorias.CompraDelBloque
import com.fime.ui.categorias.ComprasDelBloqueSheet
import com.fime.ui.categorias.GestionCategoriasSheet
import com.fime.ui.categorias.ObjetoACategorizar
import com.fime.ui.categorias.SelectorCategoriaSheet
import com.fime.ui.detalle.DetalleInstrumentoScreen
import com.fime.ui.detalle.EditarInstrumentoDialog
import com.fime.ui.exportar.ExportarExcelCard
import com.fime.ui.exportar.ExportarViewModel
import com.fime.ui.pagos.AsignarPagosScreen
import com.fime.ui.registro.RegistroManualSheet
import com.fime.ui.theme.FimeTheme
import kotlinx.coroutines.flow.MutableStateFlow

/** Ambos permisos son necesarios: uno para recibir en vivo y otro para leer el histórico. */
private val PERMISOS_SMS = arrayOf(
    Manifest.permission.RECEIVE_SMS,
    Manifest.permission.READ_SMS,
)

/**
 * Lo que se pide de una sola vez al activar la captura: los SMS y, desde Android
 * 13, el permiso de notificaciones para poder confirmar cada movimiento.
 *
 * Van juntos porque la notificación solo existe cuando hay captura de SMS, y
 * pedirla por separado obligaría a un segundo botón para algo secundario. Antes
 * de Android 13 las notificaciones no se piden: el permiso ni existe.
 */
private val PERMISOS_AL_ACTIVAR: Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        PERMISOS_SMS + Manifest.permission.POST_NOTIFICATIONS
    } else {
        PERMISOS_SMS
    }

/**
 * Tipos MIME de Excel. Se aceptan varios porque el proveedor de archivos no
 * siempre reporta el mismo para un .xlsx.
 */
private val TIPOS_EXCEL = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel",
    "application/json",
    "text/json",
    "application/pdf",
    "application/octet-stream",
)

class MainActivity : ComponentActivity() {

    /**
     * Archivo que llegó por "Compartir" desde otra app (WhatsApp, Gmail, Archivos).
     * Se guarda aquí porque el intent puede llegar antes de que exista la UI.
     */
    private val extractoCompartido = MutableStateFlow<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as FimeApp).container
        extractoCompartido.value = extraerUris(intent)

        setContent {
            FimeTheme {
                val cuentasVm: CuentasViewModel = viewModel(
                    factory = CuentasViewModel.factory(container),
                )
                val amortizacionVm: AmortizacionViewModel = viewModel(
                    factory = AmortizacionViewModel.factory(container),
                )
                val simuladorVm: SimuladorViewModel = viewModel(
                    factory = SimuladorViewModel.factory(container),
                )
                val exportarVm: ExportarViewModel = viewModel(
                    factory = ExportarViewModel.factory(container),
                )
                val bolsillosVm: BolsillosViewModel = viewModel(
                    factory = BolsillosViewModel.factory(container),
                )
                val organizarVm: OrganizarViewModel = viewModel(
                    factory = OrganizarViewModel.factory(container),
                )

                val estadoCuentas by cuentasVm.estado.collectAsStateWithLifecycle()
                val estadoAmortizacion by amortizacionVm.estado.collectAsStateWithLifecycle()
                val estadoSimulador by simuladorVm.estado.collectAsStateWithLifecycle()
                val estadoExportar by exportarVm.estado.collectAsStateWithLifecycle()
                val estadoBolsillos by bolsillosVm.estado.collectAsStateWithLifecycle()
                val mensajeBolsillos by bolsillosVm.mensaje.collectAsStateWithLifecycle()
                val estadoOrganizar by organizarVm.estado.collectAsStateWithLifecycle()
                val mensajeOrganizar by organizarVm.mensaje.collectAsStateWithLifecycle()
                val excelParaCompartir by exportarVm.archivoParaCompartir
                    .collectAsStateWithLifecycle()
                val compartido by extractoCompartido.collectAsStateWithLifecycle()
                val mensajeCuentas by cuentasVm.mensaje.collectAsStateWithLifecycle()

                val context = LocalContext.current
                var mostrarRegistro by remember { mutableStateOf(false) }
                var destino by remember { mutableStateOf(Destino.CUENTAS) }
                var detalleDe by remember { mutableStateOf<Long?>(null) }
                var editando by remember { mutableStateOf(false) }
                var categorizando by remember { mutableStateOf<ObjetoACategorizar?>(null) }
                var gestionandoCategorias by remember { mutableStateOf(false) }
                var mostrandoBolsillos by remember { mutableStateOf(false) }
                var organizando by remember { mutableStateOf(false) }

                // La ubicación de los gastos: el interruptor es del usuario y los permisos
                // los concede el sistema (también desde Ajustes), así que se releen al
                // volver a la app.
                var ubicacionActiva by remember { mutableStateOf(PreferenciasUbicacion.activada(context)) }
                var permisoPreciso by remember { mutableStateOf(LocalizadorDeGasto.tienePermisoPreciso(context)) }
                var permisoSegundoPlano by remember { mutableStateOf(LocalizadorDeGasto.tienePermisoEnSegundoPlano(context)) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    permisoPreciso = LocalizadorDeGasto.tienePermisoPreciso(context)
                    permisoSegundoPlano = LocalizadorDeGasto.tienePermisoEnSegundoPlano(context)
                }
                val pedirUbicacion = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    permisoPreciso = LocalizadorDeGasto.tienePermisoPreciso(context)
                    // Activar y conceder son un solo gesto: si concedió, queda encendido.
                    if (permisoPreciso) {
                        PreferenciasUbicacion.activar(context, true)
                        ubicacionActiva = true
                    }
                }
                var deudaAbierta by remember { mutableStateOf<Long?>(null) }
                // Los movimientos que componen el bloque de "Compras a una cuota"
                // que el usuario abrió. Se guardan los ids y no las compras ya
                // resueltas para que la hoja siga al dato: al cambiar una etiqueta
                // la lista se redibuja con la nueva sin cerrarse.
                var bloqueAbierto by remember { mutableStateOf<List<Long>?>(null) }
                // Entradas o salidas de la cuenta que el usuario abrió, con el
                // título ya resuelto: la hoja sirve para los dos casos.
                var flujoAbierto by remember { mutableStateOf<Pair<String, List<Long>>?>(null) }

                // Un extracto compartido se importa solo y lleva a Amortización,
                // que es donde el usuario va a ver el efecto.
                LaunchedEffect(compartido) {
                    if (compartido.isNotEmpty()) {
                        // WhatsApp puede compartir varios archivos de una vez.
                        compartido.forEach { amortizacionVm.importarExtracto(context, it) }
                        destino = Destino.AMORTIZACION
                        extractoCompartido.value = emptyList()
                    }
                }

                // Selector de archivos del sistema: no requiere permiso de almacenamiento.
                val selectorExtracto = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    uri?.let { amortizacionVm.importarExtracto(context, it) }
                }

                // Para guardar se usa el mismo camino: el selector del sistema
                // devuelve un destino sobre el que se escribe directamente. Así
                // el usuario elige la carpeta y la app sigue sin pedir permiso de
                // almacenamiento ni declarar un FileProvider.
                val guardarExcel = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument(ExportarViewModel.TIPO_MIME),
                ) { destino ->
                    destino?.let { exportarVm.exportar(context, it) }
                }

                // El menú de compartir se abre cuando el archivo ya está escrito,
                // no al pulsar el botón: generarlo tarda, y un menú que aparece
                // antes de que exista el archivo deja al usuario eligiendo destino
                // para algo que todavía no está.
                LaunchedEffect(excelParaCompartir) {
                    val archivo = excelParaCompartir ?: return@LaunchedEffect

                    val envio = Intent(Intent.ACTION_SEND).apply {
                        type = ExportarViewModel.TIPO_MIME
                        putExtra(Intent.EXTRA_STREAM, archivo)
                        putExtra(Intent.EXTRA_SUBJECT, "Mis finanzas en Fime")
                        // Sin esto la app que recibe no puede abrir el archivo.
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }

                    context.startActivity(Intent.createChooser(envio, "Compartir el Excel"))
                    exportarVm.yaSeCompartio()
                }

                val seleccionado: InstrumentoConSaldo? = detalleDe?.let { id ->
                    estadoCuentas.instrumentos.firstOrNull { it.instrumento.id == id }
                }
                val pagosPorAsignar = estadoAmortizacion.pagosPorAsignar

                // Un solo `when` decide qué pantalla se compone.
                //
                // Antes cada pantalla a pantalla completa se resolvía con un
                // `return@FimeTheme`, pero el bloque de asignar pagos quedó DESPUÉS
                // del nav host: para cuando se ejecutaba el return, el nav host ya
                // se había compuesto y las dos pantallas quedaban superpuestas.
                // Con `when` solo una rama puede ejecutarse.
                when {
                    pagosPorAsignar != null -> AsignarPagosScreen(
                        pagos = pagosPorAsignar.pagos,
                        izquierda = pagosPorAsignar.tarjetas[0],
                        derecha = pagosPorAsignar.tarjetas[1],
                        onAsignar = amortizacionVm::asignarPago,
                        onTerminar = amortizacionVm::terminarAsignacion,
                    )

                    organizando -> OrganizarScreen(
                        estado = estadoOrganizar,
                        mensaje = mensajeOrganizar,
                        onVolver = { organizando = false },
                        onMoverMes = organizarVm::moverMes,
                        onTodoElHistorial = organizarVm::todoElHistorial,
                        onSoloPendientes = organizarVm::soloPendientes,
                        onUnoPorUno = organizarVm::unoPorUno,
                        onSaltar = organizarVm::saltar,
                        onAsignar = organizarVm::asignar,
                        onConfirmarReconocidas = organizarVm::confirmarReconocidas,
                        onCrearCategoria = organizarVm::crearCategoria,
                        onMensajeMostrado = organizarVm::descartarMensaje,
                        ubicacion = EstadoUbicacion(
                            activada = ubicacionActiva,
                            permisoPreciso = permisoPreciso,
                            permisoSegundoPlano = permisoSegundoPlano,
                            requiereSegundoPlano = BuildConfig.SMS_HABILITADO,
                        ),
                        onActivarUbicacion = {
                            if (LocalizadorDeGasto.tienePermisoPreciso(context)) {
                                PreferenciasUbicacion.activar(context, true)
                                ubicacionActiva = true
                            } else {
                                pedirUbicacion.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    )
                                )
                            }
                        },
                        onDesactivarUbicacion = {
                            PreferenciasUbicacion.activar(context, false)
                            ubicacionActiva = false
                        },
                        onAjustesUbicacion = {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                            )
                        },
                        onProbarUbicacion = { organizarVm.probarUbicacion(context) },
                        onBorrarUbicaciones = organizarVm::borrarUbicaciones,
                    )

                    mostrandoBolsillos -> BolsillosScreen(
                        estado = estadoBolsillos,
                        mensaje = mensajeBolsillos,
                        onVolver = { mostrandoBolsillos = false },
                        onMoverPeriodo = bolsillosVm::moverPeriodo,
                        onPeriodoActual = bolsillosVm::periodoActual,
                        onCrear = bolsillosVm::crear,
                        onGuardar = bolsillosVm::guardar,
                        onEliminar = bolsillosVm::eliminar,
                        onProbarReloj = bolsillosVm::probarReloj,
                        onOrganizar = {
                            organizarVm.mesActual()
                            organizando = true
                        },
                        onMensajeMostrado = bolsillosVm::descartarMensaje,
                    )

                    seleccionado != null -> {
                        DetalleInstrumentoScreen(
                            item = seleccionado,
                            movimientos = estadoCuentas.movimientos,
                            cuentas = estadoCuentas.cuentas.map { it.instrumento },
                            onVolver = { detalleDe = null },
                            onEditar = { editando = true },
                            onRegistrarPago = { valor, origen ->
                                cuentasVm.registrarPago(
                                    destino = seleccionado.instrumento,
                                    valor = valor,
                                    origen = origen,
                                )
                            },
                            onLimpiarDatos = {
                                cuentasVm.limpiarDatos(seleccionado.instrumento)
                            },
                            onEliminar = {
                                // Se sale del detalle: el producto deja de existir.
                                cuentasVm.eliminarInstrumento(seleccionado.instrumento)
                                detalleDe = null
                            },
                        )

                        if (editando) {
                            EditarInstrumentoDialog(
                                instrumento = seleccionado.instrumento,
                                onCerrar = { editando = false },
                                onGuardar = { alias, colorIndex, tasa ->
                                    cuentasVm.personalizar(
                                        seleccionado.instrumento,
                                        alias,
                                        colorIndex,
                                        tasa,
                                    )
                                    editando = false
                                },
                            )
                        }
                    }

                    else -> {
                        ConPermisosSms { tienePermiso, pedirPermiso ->
                            FimeNavHost(
                                destino = destino,
                                onDestino = { destino = it },
                                contenidoCuentas = {
                                    CuentasScreen(
                                        estado = estadoCuentas,
                                        tienePermiso = tienePermiso,
                                        onPedirPermiso = pedirPermiso,
                                        onAbrirDetalle = { detalleDe = it.instrumento.id },
                                        onVista = cuentasVm::cambiarVista,
                                        onMoverMes = cuentasVm::moverMes,
                                        onMesActual = cuentasVm::volverAlMesActual,
                                        onRecategorizar = { categorizando = it },
                                        onAbrirBloque = { bloqueAbierto = it },
                                        onAbrirFlujo = { titulo, ids ->
                                            flujoAbierto = titulo to ids
                                        },
                                        onAbrirDeuda = { deudaAbierta = it },
                                        onGestionarCategorias = {
                                            gestionandoCategorias = true
                                        },
                                        onRegistrarPago = { destino, valor, origen ->
                                            cuentasVm.registrarPago(destino, valor, origen)
                                        },
                                        onAlternarEnPlazo = cuentasVm::alternarEnPlazo,
                                        onContarSoloEnPlazo = cuentasVm::contarSoloEnPlazo,
                                        pie = {
                                            ResumenDeBolsillosCard(
                                                estado = estadoBolsillos,
                                                onClick = {
                                                    bolsillosVm.periodoActual()
                                                    mostrandoBolsillos = true
                                                },
                                            )
                                        },
                                    )
                                },
                                contenidoAmortizacion = {
                                    SimuladorScreen(
                                        estado = estadoSimulador,
                                        onTipo = simuladorVm::cambiarTipo,
                                        onMeses = simuladorVm::cambiarMeses,
                                        onTopeInteres = simuladorVm::cambiarTopeInteres,
                                        onIngreso = simuladorVm::cambiarIngreso,
                                        onPorcentajeLibre = simuladorVm::cambiarPorcentajeLibre,
                                        onElegirSugerido = simuladorVm::elegirSugerido,
                                        exportar = {
                                            ExportarExcelCard(
                                                estado = estadoExportar,
                                                onExportar = {
                                                    guardarExcel.launch(
                                                        exportarVm.nombreSugerido()
                                                    )
                                                },
                                                onCompartir = {
                                                    exportarVm.compartir(context)
                                                },
                                            )
                                        },
                                    )
                                },
                                onRegistroManual = { mostrarRegistro = true },
                                importando = estadoAmortizacion.importando,
                                mensaje = estadoAmortizacion.mensaje
                                    ?: estadoExportar.mensaje
                                    ?: mensajeCuentas,
                                onMensajeMostrado = {
                                    // Descartar el que ya era null no hace nada,
                                    // así que no hace falta saber cuál se mostró.
                                    amortizacionVm.descartarMensaje()
                                    exportarVm.descartarMensaje()
                                    cuentasVm.descartarMensaje()
                                },
                            )
                        }

                        // Los diálogos sí van encima de esta pantalla, a propósito.
                        estadoAmortizacion.pdfProtegido?.let { pdf ->
                            ContrasenaPdfDialog(
                                nombreArchivo = pdf.nombreArchivo,
                                intentoFallido = pdf.intentoFallido,
                                onCancelar = amortizacionVm::cancelarPdfProtegido,
                                onAbrir = amortizacionVm::abrirPdfConContrasena,
                            )
                        }

                        estadoAmortizacion.seleccionPendiente?.let { pendiente ->
                            ElegirTarjetaDialog(
                                seleccion = pendiente,
                                onElegir = amortizacionVm::confirmarTarjeta,
                                onCancelar = amortizacionVm::cancelarSeleccion,
                            )
                        }

                        // Se busca por id contra el portafolio vivo: la hoja tiene
                        // que seguir al dato si llega un SMS mientras está abierta,
                        // no quedarse con la copia que se dibujó al abrirla.
                        deudaAbierta
                            ?.let { id ->
                                estadoCuentas.resumen.snapshot.obligaciones
                                    .firstOrNull { it.id == id }
                            }
                            ?.let { obligacion ->
                                DetalleDeudaSheet(
                                    detalle = DetalleObligacion(obligacion),
                                    categoria = estadoCuentas.categoria(obligacion.categoriaId),
                                    onCerrar = { deudaAbierta = null },
                                    onCambiarCategoria = {
                                        val movimiento = estadoCuentas.movimientos
                                            .firstOrNull { it.id == obligacion.id }
                                        categorizando = ObjetoACategorizar.Compra(
                                            movimientoId = obligacion.id,
                                            comercio = movimiento?.contraparte
                                                ?: obligacion.descripcion,
                                            categoriaActual = obligacion.categoriaId,
                                        )
                                    },
                                )
                            }

                        bloqueAbierto?.let { ids ->
                            val compras = ids
                                .mapNotNull { estadoCuentas.movimientoPorId[it] }
                                .sortedByDescending { it.valor }
                                .map { m ->
                                    CompraDelBloque(
                                        movimientoId = m.id,
                                        comercio = m.contraparte,
                                        valor = m.valor,
                                        fechaHora = m.fechaHora,
                                        categoriaId = estadoCuentas.categorizador.de(m),
                                    )
                                }

                            ComprasDelBloqueSheet(
                                titulo = "Compras a una cuota",
                                compras = compras,
                                categorias = estadoCuentas.categorias,
                                onCerrar = { bloqueAbierto = null },
                                onElegirCompra = { compra ->
                                    categorizando = ObjetoACategorizar.Compra(
                                        movimientoId = compra.movimientoId,
                                        comercio = compra.comercio,
                                        categoriaActual = compra.categoriaId,
                                    )
                                },
                            )
                        }

                        flujoAbierto?.let { (titulo, ids) ->
                            val movs = ids
                                .mapNotNull { estadoCuentas.movimientoPorId[it] }
                                .sortedByDescending { it.valor }
                                .map { m ->
                                    CompraDelBloque(
                                        movimientoId = m.id,
                                        comercio = m.contraparte,
                                        valor = m.valor,
                                        fechaHora = m.fechaHora,
                                        categoriaId = estadoCuentas.categorizador.de(m),
                                    )
                                }

                            ComprasDelBloqueSheet(
                                titulo = titulo,
                                compras = movs,
                                categorias = estadoCuentas.categorias,
                                onCerrar = { flujoAbierto = null },
                                onElegirCompra = { mov ->
                                    categorizando = ObjetoACategorizar.Compra(
                                        movimientoId = mov.movimientoId,
                                        comercio = mov.comercio,
                                        categoriaActual = mov.categoriaId,
                                    )
                                },
                                sujeto = "movimientos",
                            )
                        }

                        categorizando?.let { objeto ->
                            SelectorCategoriaSheet(
                                objeto = objeto,
                                categorias = estadoCuentas.categorias,
                                onCerrar = { categorizando = null },
                                onElegir = { categoriaId, recordarComercio ->
                                    when (objeto) {
                                        is ObjetoACategorizar.Compra -> cuentasVm.recategorizar(
                                            movimientoId = objeto.movimientoId,
                                            comercio = objeto.comercio,
                                            categoriaId = categoriaId,
                                            recordarComercio = recordarComercio,
                                        )

                                        is ObjetoACategorizar.Producto -> {
                                            estadoCuentas.instrumentos
                                                .firstOrNull {
                                                    it.instrumento.id == objeto.instrumentoId
                                                }
                                                ?.let {
                                                    cuentasVm.categorizarProducto(
                                                        it.instrumento,
                                                        categoriaId,
                                                    )
                                                }
                                        }
                                    }
                                },
                                onCrearCategoria = cuentasVm::crearCategoria,
                            )
                        }

                        if (gestionandoCategorias) {
                            GestionCategoriasSheet(
                                categorias = estadoCuentas.categorias,
                                onCerrar = { gestionandoCategorias = false },
                                onCrear = cuentasVm::crearCategoria,
                                onEliminar = cuentasVm::eliminarCategoria,
                            )
                        }

                        if (mostrarRegistro) {
                            RegistroManualSheet(
                                // Incluye créditos: también se les abona a mano.
                                instrumentos = estadoCuentas.instrumentos
                                    .map { it.instrumento },
                                categorias = estadoCuentas.categorias,
                                onCerrar = { mostrarRegistro = false },
                                onImportarArchivo = {
                                    mostrarRegistro = false
                                    selectorExtracto.launch(TIPOS_EXCEL)
                                },
                                // En el sabor sin SMS el botón ni aparece: sin
                                // permiso de lectura no habría nada que releer.
                                onProcesarSms = if (BuildConfig.SMS_HABILITADO) {
                                    {
                                        mostrarRegistro = false
                                        cuentasVm.procesarSmsRecientes(context)
                                    }
                                } else {
                                    null
                                },
                                onGuardar = { instrumentoId, tipo, valor, descripcion, categoria ->
                                    cuentasVm.registrarManual(
                                        instrumentoId = instrumentoId,
                                        tipo = tipo,
                                        valor = valor,
                                        descripcion = descripcion,
                                        categoriaId = categoria,
                                    )
                                    mostrarRegistro = false
                                },
                                onGuardarPago = { destino, valor, origen ->
                                    cuentasVm.registrarPago(destino, valor, origen)
                                    mostrarRegistro = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    /** Llega cuando comparten un archivo con la app ya abierta. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractoCompartido.value = extraerUris(intent)
    }

    /**
     * Saca el archivo del intent, venga por "Compartir" (SEND) o por abrirlo
     * directamente desde el explorador (VIEW).
     */
    private fun extraerUris(intent: Intent?): List<Uri> = when (intent?.action) {
        Intent.ACTION_SEND ->
            listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            )

        // WhatsApp permite seleccionar varios documentos y mandarlos juntos.
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(
                intent, Intent.EXTRA_STREAM, Uri::class.java,
            ).orEmpty()

        Intent.ACTION_VIEW -> listOfNotNull(intent.data)

        else -> emptyList()
    }
}

/**
 * Envuelve la pantalla con el estado del permiso de SMS.
 *
 * El permiso se pide solo cuando el usuario lo pulsa, no al abrir la app: el
 * diálogo del sistema tiene más sentido después de leer para qué se usa.
 *
 * En el sabor "play" los permisos ni siquiera están en el manifiesto, así que
 * pedirlos devolvería denegado al instante y dejaría un botón muerto en pantalla.
 * Por eso ahí se corta antes: `pedir` no hace nada y la UI se dibuja sin SMS.
 */
@Composable
private fun ConPermisosSms(
    contenido: @Composable (tienePermiso: Boolean, pedir: () -> Unit) -> Unit,
) {
    if (!BuildConfig.SMS_HABILITADO) {
        contenido(false) {}
        return
    }

    val context = LocalContext.current

    var tienePermiso by remember {
        mutableStateOf(
            PERMISOS_SMS.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { resultados ->
        // Solo cuentan los de SMS: negar las notificaciones no debe dejar la
        // captura como si estuviera apagada, porque sigue funcionando.
        tienePermiso = PERMISOS_SMS.all { resultados[it] == true }
    }

    // Quien ya venía usando la captura nunca vuelve a pulsar el botón, así que
    // por ahí no llegaría a pedirse el permiso de notificaciones y los avisos de
    // movimiento no aparecerían nunca —sin error visible, que es lo peor—. Se
    // pide una vez al abrir, y solo si la captura ya está encendida: fuera de ese
    // caso no habría nada que notificar.
    val notificador = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Negarlo no rompe nada: el movimiento se registra igual, sin aviso. */ }

    LaunchedEffect(tienePermiso) {
        if (tienePermiso && faltaElPermisoDeNotificaciones(context)) {
            notificador.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    contenido(tienePermiso) { launcher.launch(PERMISOS_AL_ACTIVAR) }
}

/** Antes de Android 13 el permiso no existe y las notificaciones salen solas. */
private fun faltaElPermisoDeNotificaciones(context: android.content.Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
