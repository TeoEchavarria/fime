package com.fime.data.repo

import com.fime.data.db.dao.CategoriaDao
import com.fime.data.db.dao.MovimientoDao
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.ReglaCategoria
import kotlinx.coroutines.flow.Flow

class CategoriaRepository(
    private val dao: CategoriaDao,
    private val movimientos: MovimientoDao,
) {

    fun observarTodas(): Flow<List<Categoria>> = dao.observarTodas()

    fun observarReglas(): Flow<List<ReglaCategoria>> = dao.observarReglas()

    /**
     * Crea una categoría del usuario.
     *
     * @return la categoría creada, o la existente si el nombre ya estaba: dos
     *   categorías llamadas igual harían el reparto ilegible.
     */
    suspend fun crear(nombre: String, colorIndex: Int): Categoria? {
        val limpio = nombre.trim()
        if (limpio.isEmpty()) return null

        dao.porNombre(limpio)?.let { return it }

        val nueva = Categoria(
            nombre = limpio,
            colorIndex = colorIndex,
            orden = dao.ultimoOrden() + 1,
            esBase = false,
        )
        val id = dao.insertar(nueva)
        return if (id > 0) nueva.copy(id = id) else dao.porNombre(limpio)
    }

    suspend fun renombrar(categoria: Categoria, nombre: String, colorIndex: Int) {
        val limpio = nombre.trim()
        if (limpio.isEmpty()) return
        dao.actualizar(categoria.copy(nombre = limpio, colorIndex = colorIndex))
    }

    /**
     * Borra una categoría del usuario y devuelve su deuda a `Varios`.
     *
     * La reasignación va **antes** del borrado a propósito: `categoriaId` no
     * tiene clave foránea —añadirla obligaría a recrear `movimiento`, donde vive
     * el histórico— así que nadie más limpiaría las referencias, y esa deuda
     * dejaría de aparecer en el reparto sin que los porcentajes lo delataran.
     */
    suspend fun eliminar(categoria: Categoria) {
        if (categoria.esBase) return
        dao.reasignarMovimientos(categoria.id, Categoria.VARIOS)
        dao.reasignarInstrumentos(categoria.id, Categoria.VARIOS)
        dao.eliminar(categoria.id)
    }

    /**
     * Recategoriza una compra y recuerda la decisión para su comercio.
     *
     * Se hacen las dos cosas juntas porque separarlas obligaría a corregir fila
     * por fila: un extracto trae decenas de compras del mismo sitio.
     */
    suspend fun asignarACompra(movimientoId: Long, comercio: String, categoriaId: Long) {
        dao.guardarRegla(
            ReglaCategoria(
                comercio = ReglaCategoria.normalizar(comercio),
                categoriaId = categoriaId,
            )
        )
        movimientos.asignarCategoria(movimientoId, categoriaId)
    }

    /**
     * Da por buenas las categorías que la app ya había puesto sola.
     *
     * Es «confirmar»: no cambia a dónde va cada gasto, solo lo vuelve definitivo
     * (queda marcado como decidido por el usuario) para que deje de figurar como
     * pendiente y no lo mueva después una regla o un cambio del clasificador.
     */
    suspend fun confirmar(categoriaPorMovimiento: Map<Long, Long>) {
        categoriaPorMovimiento.forEach { (movimientoId, categoriaId) ->
            movimientos.asignarCategoria(movimientoId, categoriaId)
        }
    }

    /**
     * Cambia solo esta compra, sin tocar el resto del comercio.
     *
     * Hace falta para la excepción: casi todo lo de una gasolinera es Transporte,
     * pero el mercado que se hizo en la tienda de la estación no lo es.
     */
    suspend fun asignarSoloAEstaCompra(movimientoId: Long, categoriaId: Long) {
        movimientos.asignarCategoria(movimientoId, categoriaId)
    }
}
