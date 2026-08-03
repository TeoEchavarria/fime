package com.fime.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.fime.ui.theme.AcentoAccion
import com.fime.ui.theme.SobreAcentoAccion

/** Los dos destinos del menú. El botón central no es un destino: abre el registro manual. */
enum class Destino(val etiqueta: String, val icono: ImageVector) {
    CUENTAS("Cuentas", Icons.Filled.CreditCard),
    AMORTIZACION("Simulador", Icons.Filled.TrendingDown),
}

private val TAMANO_FAB = 76.dp

/** La mitad que sobresale por encima de la barra. */
private val SALIENTE_FAB = TAMANO_FAB / 2

/**
 * Estructura de la app: dos pestañas y un botón circular central para registrar
 * un movimiento a mano cuando no llegó por SMS ni está en el extracto.
 *
 * El botón se dibuja dentro de la propia barra inferior (no como FAB del Scaffold)
 * para que quede montado sobre su borde superior: la mitad de abajo dentro de la
 * barra y la de arriba por fuera. Así resalta pero se lee como parte del menú.
 *
 * El progreso y el resultado de una importación se muestran aquí y no dentro de
 * una pestaña: el extracto se adjunta desde el botón central, que existe en las
 * dos, así que el aviso tiene que seguir al usuario esté donde esté.
 */
@Composable
fun FimeNavHost(
    destino: Destino,
    onDestino: (Destino) -> Unit,
    contenidoCuentas: @Composable () -> Unit,
    contenidoAmortizacion: @Composable () -> Unit,
    onRegistroManual: () -> Unit,
    importando: Boolean = false,
    mensaje: String? = null,
    onMensajeMostrado: () -> Unit = {},
) {
    val avisos = remember { SnackbarHostState() }

    LaunchedEffect(mensaje) {
        mensaje ?: return@LaunchedEffect
        avisos.showSnackbar(mensaje)
        // Se descarta al cerrarse para que el mismo texto pueda volver a salir
        // en la siguiente importación.
        onMensajeMostrado()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(avisos) },
        bottomBar = {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                // La barra baja media altura de botón para dejarle sitio arriba.
                NavigationBar(modifier = Modifier.padding(top = SALIENTE_FAB)) {
                    NavigationBarItem(
                        selected = destino == Destino.CUENTAS,
                        onClick = { onDestino(Destino.CUENTAS) },
                        icon = { Icon(Destino.CUENTAS.icono, contentDescription = null) },
                        label = { Text(Destino.CUENTAS.etiqueta) },
                    )

                    // Hueco central: debajo queda la mitad inferior del botón.
                    Spacer(Modifier.weight(1f))

                    NavigationBarItem(
                        selected = destino == Destino.AMORTIZACION,
                        onClick = { onDestino(Destino.AMORTIZACION) },
                        icon = { Icon(Destino.AMORTIZACION.icono, contentDescription = null) },
                        label = { Text(Destino.AMORTIZACION.etiqueta) },
                    )
                }

                // Se dibuja después que la barra para quedar por encima de ella.
                FloatingActionButton(
                    onClick = onRegistroManual,
                    shape = CircleShape,
                    containerColor = AcentoAccion,
                    contentColor = SobreAcentoAccion,
                    elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp),
                    modifier = Modifier.size(TAMANO_FAB),
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = "Registrar movimiento manual",
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (destino) {
                Destino.CUENTAS -> contenidoCuentas()
                Destino.AMORTIZACION -> contenidoAmortizacion()
            }

            // Leer un extracto tarda: sin esta barra el usuario no sabe si pasó algo.
            if (importando) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                )
            }
        }
    }
}
