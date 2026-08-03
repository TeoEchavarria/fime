package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * SMS del banco que ningún patrón supo interpretar.
 *
 * En vez de descartarlo se guarda crudo: el usuario puede clasificarlo a mano y
 * el texto sirve para calibrar un patrón nuevo. Es la red de seguridad frente a
 * los cambios de formato del banco.
 */
@Entity(tableName = "sms_no_reconocido")
data class SmsNoReconocido(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val remitente: String,

    val cuerpo: String,

    val recibidoEn: Long,

    /** true cuando el usuario ya lo resolvió (lo cargó a mano o lo descartó). */
    val resuelto: Boolean = false,
)
