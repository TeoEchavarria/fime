package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.TipoInstrumento
import kotlinx.coroutines.flow.Flow

@Dao
interface InstrumentoDao {

    @Query("SELECT * FROM instrumento WHERE activa = 1 ORDER BY tipo, alias")
    fun observarActivos(): Flow<List<Instrumento>>

    @Query("SELECT * FROM instrumento WHERE tipo = :tipo AND activa = 1 ORDER BY alias")
    fun observarPorTipo(tipo: TipoInstrumento): Flow<List<Instrumento>>

    @Query("SELECT * FROM instrumento WHERE id = :id")
    fun observarPorId(id: Long): Flow<Instrumento?>

    @Query("SELECT * FROM instrumento WHERE id = :id")
    suspend fun porId(id: Long): Instrumento?

    /**
     * Busca el instrumento que corresponde a un SMS. El banco solo entrega los
     * últimos 4 dígitos, y el tipo se deduce del texto ("T.Cred" vs "cuenta").
     */
    @Query("SELECT * FROM instrumento WHERE last4 = :last4 AND tipo = :tipo LIMIT 1")
    suspend fun porLast4(last4: String, tipo: TipoInstrumento): Instrumento?

    @Query("SELECT * FROM instrumento WHERE esPredeterminada = 1 LIMIT 1")
    suspend fun predeterminada(): Instrumento?

    @Query("SELECT COUNT(*) FROM instrumento")
    suspend fun contar(): Int

    @Query("SELECT * FROM instrumento WHERE pendienteDeNombrar = 1")
    fun observarPendientesDeNombrar(): Flow<List<Instrumento>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertar(instrumento: Instrumento): Long

    @Update
    suspend fun actualizar(instrumento: Instrumento)

    @Delete
    suspend fun eliminar(instrumento: Instrumento)
}
