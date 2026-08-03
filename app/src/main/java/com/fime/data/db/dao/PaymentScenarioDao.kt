package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.PaymentScenario
import kotlinx.coroutines.flow.Flow

@Dao
interface PaymentScenarioDao {

    @Query("SELECT * FROM payment_scenario WHERE instrumentoId = :instrumentoId ORDER BY fechaCreacion DESC")
    fun observarPorInstrumento(instrumentoId: Long): Flow<List<PaymentScenario>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertar(escenario: PaymentScenario): Long

    @Update
    suspend fun actualizar(escenario: PaymentScenario)

    @Delete
    suspend fun eliminar(escenario: PaymentScenario)
}
