package com.fime.exportar

import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Arma el libro de Excel con todo lo que la app calcula.
 *
 * El libro no es una foto de las cifras: es el modelo entero, en fórmulas. Las
 * hojas de datos —productos, deudas, créditos, saldos— son las únicas con
 * números escritos; todo lo demás se deriva de ellas. Por eso el usuario puede
 * cambiar una tasa, alargar unas cuotas o borrar una deuda y el plan, los
 * escenarios y el resumen se recalculan solos.
 *
 * El orden en que se escriben las hojas es el orden de las pestañas, y va de lo
 * más digerido a lo más crudo: primero el titular, después los datos que lo
 * sostienen, después las proyecciones y al final el histórico.
 */
internal object ExportadorExcel {

    fun escribir(datos: DatosExportacion, salida: OutputStream) {
        val plano = Plano(datos)
        val libro = LibroExcel()

        HojaResumen.escribir(libro, plano)
        HojaParametros.escribir(libro, datos, plano)
        HojaProductos.escribir(libro, plano)
        HojaDeudas.escribir(libro, datos, plano)
        HojaCreditos.escribir(libro, datos, plano)
        HojaSaldos.escribir(libro, plano)
        HojaCategorias.escribir(libro, datos, plano)
        HojaPlanBase.escribir(libro, plano)
        HojaCreditosMesAMes.escribir(libro, plano)
        HojaSosteniendo.escribir(libro, plano)
        HojaMovimientos.escribir(libro, datos, plano)
        HojaGuia.escribir(libro)

        XlsxWriter.escribir(libro, salida)
    }

    /**
     * Nombre del archivo, con la fecha delante.
     *
     * Delante y en formato ISO para que varios libros exportados en meses
     * distintos queden ordenados solos en la carpeta de descargas.
     */
    fun nombreDeArchivo(dia: LocalDate): String =
        "fime-${dia.format(DateTimeFormatter.ISO_LOCAL_DATE)}.xlsx"

    const val TIPO_MIME =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
}
