package com.fime.di

import android.content.Context
import com.fime.data.db.FimeDatabase
import com.fime.data.repo.CategoriaRepository
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository

/**
 * Inyección de dependencias manual.
 *
 * El proyecto es pequeño y esto evita el peso de Hilt (plugin, KSP extra, anotaciones).
 * Si más adelante crece, migrar a Hilt es directo porque los repositorios ya son
 * clases con constructor explícito.
 */
class AppContainer(context: Context) {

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

    val smsNoReconocidoDao by lazy { db.smsNoReconocidoDao() }

    val reglasConcepto by lazy { db.reglaConceptoDao() }
}
