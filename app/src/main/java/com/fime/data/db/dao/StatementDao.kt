package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.Statement
import kotlinx.coroutines.flow.Flow

/** Intereses acumulados de un instrumento. */
data class InteresesPorInstrumento(
    val instrumentoId: Long,
    val intereses: Double,
)

@Dao
interface StatementDao {

    @Query("SELECT * FROM statement WHERE instrumentoId = :instrumentoId ORDER BY periodoFin DESC")
    fun observarPorInstrumento(instrumentoId: Long): Flow<List<Statement>>

    /** El corte más reciente: es la base para el pago mínimo y la amortización. */
    @Query(
        """
        SELECT * FROM statement
        WHERE instrumentoId = :instrumentoId
        ORDER BY periodoFin DESC
        LIMIT 1
        """
    )
    fun observarUltimo(instrumentoId: Long): Flow<Statement?>

    @Query(
        """
        SELECT * FROM statement
        WHERE instrumentoId = :instrumentoId
        ORDER BY periodoFin DESC
        LIMIT 1
        """
    )
    suspend fun ultimo(instrumentoId: Long): Statement?

    /** Detecta si un extracto de ese mismo corte ya fue importado. */
    @Query("SELECT * FROM statement WHERE instrumentoId = :instrumentoId AND periodoFin = :periodoFin LIMIT 1")
    suspend fun porCorte(instrumentoId: Long, periodoFin: Long): Statement?

    /**
     * El último extracto de cada instrumento, en una sola consulta.
     * Evita abrir un Flow por tarjeta para armar el resumen del inicio.
     */
    @Query(
        """
        SELECT s.* FROM statement s
        INNER JOIN (
            SELECT instrumentoId, MAX(periodoFin) AS corte
            FROM statement GROUP BY instrumentoId
        ) u ON s.instrumentoId = u.instrumentoId AND s.periodoFin = u.corte
        """
    )
    fun observarUltimos(): Flow<List<Statement>>

    /**
     * Todos los extractos importados.
     *
     * La vista mensual los necesita completos, no solo el último: para decir qué
     * exigía el banco en marzo hay que tener el extracto de marzo, y
     * [observarUltimos] solo devuelve el más reciente de cada producto.
     */
    @Query("SELECT * FROM statement ORDER BY periodoFin DESC")
    fun observarTodos(): Flow<List<Statement>>

    /** Intereses acumulados por instrumento, para el total pagado. */
    @Query(
        """
        SELECT instrumentoId, COALESCE(SUM(interesesCorrientes + interesesMora), 0.0) AS intereses
        FROM statement GROUP BY instrumentoId
        """
    )
    fun observarInteresesPorInstrumento(): Flow<List<InteresesPorInstrumento>>

    /** Suma histórica de intereses: "cuánto llevo pagado de interés". */
    @Query(
        """
        SELECT COALESCE(SUM(interesesCorrientes + interesesMora), 0.0)
        FROM statement WHERE instrumentoId = :instrumentoId
        """
    )
    fun observarInteresesAcumulados(instrumentoId: Long): Flow<Double>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertar(statement: Statement): Long

    @Update
    suspend fun actualizar(statement: Statement)

    @Delete
    suspend fun eliminar(statement: Statement)

    @Query("DELETE FROM statement WHERE instrumentoId = :instrumentoId")
    suspend fun eliminarPorInstrumento(instrumentoId: Long)
}
