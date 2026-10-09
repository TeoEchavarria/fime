package com.fime.domain.categorias

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import com.fime.data.db.entity.TipoInstrumento

/** Quién decidió la categoría de un movimiento. */
enum class OrigenCategoria {
    /** El usuario la fijó en ese movimiento concreto: es definitiva. */
    MANUAL,

    /** Una regla que el usuario guardó para ese comercio. */
    REGLA,

    /** El clasificador por nombre de comercio. */
    AUTOMATICA,

    /** Nadie sabe: cae en `Varios` por defecto. */
    SIN_CLASIFICAR,
}

/**
 * Decide en qué categoría cae cada peso de deuda.
 *
 * El orden de precedencia es el que hace que corregir una vez sirva para
 * siempre:
 *
 *  1. **Lo que se marcó en esa compra concreta.** Es la corrección más fina y
 *     no la puede pisar nada.
 *  2. **La regla del comercio.** Al corregir una compra se guarda la regla, así
 *     que las otras cincuenta filas de ese comercio se acomodan solas.
 *  3. **El clasificador automático**, que solo conoce los comercios frecuentes.
 *  4. **`Varios`.** Lo que no tiene comercio —la cuota de un crédito sin
 *     etiquetar, los intereses, la cuota de manejo, el saldo de una tarjeta sin
 *     detalle de cuotas— cae aquí, y no se reparte entre las demás: prorratearlo
 *     daría una cifra construida que el banco no cobra así.
 *
 * Es una clase y no un objeto porque las reglas viven en la base de datos: se
 * construye una vez por lectura y se consulta en memoria, sin volver a consultar
 * por cada movimiento.
 */
class Categorizador(
    reglas: List<ReglaCategoria> = emptyList(),
    /** Ids que existen hoy. Una categoría borrada no puede seguir apareciendo. */
    private val existentes: Set<Long> = emptySet(),
) {

    private val porComercio: Map<String, Long> = reglas.associate { it.comercio to it.categoriaId }

    /** La categoría de una compra. Nunca devuelve null: el último recurso es `Varios`. */
    fun de(movimiento: Movimiento): Long =
        movimiento.categoriaId?.let(::vigente)
            ?: porComercio[ReglaCategoria.normalizar(movimiento.contraparte)]?.let(::vigente)
            ?: ClasificadorComercio.clasificar(movimiento.contraparte)?.let(::vigente)
            ?: Categoria.VARIOS

    /** De dónde salió la categoría de [movimiento], para saber qué falta por confirmar. */
    fun origen(movimiento: Movimiento): OrigenCategoria = when {
        movimiento.categoriaId?.let(::vigente) != null -> OrigenCategoria.MANUAL
        porComercio[ReglaCategoria.normalizar(movimiento.contraparte)]?.let(::vigente) != null ->
            OrigenCategoria.REGLA
        ClasificadorComercio.clasificar(movimiento.contraparte)?.let(::vigente) != null ->
            OrigenCategoria.AUTOMATICA
        else -> OrigenCategoria.SIN_CLASIFICAR
    }

    /**
     * La categoría de un producto entero.
     *
     * Solo la usa el crédito, cuya cuota no viene de ningún comercio. En una
     * tarjeta la categoría vive en cada compra, así que preguntarle a la tarjeta
     * no significa nada.
     */
    fun de(instrumento: Instrumento): Long =
        instrumento.takeIf { it.tipo == TipoInstrumento.CREDITO }
            ?.categoriaId
            ?.let(::vigente)
            ?: Categoria.VARIOS

    /** Lo que el usuario propondría al abrir el selector, sin haber decidido aún. */
    fun sugerenciaPara(comercio: String): Long =
        porComercio[ReglaCategoria.normalizar(comercio)]
            ?: ClasificadorComercio.clasificar(comercio)
            ?: Categoria.VARIOS

    /**
     * Descarta ids que ya no existen.
     *
     * Sin esto, borrar una categoría dejaría movimientos apuntando al vacío y su
     * deuda desaparecería del reparto: los porcentajes sumarían menos de 100 sin
     * que nada lo explicara.
     */
    private fun vigente(id: Long): Long? =
        id.takeIf { existentes.isEmpty() || it in existentes }
}
