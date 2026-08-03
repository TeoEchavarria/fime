package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.fime.data.db.entity.ReglaConcepto

@Dao
interface ReglaConceptoDao {

    @Query("SELECT * FROM regla_concepto WHERE concepto = :concepto LIMIT 1")
    suspend fun porConcepto(concepto: String): ReglaConcepto?

    @Query("SELECT * FROM regla_concepto")
    suspend fun todas(): List<ReglaConcepto>

    /** Cambiar de opinión sobre un concepto simplemente reemplaza la regla. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardar(regla: ReglaConcepto)

    @Query("DELETE FROM regla_concepto WHERE concepto = :concepto")
    suspend fun borrar(concepto: String)
}
