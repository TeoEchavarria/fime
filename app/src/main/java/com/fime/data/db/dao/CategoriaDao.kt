package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.ReglaCategoria
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoriaDao {

    @Query("SELECT * FROM categoria ORDER BY orden, nombre")
    fun observarTodas(): Flow<List<Categoria>>

    /** Lectura de una vez, para quien arma un resumen y no necesita seguir cambios. */
    @Query("SELECT * FROM categoria ORDER BY orden, nombre")
    suspend fun todas(): List<Categoria>

    @Query("SELECT * FROM regla_categoria")
    suspend fun reglas(): List<ReglaCategoria>

    @Query("SELECT COALESCE(MAX(orden), -1) FROM categoria")
    suspend fun ultimoOrden(): Int

    @Query("SELECT * FROM categoria WHERE nombre = :nombre LIMIT 1")
    suspend fun porNombre(nombre: String): Categoria?

    /** Ignora el duplicado: las cuatro base se siembran en cada arranque sin efecto. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertar(categoria: Categoria): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertarTodas(categorias: List<Categoria>)

    @Update
    suspend fun actualizar(categoria: Categoria)

    /** Las base no se borran: `Varios` es el destino de todo lo no clasificado. */
    @Query("DELETE FROM categoria WHERE id = :id AND esBase = 0")
    suspend fun eliminar(id: Long)

    /** Devuelve al cajón por defecto lo que apuntaba a una categoría que se va. */
    @Query("UPDATE movimiento SET categoriaId = :destino WHERE categoriaId = :id")
    suspend fun reasignarMovimientos(id: Long, destino: Long)

    @Query("UPDATE instrumento SET categoriaId = :destino WHERE categoriaId = :id")
    suspend fun reasignarInstrumentos(id: Long, destino: Long)

    // --- Reglas por comercio ---

    @Query("SELECT * FROM regla_categoria")
    fun observarReglas(): Flow<List<ReglaCategoria>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarRegla(regla: ReglaCategoria)

    @Query("DELETE FROM regla_categoria WHERE comercio = :comercio")
    suspend fun olvidarRegla(comercio: String)
}
