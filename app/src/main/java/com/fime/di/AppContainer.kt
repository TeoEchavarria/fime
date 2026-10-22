package com.fime.di

import android.content.Context
import com.fime.data.db.FimeDatabase
import com.fime.data.repo.BolsilloRepository
import com.fime.data.repo.CategoriaRepository
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.reloj.PuenteReloj
import com.fime.reloj.ServicioReloj
import com.fime.ubicacion.LocalizadorDeGasto
import com.fime.ubicacion.PreferenciasUbicacion
import com.fime.ubicacion.Ubicacion

/**
 * Inyección de dependencias manual.
 *
 * El proyecto es pequeño y esto evita el peso de Hilt (plugin, KSP extra, anotaciones).
 * Si más adelante crece, migrar a Hilt es directo porque los repositorios ya son
 * clases con constructor explícito.
 */
class AppContainer(context: Context) {

    private val contexto = context.applicationContext

    private val db: FimeDatabase = FimeDatabase.obtener(context)

    val instrumentos: InstrumentoRepository by lazy {
        InstrumentoRepository(db.instrumentoDao())
    }

    val movimientos: MovimientoRepository by lazy {
        MovimientoRepository(db.movimientoDao())
    }

    val statements: StatementRepository by lazy {
        StatementRepository(db.statementDao(), db.paymentScenarioDao())
    }

    val categorias: CategoriaRepository by lazy {
        CategoriaRepository(db.categoriaDao(), db.movimientoDao())
    }

    val bolsillos: BolsilloRepository by lazy {
        BolsilloRepository(db.bolsilloDao())
    }

    /** Todo lo que Fime le dice al reloj: el resumen de bolsillos y el aviso de cada movimiento. */
    val reloj: ServicioReloj by lazy {
        ServicioReloj(
            puente = PuenteReloj(contexto),
            movimientos = db.movimientoDao(),
            categorias = db.categoriaDao(),
            bolsillos = db.bolsilloDao(),
            instrumentos = instrumentos,
        )
    }

    /**
     * Dónde está el usuario ahora, o null si no activó guardar la ubicación (o no hay
     * permiso o señal). Es lo que consultan el registro de SMS y el manual.
     */
    suspend fun ubicacionDelGasto(): Ubicacion? =
        if (PreferenciasUbicacion.activada(contexto)) LocalizadorDeGasto.capturar(contexto) else null

    val smsNoReconocidoDao by lazy { db.smsNoReconocidoDao() }

    /** Ingreso y margen libre que el usuario puso para armar sus planes de pago. */
    val preferenciasPlan by lazy { com.fime.ui.simulador.PreferenciasPlan(contexto) }

    val reglasConcepto by lazy { db.reglaConceptoDao() }
}
