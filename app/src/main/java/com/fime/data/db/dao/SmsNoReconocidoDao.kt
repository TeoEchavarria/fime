package com.fime.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.fime.data.db.entity.SmsNoReconocido
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsNoReconocidoDao {

    @Query("SELECT * FROM sms_no_reconocido WHERE resuelto = 0 ORDER BY recibidoEn DESC")
    fun observarPendientes(): Flow<List<SmsNoReconocido>>

    @Query("SELECT COUNT(*) FROM sms_no_reconocido WHERE resuelto = 0")
    fun contarPendientes(): Flow<Int>

    @Insert
    suspend fun insertar(sms: SmsNoReconocido): Long

    @Update
    suspend fun actualizar(sms: SmsNoReconocido)

    @Delete
    suspend fun eliminar(sms: SmsNoReconocido)
}
