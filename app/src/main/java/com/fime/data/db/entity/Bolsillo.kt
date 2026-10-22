package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.fime.domain.bolsillos.EmojiDeBolsillo

/** Cada cuánto se renueva el tope de un [Bolsillo]. */
enum class Periodicidad(val etiqueta: String) {
    /** De lunes a domingo. */
    SEMANAL("Semanal"),

    /** Del 1 al 15 y del 16 al fin de mes. */
    QUINCENAL("Quincenal"),

    /** Del [Bolsillo.diaInicio] de un mes al día anterior del siguiente. */
    MENSUAL("Mensual"),
}

/**
 * "Cuánto me puedo gastar en esto este mes".
 *
 * Un bolsillo es un tope de gasto que agrupa una o más [Categoria]s: el de
 * *Mercado* puede recoger Alimentación, el de *Salidas* un par de categorías
 * propias. Los gastos no se asignan al bolsillo directamente sino a través de su
 * categoría, así que corregir la categoría de una compra la mueve también de
 * bolsillo y no hay dos verdades que mantener.
 *
 * Una categoría pertenece como máximo a un bolsillo (ver [Categoria.bolsilloId]):
 * si estuviera en dos, el mismo gasto descontaría dos veces.
 */
@Entity(
    tableName = "bolsillo",
    indices = [Index(value = ["nombre"], unique = true)],
)
data class Bolsillo(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val nombre: String,

    /** Lo que se puede gastar por periodo, en pesos. */
    val tope: Double,

    val periodicidad: Periodicidad = Periodicidad.MENSUAL,

    /**
     * Día en que arranca el periodo mensual: 1 para el mes calendario, 30 para
     * quien cobra a fin de mes. Se limita a 1..28 para que exista en todos los
     * meses; con 29, 30 o 31 febrero obligaría a un caso aparte. Ignorado en las
     * demás periodicidades.
     */
    val diaInicio: Int = 1,

    /** Índice dentro de `PALETA`, igual que en las categorías. */
    val colorIndex: Int = 0,

    val orden: Int = 0,

    /**
     * Si aparece en el reloj. No todos caben en una muñeca: con más de
     * [MAXIMO_EN_RELOJ] los anillos dejan de leerse, así que el usuario elige
     * cuáles quiere ver ahí y el resto se queda solo en el teléfono.
     */
    val mostrarEnReloj: Boolean = true,

    /**
     * Si sale en el tile del reloj, el widget de un vistazo. Caben uno o dos:
     * el tile es pequeño y con más dejaría de leerse. Sin ninguno marcado, el
     * tile muestra los dos primeros del reloj.
     */
    val mostrarEnTile: Boolean = false,

    /**
     * Lo que identifica al bolsillo de un vistazo, sobre todo en el reloj, donde
     * un color y un porcentaje no dicen de cuál se habla. Vacío en los creados
     * antes de que existiera: ahí se usa [emojiVisible].
     */
    val emoji: String = "",
) {
    /** El emoji elegido o, si no hay, el que sugiere el nombre. */
    val emojiVisible: String get() = emoji.ifBlank { EmojiDeBolsillo.sugerir(nombre) }

    companion object {
        const val DIA_INICIO_MAXIMO = 28

        /** Cuántos bolsillos se publican al reloj como máximo. */
        const val MAXIMO_EN_RELOJ = 5

        /** Cuántos bolsillos caben en el tile. */
        const val MAXIMO_EN_TILE = 2
    }
}
