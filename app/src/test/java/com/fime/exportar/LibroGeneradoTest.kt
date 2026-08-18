package com.fime.exportar

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.categorias.Categorizador
import com.fime.domain.simulador.ConstructorPortafolio
import com.fime.domain.simulador.MotorProyeccion
import com.fime.domain.simulador.Portafolio
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId

/**
 * El libro que exporta la app, abierto y **evaluado** con una implementación de
 * Excel de verdad.
 *
 * Es la única forma de probar esto que sirve de algo. Comprobar que el archivo
 * tiene las hojas y las columnas esperadas no dice nada sobre si sus fórmulas
 * calculan bien: lo que hay que demostrar es que el plan que sale de las
 * fórmulas es el mismo que saca `MotorProyeccion`, mes a mes y al peso. Si
 * alguien cambia el motor y no el exportador, esta clase se cae.
 *
 * Apache POI se usa **solo aquí**. En la app está prohibido —pesa decenas de
 * megas—, y por eso el escritor está hecho a mano.
 */
class LibroGeneradoTest {

    // --- Un portafolio de prueba con los tres casos que importan --------------

    private val hoy = LocalDate.of(2026, 8, 13)

    private fun epoch(dia: LocalDate): Long =
        dia.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val tarjeta = Instrumento(
        id = 1,
        tipo = TipoInstrumento.TARJETA_CREDITO,
        alias = "Visa Gold",
        last4 = "3480",
        cupoTotal = 12_000_000.0,
        tasaMensual = 0.021285,
    )

    private val credito = Instrumento(
        id = 2,
        tipo = TipoInstrumento.CREDITO,
        alias = "Libre inversión",
        last4 = "6087",
        tasaEfectivaAnual = 0.1443,
    )

    private val corteTarjeta = epoch(LocalDate.of(2026, 7, 15))

    private val extractos = listOf(
        Statement(
            id = 10,
            instrumentoId = tarjeta.id,
            periodoInicio = epoch(LocalDate.of(2026, 6, 16)),
            periodoFin = corteTarjeta,
            pagarAntesDe = epoch(LocalDate.of(2026, 8, 3)),
            pagoMinimo = 1_200_000.0,
            pagoTotal = 5_650_802.0,
            saldoTotal = 5_650_802.0,
            interesesCorrientes = 78_768.0,
            otrosCargos = 25_893.0,
            archivoOrigen = "extracto_visa_3480.xlsx",
        ),
        Statement(
            id = 11,
            instrumentoId = credito.id,
            periodoInicio = epoch(LocalDate.of(2026, 7, 1)),
            periodoFin = epoch(LocalDate.of(2026, 7, 31)),
            pagarAntesDe = epoch(LocalDate.of(2026, 8, 5)),
            pagoMinimo = 467_188.0,
            pagoTotal = 467_188.0,
            saldoTotal = 21_851_648.0,
            saldoCapital = 21_851_648.0,
            otrosCargos = 18_400.0,
            cuotaNumero = 12,
            archivoOrigen = "extracto_credito_6087.xlsx",
        ),
    )

    /**
     * Dos compras diferidas con plazos distintos —que es lo que hace que el
     * plazo total no sea el de ninguna— y una a una cuota, que va al 0 %.
     */
    private val movimientos = listOf(
        Movimiento(
            id = 100,
            instrumentoId = tarjeta.id,
            statementId = 10,
            tipo = TipoMovimiento.COMPRA,
            fechaHora = epoch(LocalDate.of(2026, 3, 4)),
            valor = 3_600_000.0,
            contraparte = "ALMACEN DE MUEBLES",
            cuotaActual = 5,
            cuotaTotal = 36,
            valorCuota = 100_000.0,
            fuente = FuenteMovimiento.EXTRACTO,
            conciliado = true,
        ),
        Movimiento(
            id = 101,
            instrumentoId = tarjeta.id,
            statementId = 10,
            tipo = TipoMovimiento.COMPRA,
            fechaHora = epoch(LocalDate.of(2026, 5, 20)),
            valor = 1_800_000.0,
            contraparte = "MERCADO PAGO",
            cuotaActual = 3,
            cuotaTotal = 12,
            valorCuota = 150_000.0,
            fuente = FuenteMovimiento.EXTRACTO,
            conciliado = true,
        ),
        Movimiento(
            id = 102,
            instrumentoId = tarjeta.id,
            tipo = TipoMovimiento.COMPRA,
            fechaHora = epoch(LocalDate.of(2026, 7, 28)),
            valor = 420_000.0,
            contraparte = "SUPERMERCADO",
            fuente = FuenteMovimiento.SMS,
        ),
    )

