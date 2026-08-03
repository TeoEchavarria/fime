package com.fime.domain.simulador

/** De qué tipo de producto sale una parte de la cuota. */
enum class ClaseProducto(val etiqueta: String, val plural: String) {
    TARJETA("Tarjeta de crédito", "Tarjetas"),
    CREDITO("Crédito", "Créditos"),
}

/**
 * Lo que se paga el próximo mes por **un** producto.
 *
 * @param capital lo único que baja la deuda.
 * @param cargosFijos cuota de manejo y seguros: se pagan y no bajan nada.
 */
data class LineaDePago(
    val instrumentoId: Long,
    val nombre: String,
    val clase: ClaseProducto,
    val capital: Double,
    val interes: Double,
    val cargosFijos: Double,
    /** Deuda viva del producto, para poder pesar su cuota contra lo que debe. */
    val saldo: Double,
    /** Cuántas deudas del producto siguen cobrando cuota. */
    val deudasVivas: Int,
) {
    val total: Double get() = capital + interes + cargosFijos

    /** Qué parte de este pago se evapora en intereses y cargos. */
    val fraccionQueNoAmortiza: Double
        get() = if (total <= 0.0) 0.0 else ((interes + cargosFijos) / total).coerceIn(0.0, 1.0)
}

/**
 * La cuota del próximo mes, abierta producto por producto.
 *
 * Un "pagas $1.163.102" no se puede verificar contra los recibos del banco ni
 * decide nada: no dice cuánto se lleva el crédito y cuánto las tarjetas, ni qué
 * parte de ese giro baja realmente la deuda. Los totales de aquí suman
 * exactamente el primer mes de la proyección, así que las dos cifras no pueden
 * separarse.
 *
 * Se ordena de mayor a menor: lo primero que hay que ver es qué producto se está
 * llevando el dinero del mes.
 */
data class DesglosePago(private val sinOrdenar: List<LineaDePago>) {

    val lineas: List<LineaDePago> = sinOrdenar.sortedByDescending { it.total }

    val total: Double get() = lineas.sumOf { it.total }
    val capital: Double get() = lineas.sumOf { it.capital }
    val interes: Double get() = lineas.sumOf { it.interes }
    val cargosFijos: Double get() = lineas.sumOf { it.cargosFijos }

    val hayVariosProductos: Boolean get() = lineas.size > 1

    fun totalDe(clase: ClaseProducto): Double =
        lineas.filter { it.clase == clase }.sumOf { it.total }

    fun tiene(clase: ClaseProducto): Boolean = lineas.any { it.clase == clase }

    /** Qué parte del desembolso del mes no baja la deuda ni un peso. */
    val fraccionQueNoAmortiza: Double
        get() = if (total <= 0.0) 0.0 else ((interes + cargosFijos) / total).coerceIn(0.0, 1.0)

    companion object {
        val VACIO = DesglosePago(emptyList())
    }
}
