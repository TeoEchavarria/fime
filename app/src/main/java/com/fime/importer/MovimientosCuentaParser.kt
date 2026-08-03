package com.fime.importer

import com.fime.domain.MoneyNormalizer
import java.util.Locale

/** Una fila del export "Movimientos tus cuentas" de la sucursal virtual. */
data class MovimientoCuenta(
    val fecha: Long,
    val descripcion: String,
    val referencia: String?,
    /** Positivo entra, negativo sale. */
    val valor: Double,
) {
    /**
     * ¿Es el pago de una tarjeta de crédito?
     *
     * El banco los describe como "PAGO SUC VIRT TC VISA" o "TC AMEX PESOS".
     * Reconocerlos permite cruzar la salida de la cuenta con el abono que
     * aparece en el extracto de esa tarjeta.
     */
    val esPagoDeTarjeta: Boolean
        get() = valor < 0 && descripcion.uppercase(Locale.ROOT).let {
            it.contains("PAGO SUC VIRT TC") || it.contains(" TC ")
        }
}

/**
 * Lee el export de movimientos de cuentas.
 *
 * Se distingue del export de tarjetas por sus columnas: aquí hay "Referencia" y
 * no hay "Cuotas" ni "Fecha de corte". Tampoco dice a qué cuenta pertenece.
 */
object MovimientosCuentaParser {

    private const val COL_FECHA = 0
    private const val COL_DESCRIPCION = 1
    private const val COL_REFERENCIA = 2
    private const val COL_VALOR = 3

    fun reconoce(filas: List<List<String>>): Boolean {
        val encabezado = filas.firstOrNull { fila ->
            fila.any { it.trim().equals("Descripción", ignoreCase = true) }
        } ?: return false

        val textos = encabezado.map { it.trim().lowercase(Locale.ROOT) }
        // "Referencia" lo tiene el de cuentas; "Cuotas", el de tarjetas.
        return textos.any { it.startsWith("referencia") } &&
            textos.none { it.startsWith("cuotas") }
    }

    fun parse(input: java.io.InputStream): List<MovimientoCuenta> =
        leer(XlsxReader.leerPrimeraHoja(input))

    internal fun leer(filas: List<List<String>>): List<MovimientoCuenta> =
        filas.mapNotNull { fila ->
            val fecha = MovimientosParser.fechaSerial(fila.getOrNull(COL_FECHA))
                ?: return@mapNotNull null
            val descripcion = fila.getOrNull(COL_DESCRIPCION)?.trim()
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val valor = MoneyNormalizer.parse(fila.getOrNull(COL_VALOR))
                ?: return@mapNotNull null

            MovimientoCuenta(
                fecha = fecha,
                descripcion = descripcion,
                // El banco escribe "null" literal cuando no hay referencia.
                referencia = fila.getOrNull(COL_REFERENCIA)
                    ?.trim()
                    ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) },
                valor = valor,
            )
        }
}