    private val portafolio: Portafolio = ConstructorPortafolio.construir(
        productos = listOf(tarjeta, credito),
        movimientos = movimientos,
        extractos = extractos,
        hoy = epoch(hoy),
    )

    private val datos = DatosExportacion(
        productos = listOf(tarjeta, credito),
        movimientos = movimientos,
        extractos = extractos,
        categorias = Categoria.BASE,
        portafolio = portafolio,
        categorizador = Categorizador(),
        ingresoMensual = 9_000_000.0,
        hoy = hoy,
    )

    // --- Utilidades ----------------------------------------------------------

    /** Genera el libro, lo abre y evalúa todas sus fórmulas. */
    private fun libroEvaluado(datos: DatosExportacion = this.datos): XSSFWorkbook {
        val bytes = ByteArrayOutputStream().also { ExportadorExcel.escribir(datos, it) }.toByteArray()
        val libro = XSSFWorkbook(ByteArrayInputStream(bytes))
        libro.creationHelper.createFormulaEvaluator().evaluateAll()
        return libro
    }

    /** El valor numérico de una celda ya evaluada. [fila] y [columna] en base 1 y 0. */
    private fun Sheet.numero(fila: Int, columna: Int): Double {
        val celda = getRow(fila - 1)?.getCell(columna)
            ?: throw AssertionError("No hay celda en ${sheetName}!${Ref.celda(fila, columna)}")

        val tipo = if (celda.cellType == CellType.FORMULA) celda.cachedFormulaResultType else celda.cellType
        if (tipo == CellType.ERROR) {
            throw AssertionError(
                "${sheetName}!${Ref.celda(fila, columna)} da error: " +
                    "=${celda.cellFormula} → ${org.apache.poi.ss.usermodel.FormulaError.forInt(celda.errorCellValue)}"
            )
        }
        return if (tipo == CellType.NUMERIC) celda.numericCellValue else 0.0
    }

    /** Busca en la hoja la fila cuyo rótulo de la columna A es [rotulo]. */
    private fun Sheet.filaDe(rotulo: String): Int {
        (0..lastRowNum).forEach { indice ->
            val celda = getRow(indice)?.getCell(0) ?: return@forEach
            if (celda.cellType == CellType.STRING && celda.stringCellValue == rotulo) {
                return indice + 1
            }
        }
        throw AssertionError("No hay ninguna fila «$rotulo» en $sheetName")
    }

    private fun Sheet.cifra(rotulo: String): Double = numero(filaDe(rotulo), 1)

    private val centavo = 0.5

    // --- Estructura ----------------------------------------------------------

    @Test
    fun `el libro trae las once hojas y todos sus rangos con nombre`() {
        val libro = libroEvaluado()

        listOf(
            Hojas.RESUMEN, Hojas.PARAMETROS, Hojas.PRODUCTOS, Hojas.DEUDAS,
            Hojas.CREDITOS, Hojas.SALDOS, Hojas.CATEGORIAS, Hojas.PLAN,
            Hojas.CREDITOS_MES, Hojas.SOSTENIENDO, Hojas.MOVIMIENTOS, Hojas.GUIA,
        ).forEach { nombre ->
            assertNotNull("Falta la hoja «$nombre»", libro.getSheet(nombre))
        }

        // Un nombre que no resuelve rompe en silencio todas las fórmulas que lo
        // usan, así que se comprueban uno por uno contra el libro real.
        listOf(
            Nombres.INGRESO, Nombres.PRESUPUESTO, Nombres.PRIMERA_CUOTA,
            Nombres.CARGOS_TARJETAS, Nombres.PRODUCTOS_TASA, Nombres.DEUDAS_CAPITAL,
            Nombres.DEUDAS_RESTANTES, Nombres.DEUDAS_TASA, Nombres.DEUDAS_AHORRO,
            Nombres.CREDITOS_SALDO, Nombres.CREDITOS_DISPONIBLE, Nombres.PLAN_EXIGIDO,
            Nombres.SOST_PAGADO,
        ).forEach { nombre ->
            assertNotNull("El rango «$nombre» no está definido", libro.getName(nombre))
        }
    }

