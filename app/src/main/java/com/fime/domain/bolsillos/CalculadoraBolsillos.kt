package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.categorias.Categorizador
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Lo que un bolsillo lleva gastado en un periodo. */
data class GastoDeBolsillo(
    val bolsillo: Bolsillo,
    val periodo: PeriodoDeBolsillo,
    val gastado: Double,
    /** Reparto por categoría, de mayor a menor. */
    val porCategoria: List<Pair<Categoria, Double>>,
    val movimientoIds: List<Long>,
) {
    val tope: Double get() = bolsillo.tope

    /** Negativo cuando se pasó del tope: es información, no un error. */
    val restante: Double get() = tope - gastado

    val excedido: Boolean get() = gastado > tope

    /** Cuánto del tope se consumió; puede superar 1.0. Con tope 0 no hay proporción. */
    val fraccion: Double get() = if (tope > 0.0) gastado / tope else if (gastado > 0.0) 1.0 else 0.0
}

/**
 * A qué categoría y a qué bolsillo va un movimiento.
 *
 * Se arma una vez por lectura (ver [Categorizador]) y se consulta en memoria.
 */
class AsignadorDeBolsillo(
    categorias: List<Categoria>,
    bolsillos: List<Bolsillo>,
    private val categorizador: Categorizador,
) {
    private val categoriaPorId = categorias.associateBy { it.id }
    private val bolsilloPorId = bolsillos.associateBy { it.id }

    fun categoriaDe(movimiento: Movimiento): Categoria? =
        categoriaPorId[categorizador.de(movimiento)]

    /** El bolsillo que consume este movimiento, o null si su categoría no está en ninguno. */
    fun bolsilloDe(movimiento: Movimiento): Bolsillo? =
        categoriaDe(movimiento)?.bolsilloId?.let(bolsilloPorId::get)
}

object CalculadoraBolsillos {

    /**
     * ¿Cuenta este movimiento como un gasto?
     *
     * Cuentan las compras, los cargos y lo que sale de una cuenta. No cuentan:
     *  · los abonos y lo que entra: no son gasto;
     *  · los avances: el efectivo se gasta después y ahí sí se registra, contarlo
     *    dos veces inflaría el bolsillo;
     *  · el pago de una tarjeta desde la cuenta: la compra ya contó cuando se
     *    hizo, y pagarla no es volver a gastar.
     */
    fun esGasto(movimiento: Movimiento): Boolean = when (movimiento.tipo) {
        TipoMovimiento.COMPRA, TipoMovimiento.CARGO -> true
        TipoMovimiento.TRANSFERENCIA_SALIDA -> !esPagoDeTarjeta(movimiento.contraparte)
        else -> false
    }

    /** Mismo criterio que `MovimientoCuenta.esPagoDeTarjeta`, sobre el texto ya guardado. */
    fun esPagoDeTarjeta(contraparte: String): Boolean =
        contraparte.uppercase(Locale.ROOT).let {
            it.contains("PAGO SUC VIRT TC") || it.contains(" TC ")
        }

    /**
     * Lo gastado en cada bolsillo durante su periodo (el vigente, o el que quedó
     * [atras] periodos antes).
     *
     * Cada bolsillo tiene su propio periodo —uno puede ser mensual y otro
     * semanal—, así que cada uno se mide contra el suyo.
     */
    fun calcular(
        bolsillos: List<Bolsillo>,
        categorias: List<Categoria>,
        movimientos: List<Movimiento>,
        categorizador: Categorizador,
        hoy: LocalDate,
        atras: Int = 0,
        zona: ZoneId = ZoneId.systemDefault(),
    ): List<GastoDeBolsillo> {
        val asignador = AsignadorDeBolsillo(categorias, bolsillos, categorizador)

        // Se agrupa una sola vez; cada bolsillo luego solo filtra por fecha.
        val gastosPorBolsillo: Map<Long, List<Pair<Movimiento, Categoria>>> = movimientos
            .asSequence()
            .filter(::esGasto)
            .mapNotNull { m ->
                val categoria = asignador.categoriaDe(m) ?: return@mapNotNull null
                val bolsillo = categoria.bolsilloId ?: return@mapNotNull null
                bolsillo to (m to categoria)
            }
            .groupBy({ it.first }, { it.second })

        return bolsillos.map { bolsillo ->
            val periodo = Periodos.de(bolsillo, hoy, atras)
            val delPeriodo = gastosPorBolsillo[bolsillo.id].orEmpty().filter { (m, _) ->
                Instant.ofEpochMilli(m.fechaHora).atZone(zona).toLocalDate() in periodo
            }

            GastoDeBolsillo(
                bolsillo = bolsillo,
                periodo = periodo,
                gastado = delPeriodo.sumOf { it.first.valor },
                porCategoria = delPeriodo
                    .groupBy({ it.second }, { it.first.valor })
                    .map { (categoria, valores) -> categoria to valores.sum() }
                    .sortedByDescending { it.second },
                movimientoIds = delPeriodo.map { it.first.id },
            )
        }
    }
}
