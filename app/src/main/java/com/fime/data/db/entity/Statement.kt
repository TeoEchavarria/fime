package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Un extracto (corte mensual) de una tarjeta de crédito.
 *
 * Los campos replican el encabezado del extracto de Bancolombia: es la fuente de
 * verdad para el pago mínimo, los intereses causados y el saldo sobre el que se
 * calcula la amortización.
 */
@Entity(
    tableName = "statement",
    foreignKeys = [
        ForeignKey(
            entity = Instrumento::class,
            parentColumns = ["id"],
            childColumns = ["instrumentoId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("instrumentoId"),
        Index(value = ["instrumentoId", "periodoFin"], unique = true),
    ],
)
data class Statement(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val instrumentoId: Long,

    /** Inicio del periodo facturado, epoch millis. */
    val periodoInicio: Long,

    /** Fin del periodo facturado (fecha de corte), epoch millis. */
    val periodoFin: Long,

    /** Fecha límite de pago, epoch millis. */
    val pagarAntesDe: Long,

    val pagoMinimo: Double,

    val pagoTotal: Double,

    val saldoAnterior: Double = 0.0,

    val comprasDelMes: Double = 0.0,

    val interesesCorrientes: Double = 0.0,

    val interesesMora: Double = 0.0,

    val otrosCargos: Double = 0.0,

    val pagosAbonos: Double = 0.0,

    val cupoDisponible: Double? = null,

    val fuente: FuenteMovimiento = FuenteMovimiento.EXTRACTO,

    /** Nombre del archivo importado, para trazabilidad. */
    val archivoOrigen: String? = null,

    /**
     * Deuda en otra moneda, sin convertir.
     *
     * Una Amex con cupo en dolares se paga por separado en cada moneda: pasar los
     * dolares a pesos daria una cifra que el banco no cobra.
     */
    val saldoOtraMoneda: Double? = null,
    val otraMoneda: String? = null,

    /**
     * Deuda total al corte: lo que costaría cancelar el producto hoy.
     *
     * En la tarjeta coincide con [pagoTotal]. En un crédito NO: allí [pagoTotal]
     * es la cuota fija del mes ($467.188) mientras que la deuda es el "SALDO DE
     * CRÉDITO" ($21.851.648). Tener el campo aparte evita confundir una con otra.
     */
    val saldoTotal: Double? = null,

    // --- Campos propios de un crédito con cuota fija ---

    /**
     * Capital pendiente. En un crédito es distinto del total a pagar (que incluye
     * intereses y seguros del mes) y es la base sobre la que se amortiza.
     */
    val saldoCapital: Double? = null,

    /** Número de cuota dentro del plan de pagos. */
    val cuotaNumero: Int? = null,
)