    @Test
    fun `ninguna celda del libro queda en error`() {
        val libro = libroEvaluado()
        val rotos = mutableListOf<String>()

        libro.forEach { hoja ->
            hoja.forEach { fila ->
                fila.forEach { celda ->
                    val tipo = if (celda.cellType == CellType.FORMULA) {
                        celda.cachedFormulaResultType
                    } else {
                        celda.cellType
                    }
                    if (tipo == CellType.ERROR) {
                        rotos += "${hoja.sheetName}!${celda.address} =${celda.cellFormula}"
                    }
                }
            }
        }

        assertTrue("Celdas en error:\n${rotos.take(20).joinToString("\n")}", rotos.isEmpty())
    }

    // --- Las cifras del libro contra el motor de la app -----------------------

    @Test
    fun `la deuda total del resumen es la del portafolio`() {
        val resumen = libroEvaluado().getSheet(Hojas.RESUMEN)

        val esperada = portafolio.snapshot.saldoUtilizado +
            portafolio.snapshot.creditos.sumOf { it.saldoCapital }

        assertEquals(esperada, resumen.cifra("Deuda total"), centavo)
    }

    @Test
    fun `el plan base reproduce el motor de proyeccion mes a mes`() {
        val plan = libroEvaluado().getSheet(Hojas.PLAN)
        val esperado = MotorProyeccion.proyectar(portafolio.snapshot)

        esperado.meses.forEach { mes ->
            val f = Plano.PRIMERA_FILA + mes.numero - 1
            val donde = "mes ${mes.numero}"

            assertEquals("Capital de tarjetas, $donde", mes.capital, plan.numero(f, ColPlan.CAPITAL), centavo)
            assertEquals(
                "Interés total, $donde",
                mes.interes,
                plan.numero(f, ColPlan.INTERES) + plan.numero(f, ColPlan.INTERES_CREDITO),
                centavo,
            )
            assertEquals("Capital de créditos, $donde", mes.credito, plan.numero(f, ColPlan.CAPITAL_CREDITO), centavo)
            assertEquals("Cargos fijos, $donde", mes.fijos, plan.numero(f, ColPlan.FIJOS), centavo)
            assertEquals("Total exigido, $donde", mes.exigido, plan.numero(f, ColPlan.EXIGIDO), centavo)
            assertEquals("Saldo al cierre, $donde", mes.saldoAlCierre, plan.numero(f, ColPlan.SALDO_CIERRE), centavo)
        }
    }

    @Test
    fun `el escenario sosteniendo reproduce el motor con presupuesto`() {
        val hoja = libroEvaluado().getSheet(Hojas.SOSTENIENDO)
        val esperado = MotorProyeccion.proyectar(
            portafolio.snapshot,
            presupuestoMensual = portafolio.pagoDelProximoMes,
        )

        esperado.meses.forEach { mes ->
            val f = Plano.PRIMERA_FILA + mes.numero - 1
            val donde = "mes ${mes.numero}"

            assertEquals("Capital de tarjetas, $donde", mes.capital, hoja.numero(f, ColSostener.CAPITAL), centavo)
            assertEquals(
                "Interés total, $donde",
                mes.interes,
                hoja.numero(f, ColSostener.INTERES) + hoja.numero(f, ColSostener.INTERES_CREDITO),
                centavo,
            )
            assertEquals("Prepago aplicado, $donde", mes.prepago, hoja.numero(f, ColSostener.PREPAGO), centavo)
            assertEquals("Total girado, $donde", mes.pago, hoja.numero(f, ColSostener.PAGADO), centavo)
        }
    }

    @Test
    fun `el pago del proximo mes coincide con el desglose de la app`() {
        val resumen = libroEvaluado().getSheet(Hojas.RESUMEN)

        assertEquals(
            portafolio.pagoDelProximoMes,
            resumen.cifra("Total a pagar"),
            centavo,
        )
    }

    // --- Que siga siendo funcional -------------------------------------------

    @Test
    fun `editar la tasa del producto re-precia todas sus deudas`() {
        val libro = libroEvaluado()
        val evaluador = libro.creationHelper.createFormulaEvaluator()

        val interesAntes = libro.getSheet(Hojas.PLAN).numero(Plano.PRIMERA_FILA, ColPlan.INTERES)

        // Se dobla la tasa de la tarjeta, que es lo que haría el usuario.
        libro.getSheet(Hojas.PRODUCTOS)
            .getRow(Plano.PRIMERA_FILA - 1)
            .getCell(ColProducto.TASA_MENSUAL)
            .setCellValue(tarjeta.tasaMensual!! * 2)

        evaluador.clearAllCachedResultValues()
        evaluador.evaluateAll()

        val interesDespues = libro.getSheet(Hojas.PLAN).numero(Plano.PRIMERA_FILA, ColPlan.INTERES)

        // No es exactamente el doble: las compras a una cuota siguen al 0 %.
        assertTrue(
            "El interés no reaccionó a la tasa: $interesAntes → $interesDespues",
            interesDespues > interesAntes * 1.5,
        )
    }

