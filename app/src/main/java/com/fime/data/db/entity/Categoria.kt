package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * En qué se fue la deuda: Personal, Alimentación, Transporte, Varios.
 *
 * Las cuatro vienen creadas desde el primer arranque porque son el reparto
 * habitual de un presupuesto doméstico, pero la tabla es abierta: el usuario
 * puede añadir las suyas (Salud, Educación, Mascotas…). Por eso es una entidad y
 * no un enum.
 *
 * Los ids de las cuatro base son **fijos** ([PERSONAL], [ALIMENTACION],
 * [TRANSPORTE], [VARIOS]): el clasificador automático y el respaldo "si no sé
 * dónde va, va a Varios" necesitan poder nombrarlas sin consultar la tabla.
 */
@Entity(
    tableName = "categoria",
    indices = [Index(value = ["nombre"], unique = true)],
)
data class Categoria(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val nombre: String,

    /** Índice dentro de `PALETA`, para que cada categoría tenga su color estable. */
    val colorIndex: Int,

    /** Posición en la lista. Las base ocupan 0..3 y las nuevas van detrás. */
    val orden: Int = 0,

    /**
     * true en las cuatro que trae la app. No se pueden borrar: [VARIOS] es el
     * destino de todo lo que no se sabe clasificar, y sin él habría deuda que no
     * aparecería en ninguna parte del reparto.
     */
    val esBase: Boolean = false,

    /**
     * El [Bolsillo] cuyo tope consume esta categoría, o null si no cuenta para
     * ninguno. Sin clave foránea, igual que `Movimiento.categoriaId`: la
     * integridad la mantiene `BolsilloRepository`, que suelta las categorías
     * antes de borrar el bolsillo.
     */
    val bolsilloId: Long? = null,
) {
    companion object {
        const val PERSONAL = 1L
        const val ALIMENTACION = 2L
        const val TRANSPORTE = 3L

        /**
         * El cajón por defecto. Ahí cae lo que el clasificador no reconoce y todo
         * lo que no tiene comercio: la cuota de un crédito sin etiquetar, los
         * intereses, la cuota de manejo y el saldo de una tarjeta sin detalle.
         */
        const val VARIOS = 4L

        /** Las que existen desde el primer arranque, en orden. */
        val BASE: List<Categoria> = listOf(
            Categoria(PERSONAL, "Personal", colorIndex = 4, orden = 0, esBase = true),
            Categoria(ALIMENTACION, "Alimentación", colorIndex = 0, orden = 1, esBase = true),
            Categoria(TRANSPORTE, "Transporte", colorIndex = 1, orden = 2, esBase = true),
            Categoria(VARIOS, "Varios", colorIndex = 5, orden = 3, esBase = true),
        )
    }
}
