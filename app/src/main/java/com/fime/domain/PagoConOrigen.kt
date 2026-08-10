package com.fime.domain

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.TipoMovimiento

/**
 * Un pago a una tarjeta o a un crédito, con las dos patas que lo componen.
 *
 * Pagar no solo baja la deuda: el dinero sale de algún lado. Registrar únicamente
 * el abono deja el saldo de la cuenta inflado justo en lo que se acaba de pagar,
 * que es el error que más se nota al contrastar contra la app del banco.
 *
 * Es el mismo criterio que usa `StatementImporter.reflejarPagosEnLaCuenta` al
 * importar un extracto, pero decidiendo el origen en vez de suponer la cuenta
 * principal.
 */
object PagoConOrigen {

    /**
     * @param destino tarjeta o crédito al que se le abona.
     * @param origen cuenta de la que sale el dinero, o `null` cuando salió de
     *   fuera de Fime (efectivo, otro banco). Sin cuenta **no** se inventa la
     *   salida: descontarla de Ahorros descuadraría un saldo que sí es real.
     * @return las filas a insertar, en orden: primero el abono, luego la salida.
     */
    fun movimientos(
        destino: Instrumento,
        origen: Instrumento?,
        valor: Double,
        ahora: Long,
    ): List<Movimiento> = listOfNotNull(
        Movimiento(
            instrumentoId = destino.id,
            tipo = TipoMovimiento.ABONO,
            fechaHora = ahora,
            valor = valor,
            contraparte = origen?.let { "Pago desde ${it.alias}" } ?: "Pago desde otra fuente",
            fuente = FuenteMovimiento.MANUAL,
        ),

        origen?.let {
            Movimiento(
                instrumentoId = it.id,
                tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                fechaHora = ahora,
                valor = valor,
                // La línea de la cuenta dice a qué producto se fue el dinero:
                // sin eso, en el listado es una salida más sin explicación.
                contraparte = "Pago ${destino.alias}",
                fuente = FuenteMovimiento.MANUAL,
            )
        },
    )
}
