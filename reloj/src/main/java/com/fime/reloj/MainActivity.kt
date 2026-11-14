package com.fime.reloj

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.onEach
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repositorio = RepositorioReloj(this)

        setContent {
            TemaFime {
                var cargado by remember { mutableStateOf(false) }
                // «Cargado» es la primera lectura de la capa de datos, no el fin del
                // pedido al teléfono: si no, se ve «abre Fime…» un instante en cada apertura.
                val resumen by remember { repositorio.resumen().onEach { cargado = true } }
                    .collectAsState(initial = null)
                var atras by remember { mutableIntStateOf(0) }
                val navegador = rememberSwipeDismissableNavController()

                // Al abrir se pide un resumen fresco: sin esto, si el teléfono estuvo
                // lejos, se verían cifras de hace horas sin saberlo.
                LaunchedEffect(Unit) { repositorio.pedirAlTelefono() }

                PedirPermisoDeAvisos()

                SwipeDismissableNavHost(navController = navegador, startDestination = "lista") {
                    composable("lista") {
                        PantallaResumen(
                            resumen = resumen,
                            cargado = cargado,
                            atras = atras,
                            onAtras = { atras = (atras + it).coerceIn(0, MAX_ATRAS) },
                            onAbrir = { navegador.navigate("bolsillo/$it") },
                        )
                    }
                    composable("bolsillo/{id}") { entrada ->
                        val id = entrada.arguments?.getString("id")?.toLongOrNull()
                        val bolsillo = resumen?.bolsillos?.firstOrNull { it.id == id }
                        PantallaDetalle(
                            bolsillo = bolsillo,
                            atras = atras,
                            onAtras = { atras = (atras + it).coerceIn(0, MAX_ATRAS) },
                        )
                    }
                }
            }
        }
    }

    private companion object {
        /** Los periodos publicados por el teléfono son 6: del 0 (vigente) al 5. */
        const val MAX_ATRAS = com.fime.protocolo.Protocolo.PERIODOS_PUBLICADOS - 1
    }
}

/** Android 13+ pide permiso para notificar; se pide una vez, al abrir la app. */
@Composable
private fun PedirPermisoDeAvisos() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val lanzador = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { lanzador.launch(Manifest.permission.POST_NOTIFICATIONS) }
}
