package com.fime.exportar

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.domain.categorias.Categorizador
import com.fime.domain.simulador.Portafolio
import java.time.LocalDate

/**
 * Todo lo que hace falta para escribir el libro, tal como está en la base de
 * datos más lo que el dominio ya dedujo de ello.
 *
 * Va aparte del exportador para que armar el libro sea una función pura sobre
 * datos: se puede probar sin Android, sin base de datos y sin ViewModel.
 */
internal data class DatosExportacion(
    val productos: List<Instrumento>,
    val movimientos: List<Movimiento>,
    val extractos: List<Statement>,
    val categorias: List<Categoria>,
    val portafolio: Portafolio,
    val categorizador: Categorizador,
    /** Lo que el usuario declaró que gana al mes, si lo declaró. */
    val ingresoMensual: Double?,
    /** Día en que se generó el libro. Ancla el calendario de la proyección. */
    val hoy: LocalDate,
) {
    companion object {
        val VACIO = DatosExportacion(
            productos = emptyList(),
            movimientos = emptyList(),
            extractos = emptyList(),
            categorias = Categoria.BASE,
            portafolio = Portafolio.VACIO,
            categorizador = Categorizador(),
            ingresoMensual = null,
            hoy = LocalDate.now(),
        )
    }
}
