package com.fime.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * "Las compras en este comercio son de esta categoría".
 *
 * Lo que el usuario corrige a mano gana siempre sobre el clasificador
 * automático, y gana **para todas** las compras de ese comercio: pasadas,
 * futuras y las que aún no han llegado. Corregir una por una sería inviable con
 * un extracto de cien filas.
 *
 * Es el mismo mecanismo que [ReglaConcepto] usa para los pagos, con la misma
 * razón: el nombre del comercio se repite mes a mes.
 */
@Entity(
    tableName = "regla_categoria",
    foreignKeys = [
        ForeignKey(
            entity = Categoria::class,
            parentColumns = ["id"],
            childColumns = ["categoriaId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("categoriaId")],
)
data class ReglaCategoria(
    /** Comercio normalizado por [normalizar]. */
    @PrimaryKey
    val comercio: String,

    val categoriaId: Long,
) {
    companion object {
        /**
         * Normaliza el nombre del comercio para que las variantes de un mismo
         * sitio compartan regla.
         *
         * Se quitan los sufijos numéricos porque el banco los usa para el local
         * concreto —`D1 POBLADO 4471` y `D1 LAURELES 2210` son el mismo
         * comercio— y sin quitarlos cada tienda pediría su propia corrección.
         * Los acentos también, porque la misma compra llega con y sin ellos
         * según venga del SMS o del extracto.
         */
        fun normalizar(comercio: String): String =
            comercio.trim()
                .uppercase()
                .let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD) }
                .replace(Regex("""\p{Mn}+"""), "")
                .replace(Regex("""[^A-Z0-9 ]"""), " ")
                .replace(Regex("""\b\d+\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
    }
}
