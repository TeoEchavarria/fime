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

    /** ¿Ya está este mensaje en la bandeja? Evita apilar el mismo texto al reprocesar. */
    @Query("SELECT COUNT(*) FROM sms_no_reconocido WHERE cuerpo = :cuerpo")
    suspend fun contarCon(cuerpo: String): Int

    /**
     * Da por resuelto lo que un patrón nuevo ya entiende.
     *
     * Sin esto la bandeja solo crece: un mensaje guardado cuando el parser no lo
     * cubría se quedaba ahí para siempre aunque después se agregara su patrón, y
     * el contador de pantalla acusaba mensajes que en realidad ya están registrados.
     */
    @Query("UPDATE sms_no_reconocido SET resuelto = 1 WHERE cuerpo = :cuerpo")
    suspend fun marcarResuelto(cuerpo: String)

    @Insert
    suspend fun insertar(sms: SmsNoReconocido): Long

    @Update
    suspend fun actualizar(sms: SmsNoReconocido)

    @Delete
    suspend fun eliminar(sms: SmsNoReconocido)
}
