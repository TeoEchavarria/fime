package com.fime

import android.app.Application
import com.fime.demo.SembradorDemo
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
            if (BuildConfig.DEMO) {
                // Sabor de vitrina: se rellena con datos inventados (que ya
                // incluyen la cuenta de Ahorros) para mostrar la app sin exponer
                // el estado bancario real. Ver SembradorDemo.
                SembradorDemo.sembrar(container)
            } else {
                container.instrumentos.sembrarCuentaPorDefecto()
            }
        }

        // El reloj se mantiene al día mientras la app viva. Si no hay reloj, no
        // hace nada: cada publicación falla en silencio.
        if (!BuildConfig.DEMO) {
            container.reloj.mantenerSincronizado(CoroutineScope(SupervisorJob() + Dispatchers.IO))
        }
    }
}
