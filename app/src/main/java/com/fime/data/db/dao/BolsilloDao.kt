package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.Bolsillo
import kotlinx.coroutines.flow.Flow

@Dao
interface BolsilloDao {

    @Query("SELECT * FROM bolsillo ORDER BY orden, nombre")
    fun observarTodos(): Flow<List<Bolsillo>>

    @Query("SELECT * FROM bolsillo ORDER BY orden, nombre")
    suspend fun todos(): List<Bolsillo>

    @Query("SELECT * FROM bolsillo WHERE nombre = :nombre LIMIT 1")
    suspend fun porNombre(nombre: String): Bolsillo?

    @Query("SELECT COALESCE(MAX(orden), -1) FROM bolsillo")
    suspend fun ultimoOrden(): Int

    /** Ignora el nombre repetido: dos bolsillos iguales harían ilegible el resumen. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertar(bolsillo: Bolsillo): Long

    @Update
    suspend fun actualizar(bolsillo: Bolsillo)

    @Query("DELETE FROM bolsillo WHERE id = :id")
    suspend fun eliminar(id: Long)

    /** Las categorías del bolsillo que se va dejan de contar para alguno. */
    @Query("UPDATE categoria SET bolsilloId = NULL WHERE bolsilloId = :id")
    suspend fun soltarCategorias(id: Long)

    @Query("UPDATE categoria SET bolsilloId = :bolsilloId WHERE id = :categoriaId")
    suspend fun asignarCategoria(categoriaId: Long, bolsilloId: Long?)
}
