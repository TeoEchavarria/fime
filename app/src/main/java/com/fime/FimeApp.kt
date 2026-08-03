package com.fime

import android.app.Application
import com.fime.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FimeApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        // La cuenta de Ahorros debe existir desde el primer arranque. Va fuera del
        // hilo principal porque abre la base de datos.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            container.instrumentos.sembrarCuentaPorDefecto()
        }
    }
}
