package com.fime.exportar

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Movimiento

/**
 * El histórico crudo: cada compra, abono y cargo que Fime tiene registrado.
 *
 * No alimenta ninguna fórmula del plan —las deudas ya vienen derivadas en su
 * propia hoja—, y está aquí precisamente por eso: es la fuente contra la que se
 * puede verificar todo lo demás. La columna «De qué archivo salió» permite
 * rastrear una cuota hasta el extracto que la trajo.
 *
 * Se ordena de lo más reciente a lo más viejo, que es como se busca un
 * movimiento cuando uno duda de una cifra.
 */
internal object HojaMovimientos {

    fun escribir(libro: LibroExcel, datos: DatosExportacion, plano: Plano) {
        val categoria = datos.categorias.associateBy { it.id }
        val archivoDelExtracto = datos.extractos.associate { it.id to it.archivoOrigen.orEmpty() }

        val ordenados = datos.movimientos.sortedByDescending { it.fechaHora }

        libro.hoja(Hojas.MOVIMIENTOS) {
            anchos(12.0, 22.0, 20.0, 36.0, 16.0, 15.0, 8.0, 16.0, 9.0, 9.0, 15.0, 20.0, 28.0, 16.0, 12.0)

            encabezarTabla(
                rotulo = "Movimientos",
                explicacion = "Todo lo que Fime tiene registrado, con el archivo o el SMS del que salió cada fila. Es la fuente que respalda las demás hojas.",
                columnas = listOf(
                    "Fecha",
                    "Producto",
                    "Tipo",
                    "Descripción",
                    "Categoría",
                    "Valor",
                    "Signo",
                    "Efecto en el saldo",
                    "Cuota",
                    "de",
                    "Valor de la cuota",
                    "Cómo llegó",
                    "De qué archivo salió",
                    "Autorización",
                    "¿Conciliado?",
                ),
            )

            filasDeTabla(ordenados, plano.filasMovimientos) { f, movimiento ->
                val valor = enFila(f, ColMovimiento.VALOR)
                val signo = enFila(f, ColMovimiento.SIGNO)

                listOf(
                    movimiento?.let { fecha(diaDe(it.fechaHora)) } ?: nada,
                    texto(movimiento?.let { plano.nombreDe(it.instrumentoId) }.orEmpty()),
                    texto(movimiento?.let { Etiquetas.de(it.tipo) }.orEmpty()),
                    texto(movimiento?.contraparte.orEmpty()),
                    texto(movimiento?.let { nombreDeCategoria(it, datos, categoria) }.orEmpty()),

                    // El valor va siempre en positivo y el signo aparte, igual que
                    // en la base de datos: así se puede filtrar por tipo sin que
                    // las restas se conviertan en sumas por descuido.
                    movimiento?.let { moneda(it.valor) } ?: nada,
                    movimiento?.let { entero(it.tipo.signo) } ?: nada,
                    formula("$valor*$signo"),

                    movimiento?.cuotaActual?.let { entero(it) } ?: nada,
                    movimiento?.cuotaTotal?.let { entero(it) } ?: nada,
                    movimiento?.valorCuota?.let { moneda(it) } ?: nada,

                    texto(movimiento?.let { Etiquetas.de(it.fuente) }.orEmpty()),
                    texto(movimiento?.let { archivoDelExtracto[it.statementId].orEmpty() }.orEmpty()),
                    texto(movimiento?.numeroAutorizacion.orEmpty()),
                    texto(movimiento?.let { Etiquetas.si(it.conciliado) }.orEmpty()),
                )
            }

            pie(
                "«Efecto en el saldo» = valor × signo. En una tarjeta suma lo que aumenta la deuda; en una cuenta, lo que aumenta el dinero.",
                "«¿Conciliado?» dice si el banco ya facturó esa compra en un corte. Es lo que decide si una compra está dentro del extracto o todavía no, y no la fecha: hay compras del 14 sin facturar cuando el corte del 15 sí incluyó otras del mismo día.",
                "Una fila sin archivo llegó por SMS o se registró a mano.",
                "Esta hoja no alimenta el plan: las deudas ya están derivadas en la hoja «Deudas». Está aquí para poder rastrear de dónde salió cada cifra.",
            )
        }
    }

    private fun nombreDeCategoria(
        movimiento: Movimiento,
        datos: DatosExportacion,
        porId: Map<Long, Categoria>,
    ): String = porId[datos.categorizador.de(movimiento)]?.nombre ?: "Varios"
}
