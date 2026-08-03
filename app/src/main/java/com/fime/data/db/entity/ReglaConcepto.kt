package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * "Los pagos con este concepto siempre son de esta tarjeta".
 *
 * Evita volver a preguntar por cada pago: el concepto del banco se repite mes a
 * mes ("PAGO SUC VIRT TC VISA"), así que basta decidirlo una vez.
 */
@Entity(
    tableName = "regla_concepto",
    foreignKeys = [
        ForeignKey(
            entity = Instrumento::class,
            parentColumns = ["id"],
            childColumns = ["instrumentoId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("instrumentoId")],
)
data class ReglaConcepto(
    /** Concepto normalizado (mayúsculas, sin espacios sobrantes). */
    @PrimaryKey
    val concepto: String,

    val instrumentoId: Long,
) {
    companion object {
        /** Normaliza para que "PAGO SUC VIRT  TC VISA" y su variante coincidan. */
        fun normalizar(descripcion: String): String =
            descripcion.trim().uppercase().replace(Regex("""\s+"""), " ")
    }
}
