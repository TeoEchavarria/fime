package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Naturaleza del movimiento. Determina el signo con el que afecta al instrumento.
 */
enum class TipoMovimiento {
    /** Compra con tarjeta de crédito. Aumenta la deuda. */
    COMPRA,

    /** Avance de efectivo. Aumenta la deuda. */
    AVANCE,

    /** Pago o abono a la tarjeta. Reduce la deuda. */
    ABONO,

    /** Intereses, cuota de manejo, seguros. Aumenta la deuda. */
    CARGO,

    /** Transferencia saliente desde una cuenta. Reduce el saldo. */
    TRANSFERENCIA_SALIDA,

    /** Consignación entrante a una cuenta. Aumenta el saldo. */
    TRANSFERENCIA_ENTRADA,

    OTRO;

    /**
     * Signo con el que el movimiento afecta el saldo del instrumento.
     * En tarjetas el "saldo" es la deuda: compras suman, abonos restan.
     * En cuentas es el dinero disponible: entradas suman, salidas restan.
     */
    val signo: Int
        get() = when (this) {
            COMPRA, AVANCE, CARGO, TRANSFERENCIA_ENTRADA -> 1
            ABONO, TRANSFERENCIA_SALIDA -> -1
            OTRO -> 1
        }
}

/** De dónde salió el registro. */
enum class FuenteMovimiento {
    SMS,
    EXTRACTO,
    MANUAL,
}

/**
 * Una transacción individual sobre un [Instrumento].
 *
 * Puede llegar por SMS (en tiempo real, con pocos datos) o por importación del
 * extracto (en diferido, con cuotas e intereses). La de-duplicación evita que el
 * mismo gasto se cuente dos veces cuando llega por ambas vías.
 */
@Entity(
    tableName = "movimiento",
    foreignKeys = [
        ForeignKey(
            entity = Instrumento::class,
            parentColumns = ["id"],
            childColumns = ["instrumentoId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Statement::class,
            parentColumns = ["id"],
            childColumns = ["statementId"],
            onDelete = ForeignKey.SET_NULL,
        ),
        // `categoriaId` va sin clave foránea a propósito: añadirla obligaría a
        // recrear la tabla en la migración, y `movimiento` guarda el histórico
        // que el usuario no puede volver a capturar. La integridad la mantiene
        // CategoriaRepository, que reasigna a Varios antes de borrar.
    ],
    indices = [
        Index("instrumentoId"),
        Index("statementId"),
        Index("categoriaId"),
        Index("fechaHora"),
        // ÚNICO a propósito: es lo que hace que INSERT OR IGNORE descarte
        // el movimiento que ya había entrado por SMS al importar el extracto.
        Index(value = ["huellaDedup"], unique = true),
    ],
)
data class Movimiento(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val instrumentoId: Long,

    /** Extracto al que pertenece, si vino de una importación. */
    val statementId: Long? = null,

    val tipo: TipoMovimiento,

    /** Momento del movimiento, en epoch millis (UTC). */
    val fechaHora: Long,

    /** Valor absoluto siempre positivo. El signo lo aporta [TipoMovimiento.signo]. */
    val valor: Double,

    val moneda: String = "COP",

    /** Comercio, beneficiario, llave o cuenta destino, según el tipo. */
    val contraparte: String,

    /**
     * En qué se fue este gasto.
     *
     * Null significa "todavía nadie lo ha decidido": la categoría se resuelve al
     * vuelo con el clasificador, así que las compras que ya estaban guardadas
     * quedan clasificadas sin tener que reescribir la tabla. Se llena solo
     * cuando el usuario corrige a mano, y entonces manda sobre el clasificador.
     */
    val categoriaId: Long? = null,

    /** Número de autorización del banco. Presente en compras y en el extracto. */
    val numeroAutorizacion: String? = null,

    // --- Diferido a cuotas (solo tarjetas, viene del extracto) ---

    /** Cuota actual de "5/36". */
    val cuotaActual: Int? = null,

    /** Total de cuotas de "5/36". */
    val cuotaTotal: Int? = null,

    val valorCuota: Double? = null,

    val interesMensual: Double? = null,

    val interesAnual: Double? = null,

    val saldoPendiente: Double? = null,

    // --- Trazabilidad ---

    val fuente: FuenteMovimiento,

    /** Texto original del SMS, para poder reprocesar si mejora el parser. */
    val rawSms: String? = null,

    /**
     * Clave de de-duplicación derivada de fecha+valor+instrumento (y autorización
     * cuando existe). Permite detectar que un movimiento del extracto ya había
     * entrado por SMS. Ver `Deduplicator`.
     *
     * Se deja vacía al construir: `MovimientoRepository` la calcula y la sobrescribe
     * siempre antes de insertar, para que no dependa de que cada llamador la arme bien.
     */
    val huellaDedup: String = "",

    /** true cuando el movimiento fue confirmado contra un extracto. */
    val conciliado: Boolean = false,

    // --- Dónde se hizo (opcional, solo en lo que se registra desde ahora) ---

    /**
     * Latitud y longitud del teléfono al registrar el movimiento. Sirven para
     * sugerir la categoría por lugar: lo que se paga en un mismo sitio suele ser lo
     * mismo. Null en lo importado de extractos —no se puede saber dónde se hizo— y
     * cuando el usuario no activó la ubicación. Nunca sale del teléfono ni va al
     * Excel exportado.
     */
    val latitud: Double? = null,
    val longitud: Double? = null,

    /**
     * Radio de incertidumbre del fix, en metros: «estoy a menos de esto de aquí».
     * Importa tanto como el punto, porque dos fixes de 5 m se pueden comparar a
     * 15 m y dos de 60 m no.
     */
    val precisionMetros: Double? = null,
) {
    val tieneUbicacion: Boolean get() = latitud != null && longitud != null
}
