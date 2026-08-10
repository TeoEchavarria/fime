package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Tipo de producto financiero. El SMS de Bancolombia reporta tanto compras con
 * tarjeta de crédito como transferencias desde cuentas, así que el modelo cubre ambos.
 */
enum class TipoInstrumento {
    TARJETA_CREDITO,
    CUENTA,

    /** Préstamo con cuota fija: crédito de consumo, libre inversión, vehículo. */
    CREDITO,
}

/**
 * Un producto del banco: una tarjeta de crédito o una cuenta.
 *
 * Se identifica frente a los SMS por [last4] (los 4 dígitos que el banco muestra
 * como `*5678` o `*1234`). Cuando llega un SMS de un [last4] desconocido se crea
 * un instrumento con [pendienteDeNombrar] = true para que el usuario lo bautice.
 */
@Entity(
    tableName = "instrumento",
    indices = [Index(value = ["last4", "tipo"], unique = true)],
)
data class Instrumento(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val tipo: TipoInstrumento,

    /** Nombre que le pone el usuario, ej. "Visa principal". */
    val alias: String,

    /** Últimos 4 dígitos, ej. "5678". Es la llave de match contra los SMS. */
    val last4: String,

    val emisor: String = "Bancolombia",

    val moneda: String = "COP",

    val activa: Boolean = true,

    /** true cuando el instrumento se creó solo, a partir de un SMS. */
    val pendienteDeNombrar: Boolean = false,

    /**
     * Color elegido por el usuario, como índice de la paleta.
     *
     * Existe porque las tarjetas se recuerdan por su color ("la dorada", "la
     * azul") antes que por los últimos cuatro dígitos. Si es null se deriva del
     * id, para que igual tenga un color estable.
     */
    val colorIndex: Int? = null,

    /**
     * La cuenta por defecto (Ahorros). Existe desde el primer arranque para que
     * se pueda registrar algo a mano sin haber recibido ningún SMS todavía, y es
     * la que viene preseleccionada en el registro manual.
     */
    val esPredeterminada: Boolean = false,

    /**
     * Categoría de la deuda del producto entero.
     *
     * Solo tiene sentido en un [TipoInstrumento.CREDITO]: su cuota no viene de
     * ningún comercio, así que el reparto por categorías no puede deducirla —un
     * crédito de vehículo es Transporte y uno de libre inversión es Personal,
     * y solo el usuario lo sabe. En null, la cuota cae en `Categoria.VARIOS`.
     *
     * En tarjetas se ignora: ahí la categoría vive en cada compra.
     */
    val categoriaId: Long? = null,

    // --- Campos exclusivos de TARJETA_CREDITO (null en cuentas) ---

    /** Cupo total aprobado. */
    val cupoTotal: Double? = null,

    /** Tasa mes vencido en tanto por uno, ej. 0.021285 para 2.1285 %. */
    val tasaMensual: Double? = null,

    /** Tasa efectiva anual en tanto por uno, ej. 0.287548 para 28.7548 %. */
    val tasaEfectivaAnual: Double? = null,

    // --- Campo exclusivo de CUENTA (null en tarjetas) ---

    /**
     * Saldo declarado manualmente por el usuario en un momento dado.
     * Los SMS solo informan salidas, así que sin este ancla no se puede
     * conocer el saldo real de una cuenta.
     */
    val saldoInicial: Double? = null,

    // --- Campo exclusivo de CREDITO ---

    /** Monto desembolsado al abrir el crédito. */
    val valorInicial: Double? = null,
)

/** Marcador de la cuenta por defecto, que no corresponde a ningún número real. */
const val SIN_NUMERO = "----"

/** true si el instrumento tiene un número de verdad que valga la pena mostrar. */
val Instrumento.tieneNumero: Boolean get() = last4 != SIN_NUMERO
