package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.Movimiento
import kotlinx.coroutines.flow.Flow

/** Saldo acumulado de un instrumento. Deuda en tarjetas, dinero disponible en cuentas. */
data class SaldoPorInstrumento(
    val instrumentoId: Long,
    val saldo: Double,
)

@Dao
interface MovimientoDao {

    @Query(
        """
        SELECT * FROM movimiento
        WHERE instrumentoId = :instrumentoId
        ORDER BY fechaHora DESC
        """
    )
    fun observarPorInstrumento(instrumentoId: Long): Flow<List<Movimiento>>

    /** Solo para listar en pantalla. Para proyectar deuda usa [observarTodos]. */
    @Query("SELECT * FROM movimiento ORDER BY fechaHora DESC LIMIT :limite")
    fun observarRecientes(limite: Int = 50): Flow<List<Movimiento>>

    /**
     * Todos los movimientos, sin truncar.
     *
     * Proyectar deuda **no** puede partir de una lista "reciente": una compra
     * diferida a 36 meses hecha hace dos años sigue cobrando su cuota y define el
     * plazo, pero cae fuera de cualquier tope por fecha. Lo que no se reconoce
     * como diferido se cuenta como exigible en el próximo corte, así que truncar
     * infla la cuota del mes.
     *
     * Cuando el panel principal truncaba a 200 y el simulador a 500, las dos
     * pantallas mostraban $4M y $1M para la misma deuda.
     */
    @Query("SELECT * FROM movimiento ORDER BY fechaHora DESC")
    fun observarTodos(): Flow<List<Movimiento>>

    /** Lo mismo que [observarTodos], de una vez: para armar un resumen puntual. */
    @Query("SELECT * FROM movimiento ORDER BY fechaHora DESC")
    suspend fun todos(): List<Movimiento>

    @Query("SELECT * FROM movimiento WHERE id = :id")
    suspend fun porId(id: Long): Movimiento?

    @Query(
        """
        SELECT * FROM movimiento
        WHERE instrumentoId = :instrumentoId
          AND fechaHora BETWEEN :desde AND :hasta
        ORDER BY fechaHora DESC
        """
    )
    fun observarEnRango(instrumentoId: Long, desde: Long, hasta: Long): Flow<List<Movimiento>>

    /**
     * Saldo acumulado del instrumento.
     *
     * El CASE replica en SQL la lógica de [com.fime.data.db.entity.TipoMovimiento.signo]:
     * en tarjetas suma la deuda (compras, avances, cargos) y resta los abonos;
     * en cuentas suma las entradas y resta las salidas.
     * Si se agrega un TipoMovimiento nuevo hay que actualizar ambos lugares.
     */
    @Query(
        """
        SELECT COALESCE(SUM(
            CASE WHEN tipo IN ('COMPRA', 'AVANCE', 'CARGO', 'TRANSFERENCIA_ENTRADA', 'OTRO')
                 THEN valor
                 ELSE -valor
            END
        ), 0.0)
        FROM movimiento
        WHERE instrumentoId = :instrumentoId
        """
    )
    fun observarSaldo(instrumentoId: Long): Flow<Double>

    /**
     * Saldo de todos los instrumentos en una sola consulta, para no abrir un Flow
     * por tarjeta al pintar el dashboard.
     */
    @Query(
        """
        SELECT instrumentoId, COALESCE(SUM(
            CASE WHEN tipo IN ('COMPRA', 'AVANCE', 'CARGO', 'TRANSFERENCIA_ENTRADA', 'OTRO')
                 THEN valor
                 ELSE -valor
            END
        ), 0.0) AS saldo
        FROM movimiento
        GROUP BY instrumentoId
        """
    )
    fun observarSaldos(): Flow<List<SaldoPorInstrumento>>

    /** Total gastado (solo cargos, sin abonos) en un rango. Para el resumen del mes. */
    @Query(
        """
        SELECT COALESCE(SUM(valor), 0.0) FROM movimiento
        WHERE instrumentoId = :instrumentoId
          AND tipo IN ('COMPRA', 'AVANCE', 'CARGO', 'TRANSFERENCIA_SALIDA')
          AND fechaHora BETWEEN :desde AND :hasta
        """
    )
    fun observarEgresosEnRango(instrumentoId: Long, desde: Long, hasta: Long): Flow<Double>

    /** Soporte de de-duplicación: ¿ya existe este movimiento? */
    @Query("SELECT * FROM movimiento WHERE huellaDedup = :huella LIMIT 1")
    suspend fun porHuella(huella: String): Movimiento?

    @Query("SELECT * FROM movimiento WHERE huellaDedup IN (:huellas)")
    suspend fun porHuellas(huellas: List<String>): List<Movimiento>

    /**
     * Lo ya guardado de esos productos, en orden estable.
     *
     * Hace falta para la de-duplicación por fecha: la huella primaria de una fila
     * con autorización no permite reconocer la misma compra llegando sin ella.
     */
    @Query("SELECT * FROM movimiento WHERE instrumentoId IN (:instrumentos) ORDER BY id")
    suspend fun deInstrumentos(instrumentos: List<Long>): List<Movimiento>

    /** Ignora el duplicado en vez de fallar: la huella tiene índice y el SMS puede repetirse. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertar(movimiento: Movimiento): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertarTodos(movimientos: List<Movimiento>): List<Long>

    @Update
    suspend fun actualizar(movimiento: Movimiento)

    @Update
    suspend fun actualizarTodos(movimientos: List<Movimiento>)

    /**
     * Marca en qué se fue esta compra.
     *
     * Va por id y no por entidad completa para no arrastrar el resto de la fila:
     * la pantalla que recategoriza solo conoce la compra dibujada, que puede
     * haber quedado atrás de lo guardado.
     */
    @Query("UPDATE movimiento SET categoriaId = :categoriaId WHERE id = :id")
    suspend fun asignarCategoria(id: Long, categoriaId: Long)

    /** Anota dónde se hizo un movimiento ya guardado. */
    @Query(
        """
        UPDATE movimiento
        SET latitud = :latitud, longitud = :longitud, precisionMetros = :precisionMetros
        WHERE id = :id
        """
    )
    suspend fun guardarUbicacion(id: Long, latitud: Double, longitud: Double, precisionMetros: Double)

    /** Olvida todas las ubicaciones guardadas. Los movimientos quedan intactos. */
    @Query("UPDATE movimiento SET latitud = NULL, longitud = NULL, precisionMetros = NULL")
    suspend fun borrarUbicaciones()

    @Delete
    suspend fun eliminar(movimiento: Movimiento)

    @Query("DELETE FROM movimiento WHERE statementId = :statementId")
    suspend fun eliminarPorStatement(statementId: Long)

    @Query("DELETE FROM movimiento WHERE instrumentoId = :instrumentoId")
    suspend fun eliminarPorInstrumento(instrumentoId: Long)

}
