package com.fime.data.repo

import com.fime.data.db.dao.PaymentScenarioDao
import com.fime.data.db.dao.InteresesPorInstrumento
import com.fime.data.db.dao.StatementDao
import com.fime.data.db.entity.PaymentScenario
import com.fime.data.db.entity.Statement
import kotlinx.coroutines.flow.Flow

class StatementRepository(
    private val statementDao: StatementDao,
    private val escenarioDao: PaymentScenarioDao,
) {

    fun observarPorInstrumento(instrumentoId: Long): Flow<List<Statement>> =
        statementDao.observarPorInstrumento(instrumentoId)

    /** El corte vigente: de aquí salen el pago mínimo y el saldo a amortizar. */
    fun observarUltimo(instrumentoId: Long): Flow<Statement?> =
        statementDao.observarUltimo(instrumentoId)

    suspend fun ultimo(instrumentoId: Long): Statement? = statementDao.ultimo(instrumentoId)

    fun observarInteresesAcumulados(instrumentoId: Long): Flow<Double> =
        statementDao.observarInteresesAcumulados(instrumentoId)

    fun observarUltimos(): Flow<List<Statement>> = statementDao.observarUltimos()

    /** Todos los cortes, que es lo que exige la vista mes a mes. */
    fun observarTodos(): Flow<List<Statement>> = statementDao.observarTodos()

    fun observarInteresesPorInstrumento(): Flow<List<InteresesPorInstrumento>> =
        statementDao.observarInteresesPorInstrumento()

    suspend fun yaImportado(instrumentoId: Long, periodoFin: Long): Boolean =
        statementDao.porCorte(instrumentoId, periodoFin) != null

    suspend fun insertar(statement: Statement): Long = statementDao.insertar(statement)

    suspend fun eliminar(statement: Statement) = statementDao.eliminar(statement)

    suspend fun eliminarTodosDe(instrumentoId: Long) =
        statementDao.eliminarPorInstrumento(instrumentoId)

    // --- Escenarios de pago ---

    fun observarEscenarios(instrumentoId: Long): Flow<List<PaymentScenario>> =
        escenarioDao.observarPorInstrumento(instrumentoId)

    suspend fun guardarEscenario(escenario: PaymentScenario): Long =
        escenarioDao.insertar(escenario)

    suspend fun eliminarEscenario(escenario: PaymentScenario) = escenarioDao.eliminar(escenario)
}
