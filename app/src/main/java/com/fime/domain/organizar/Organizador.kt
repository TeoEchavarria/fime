package com.fime.domain.organizar

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import com.fime.domain.bolsillos.AsignadorDeBolsillo
import com.fime.domain.bolsillos.CalculadoraBolsillos
import com.fime.domain.categorias.Categorizador
import com.fime.domain.categorias.OrigenCategoria
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Un gasto con todo lo necesario para decidir a dónde va. */
data class MovimientoPorOrganizar(
    val movimiento: Movimiento,
    /** La categoría con la que cuenta hoy (la manual, la de la regla o la automática). */
    val categoria: Categoria?,
    val origen: OrigenCategoria,
    /** El bolsillo que está consumiendo hoy, si su categoría pertenece a uno. */
    val bolsillo: Bolsillo?,
    /** Solo se calcula para lo que falta por organizar. */
    val sugerencia: Sugerencia?,
) {
    /** El usuario ya lo decidió: no vuelve a cambiar solo. */
    val organizado: Boolean get() = origen == OrigenCategoria.MANUAL

    /**
     * Las transferencias a personas y cuentas pueden ser cualquier cosa según el
     * caso, así que lo que se decida para una **no** debe aplicarse a las demás
     * con el mismo destino. Las compras en un comercio sí suelen repetirse.
     */
    val aplicaRegla: Boolean
        get() = movimiento.tipo != com.fime.data.db.entity.TipoMovimiento.TRANSFERENCIA_SALIDA
}

/**
 * Arma la lista de gastos por organizar.
 *
 * Solo entran los **gastos** (compras, cargos y salidas de cuenta que no son pago
 * de tarjeta): los ingresos y los abonos no consumen ningún bolsillo, así que no
 * hay nada que decidir sobre ellos.
 */
object Organizador {

    fun lista(
        movimientos: List<Movimiento>,
        categorias: List<Categoria>,
        reglas: List<ReglaCategoria>,
        bolsillos: List<Bolsillo>,
        mes: YearMonth?,
        soloPendientes: Boolean,
        zona: ZoneId = ZoneId.systemDefault(),
    ): List<MovimientoPorOrganizar> {
        val categorizador = Categorizador(reglas, categorias.map { it.id }.toSet())
        val asignador = AsignadorDeBolsillo(categorias, bolsillos, categorizador)

        val gastos = movimientos.filter(CalculadoraBolsillos::esGasto)
        // Lo ya organizado a mano, de todo el historial: es de donde se aprende,
        // se esté mirando el mes que se esté mirando.
        val decididos = gastos.filter { categorizador.origen(it) == OrigenCategoria.MANUAL }

        return gastos
            .asSequence()
            .filter { m ->
                mes == null || YearMonth.from(Instant.ofEpochMilli(m.fechaHora).atZone(zona)) == mes
            }
            .map { m ->
                val origen = categorizador.origen(m)
                MovimientoPorOrganizar(
                    movimiento = m,
                    categoria = asignador.categoriaDe(m),
                    origen = origen,
                    bolsillo = asignador.bolsilloDe(m),
                    sugerencia = if (origen == OrigenCategoria.MANUAL) {
                        null
                    } else {
                        SugeridorPorHistorial.sugerir(m, decididos, zona)
                    },
                )
            }
            .filter { !soloPendientes || !it.organizado }
            .sortedByDescending { it.movimiento.fechaHora }
            .toList()
    }
}
