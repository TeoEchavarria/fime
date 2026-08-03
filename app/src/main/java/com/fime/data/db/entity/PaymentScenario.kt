package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Escenario "¿qué pasa si abono X al mes?" guardado por el usuario.
 * El cálculo lo hace `AmortizationEngine`; aquí solo se persiste el supuesto.
 */
@Entity(
    tableName = "payment_scenario",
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
data class PaymentScenario(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val instrumentoId: Long,

    val nombre: String,

    /** Monto fijo que el usuario dice que abonaría cada mes. */
    val montoMensual: Double,

    val fechaCreacion: Long = System.currentTimeMillis(),
)
