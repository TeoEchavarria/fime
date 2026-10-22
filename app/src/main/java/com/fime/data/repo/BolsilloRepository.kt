package com.fime.data.repo

import com.fime.data.db.dao.BolsilloDao
import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Periodicidad
import kotlinx.coroutines.flow.Flow

class BolsilloRepository(private val dao: BolsilloDao) {

    fun observarTodos(): Flow<List<Bolsillo>> = dao.observarTodos()

    /**
     * Crea un bolsillo.
     *
     * @return el bolsillo creado, o null si el nombre está vacío, el tope no es
     *   positivo o ya hay uno con ese nombre: dos bolsillos llamados igual
     *   harían ilegible el resumen.
     */
    suspend fun crear(
        nombre: String,
        tope: Double,
        periodicidad: Periodicidad = Periodicidad.MENSUAL,
        diaInicio: Int = 1,
        colorIndex: Int = 0,
        categoriaIds: Collection<Long> = emptyList(),
        mostrarEnReloj: Boolean = true,
        mostrarEnTile: Boolean = false,
        emoji: String = "",
    ): Bolsillo? {
        val limpio = nombre.trim()
        if (limpio.isEmpty() || tope <= 0.0) return null
        if (dao.porNombre(limpio) != null) return null

        val nuevo = Bolsillo(
            nombre = limpio,
            tope = tope,
            periodicidad = periodicidad,
            diaInicio = diaInicio.coerceIn(1, Bolsillo.DIA_INICIO_MAXIMO),
            colorIndex = colorIndex,
            orden = dao.ultimoOrden() + 1,
            mostrarEnReloj = mostrarEnReloj,
            mostrarEnTile = mostrarEnTile,
            emoji = emoji.trim(),
        )
        val id = dao.insertar(nuevo)
        if (id <= 0) return null
        categoriaIds.forEach { dao.asignarCategoria(it, id) }
        return nuevo.copy(id = id)
    }

    /**
     * Cambia los datos del bolsillo y **reemplaza** las categorías que consume.
     *
     * Las que se quitan quedan sin bolsillo, no pasan a otro: un gasto que deja
     * de contar en uno no debería empezar a contar en otro sin que se decida.
     */
    suspend fun guardar(
        bolsillo: Bolsillo,
        categoriaIds: Collection<Long>,
    ) {
        val limpio = bolsillo.nombre.trim()
        if (limpio.isEmpty() || bolsillo.tope <= 0.0) return
        val repetido = dao.porNombre(limpio)
        if (repetido != null && repetido.id != bolsillo.id) return

        dao.actualizar(
            bolsillo.copy(
                nombre = limpio,
                diaInicio = bolsillo.diaInicio.coerceIn(1, Bolsillo.DIA_INICIO_MAXIMO),
            )
        )
        dao.soltarCategorias(bolsillo.id)
        categoriaIds.forEach { dao.asignarCategoria(it, bolsillo.id) }
    }

    /** Borra el bolsillo; sus categorías siguen existiendo, solo dejan de contar en él. */
    suspend fun eliminar(bolsillo: Bolsillo) {
        dao.soltarCategorias(bolsillo.id)
        dao.eliminar(bolsillo.id)
    }
}