    @Test
    fun `una deuda escrita en una fila de reserva entra al plan`() {
        val libro = libroEvaluado()
        val evaluador = libro.creationHelper.createFormulaEvaluator()

        val capitalAntes = libro.getSheet(Hojas.PLAN).numero(Plano.PRIMERA_FILA, ColPlan.CAPITAL)

        // La primera fila libre de «Deudas», rellenada como lo haría el usuario:
        // solo las columnas amarillas.
        val libre = Plano.PRIMERA_FILA + portafolio.snapshot.obligaciones.size
        libro.getSheet(Hojas.DEUDAS).getRow(libre - 1).apply {
            getCell(ColDeuda.PRODUCTO).setCellValue(tarjeta.alias)
            getCell(ColDeuda.DESCRIPCION).setCellValue("Computador nuevo")
            getCell(ColDeuda.CUOTA_CAPITAL).setCellValue(200_000.0)
            getCell(ColDeuda.RESTANTES).setCellValue(24.0)
            getCell(ColDeuda.TOTALES).setCellValue(24.0)
            getCell(ColDeuda.FINANCIADA).setCellValue("Sí")
        }

        evaluador.clearAllCachedResultValues()
        evaluador.evaluateAll()

        val plan = libro.getSheet(Hojas.PLAN)
        assertEquals(
            "La deuda nueva no entró al capital del primer mes",
            capitalAntes + 200_000.0,
            plan.numero(Plano.PRIMERA_FILA, ColPlan.CAPITAL),
            centavo,
        )
        assertEquals(
            "Y tampoco al saldo",
            200_000.0 * 24,
            libro.getSheet(Hojas.RESUMEN).cifra("· En tarjetas") -
                portafolio.snapshot.saldoUtilizado,
            centavo,
        )
    }

    /**
     * El lector de la app es un segundo parser, independiente de POI, y de los
     * exigentes: si lo que escribe `XlsxWriter` no fuera un `.xlsx` de verdad,
     * aquí se notaría aunque POI hubiera sido indulgente.
     */
    @Test
    fun `el propio lector de la app puede volver a abrir el libro`() {
        val bytes = ByteArrayOutputStream()
            .also { ExportadorExcel.escribir(datos, it) }
            .toByteArray()

        val hojas = ByteArrayInputStream(bytes).use { com.fime.importer.XlsxReader.leerHojas(it) }

        assertEquals(
            listOf(
                Hojas.RESUMEN, Hojas.PARAMETROS, Hojas.PRODUCTOS, Hojas.DEUDAS,
                Hojas.CREDITOS, Hojas.SALDOS, Hojas.CATEGORIAS, Hojas.PLAN,
                Hojas.CREDITOS_MES, Hojas.SOSTENIENDO, Hojas.MOVIMIENTOS, Hojas.GUIA,
            ),
            hojas.map { it.nombre },
        )

        // Un libro que no se pueda mandar por WhatsApp no sirve de nada.
        assertTrue("El libro pesa ${bytes.size / 1024} KB", bytes.size < 4 * 1024 * 1024)

        // Se deja una copia para poder abrirla a mano: un generador de hojas de
        // cálculo se revisa mirando el archivo, no solo pasando los tests.
        val muestra = java.io.File("build/muestra-fime.xlsx")
        muestra.parentFile?.mkdirs()
        muestra.writeBytes(bytes)
        println("Libro de muestra: ${muestra.absolutePath} (${bytes.size / 1024} KB)")
    }

    @Test
    fun `un portafolio vacio genera un libro que se abre igual`() {
        val libro = libroEvaluado(DatosExportacion.VACIO.copy(hoy = hoy))

        assertEquals(0.0, libro.getSheet(Hojas.RESUMEN).cifra("Deuda total"), centavo)
        assertEquals(0.0, libro.getSheet(Hojas.PLAN).numero(Plano.PRIMERA_FILA, ColPlan.EXIGIDO), centavo)
    }
}
