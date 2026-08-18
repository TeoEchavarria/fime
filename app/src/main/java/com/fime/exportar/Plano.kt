package com.fime.exportar

import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Statement
import com.fime.domain.AmortizationEngine
import com.fime.domain.CalculadoraSaldo
import com.fime.domain.SaldoDerivado
import com.fime.domain.simulador.CreditoFrances
import com.fime.domain.simulador.Obligacion
import java.time.ZoneId

/** Un producto con todo lo que el libro necesita de él, resuelto una sola vez. */
internal data class ProductoResuelto(
    val instrumento: Instrumento,
    /** El nombre único con el que se le busca desde las demás hojas. */
    val nombre: String,
    val extracto: Statement?,
    val saldo: SaldoDerivado,
    /** La tasa mensual con la que el plan lo proyecta. */
    val tasaMensual: Double,
    /** Cuota de manejo en una tarjeta, seguro y otros conceptos en un crédito. */
    val cargosFijos: Double,
)

/** Un sumando del saldo de un producto, listo para escribirse como fila. */
internal data class TerminoDeSaldo(
    val producto: String,
    val concepto: String,
    val origen: String,
    val valor: Double,
)

/** Los nombres de las pestañas, en el orden en que aparecen en el libro. */
internal object Hojas {
    const val RESUMEN = "Resumen"
    const val PARAMETROS = "Parámetros"
    const val PRODUCTOS = "Productos"
    const val DEUDAS = "Deudas"
    const val CREDITOS = "Créditos"
    const val SALDOS = "Saldos"
    const val CATEGORIAS = "Categorías"
    const val PLAN = "Plan base"
    const val CREDITOS_MES = "Créditos mes a mes"
    const val SOSTENIENDO = "Sosteniendo"
    const val MOVIMIENTOS = "Movimientos"
    const val GUIA = "Cómo se calcula"
}

/**
 * Los rangos con nombre del libro.
 *
 * Todo lo que una hoja necesite de otra pasa por aquí. Es lo que permite que el
 * usuario inserte o borre filas en `Deudas` sin romper nada: Excel corre el
 * rango con nombre y las once hojas siguen apuntando a la tabla entera.
 *
 * Sin acentos ni espacios a propósito: Excel los admite, pero un nombre con
 * tilde escrito desde otra configuración regional es una fuente de sorpresas que
 * no compensa.
 */
internal object Nombres {
    const val INGRESO = "Ingreso_mensual"
    const val PRESUPUESTO = "Presupuesto_mensual"
    const val PRIMERA_CUOTA = "Fecha_primera_cuota"
    const val UMBRAL_CARGA = "Umbral_carga"
    const val CARGOS_TARJETAS = "Cargos_fijos_tarjetas"

    const val PRODUCTOS_NOMBRE = "Productos_nombre"
    const val PRODUCTOS_TIPO = "Productos_tipo"
    const val PRODUCTOS_TASA = "Productos_tasa"
    const val PRODUCTOS_CARGOS = "Productos_cargos_fijos"
    const val PRODUCTOS_SALDO = "Productos_saldo"
    const val PRODUCTOS_CUPO = "Productos_cupo"

    const val DEUDAS_PRODUCTO = "Deudas_producto"
    const val DEUDAS_CATEGORIA = "Deudas_categoria"
    const val DEUDAS_CAPITAL = "Deudas_cuota_capital"
    const val DEUDAS_RESTANTES = "Deudas_cuotas_restantes"
    const val DEUDAS_TASA = "Deudas_tasa"
    const val DEUDAS_SALDO = "Deudas_saldo"
    const val DEUDAS_INTERES_CUOTA = "Deudas_interes_por_cuota"
    const val DEUDAS_INTERES_MES = "Deudas_interes_del_mes"
    const val DEUDAS_CUOTA = "Deudas_cuota_del_mes"
    const val DEUDAS_INTERES = "Deudas_interes_remanente"
    const val DEUDAS_AHORRO = "Deudas_ahorro_por_peso"

    const val CREDITOS_NOMBRE = "Creditos_nombre"
    const val CREDITOS_CATEGORIA = "Creditos_categoria"
    const val CREDITOS_SALDO = "Creditos_saldo"
    const val CREDITOS_TASA = "Creditos_tasa"
    const val CREDITOS_CUOTA = "Creditos_cuota_total"
    const val CREDITOS_CARGOS = "Creditos_cargos_fijos"
    const val CREDITOS_DISPONIBLE = "Creditos_disponible"
    const val CREDITOS_MESES = "Creditos_meses_restantes"
    const val CREDITOS_INTERES = "Creditos_interes_remanente"

    const val PLAN_CAPITAL = "Plan_capital_tarjetas"
    const val PLAN_INTERES = "Plan_interes_tarjetas"
    const val PLAN_INTERES_CREDITO = "Plan_interes_creditos"
    const val PLAN_CAPITAL_CREDITO = "Plan_capital_creditos"
    const val PLAN_FIJOS = "Plan_cargos_fijos"
    const val PLAN_EXIGIDO = "Plan_exigido"
    const val PLAN_ACTIVO = "Plan_meses_con_deuda"
    const val PLAN_CARGA = "Plan_carga"

    const val SOST_CAPITAL = "Sosteniendo_capital_tarjetas"
    const val SOST_CAPITAL_CREDITO = "Sosteniendo_capital_creditos"
    const val SOST_INTERES = "Sosteniendo_interes_tarjetas"
    const val SOST_INTERES_CREDITO = "Sosteniendo_interes_creditos"
    const val SOST_PAGADO = "Sosteniendo_total_pagado"
    const val SOST_ACTIVO = "Sosteniendo_meses_con_deuda"

    const val CATEGORIAS_NOMBRE = "Categorias_nombre"

    const val SALDOS_PRODUCTO = "Saldos_producto"
    const val SALDOS_VALOR = "Saldos_valor"
}

/**
 * Dónde queda cada cosa dentro del libro.
 *
 * Las hojas se escriben por separado pero se referencian entre sí, así que las
 * posiciones se calculan **una vez, aquí**, y no dentro de cada hoja. Es lo que
 * evita el error clásico de este tipo de generador: añadir una fila de título en
 * una hoja y desplazar en silencio el rango que otras tres estaban sumando.
 */
internal class Plano(datos: DatosExportacion) {

    val obligaciones: List<Obligacion> = datos.portafolio.snapshot.obligaciones
    val creditos: List<CreditoFrances> = datos.portafolio.snapshot.creditos

    /**
     * El nombre con el que cada producto aparece en todo el libro.
     *
     * Las hojas se buscan entre sí por nombre (`INDEX`/`MATCH`, `SUMIF`), así que
     * dos productos que se llamen igual harían que las deudas de uno se sumaran
     * al otro sin avisar. Cuando el alias se repite se le pega el número: dos
     * "Visa" pasan a ser "Visa (3480)" y "Visa (0135)".
     */
    private val nombres: Map<Long, String> = datos.productos
        .groupBy { it.alias.trim().ifEmpty { "Producto" } }
        .flatMap { (alias, repetidos) ->
            repetidos.map { producto ->
                producto.id to if (repetidos.size == 1) alias else "$alias (${producto.last4})"
            }
        }
        .toMap()

    fun nombreDe(instrumentoId: Long): String = nombres[instrumentoId] ?: "Producto $instrumentoId"

    /** Cada producto con lo que el libro necesita de él, ya resuelto una sola vez. */
    val productos: List<ProductoResuelto> = datos.productos.map { instrumento ->
        val movimientos = datos.movimientos.filter { it.instrumentoId == instrumento.id }
        val extracto = datos.extractos
            .filter { it.instrumentoId == instrumento.id }
            .maxByOrNull { it.periodoFin }

        ProductoResuelto(
            instrumento = instrumento,
            nombre = nombreDe(instrumento.id),
            extracto = extracto,
            saldo = CalculadoraSaldo.calcular(
                tipo = instrumento.tipo,
                ancla = extracto,
                movimientos = movimientos,
                hoy = datos.hoy.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            ),
            // La tasa que el plan usa de verdad, que no siempre es la nominal:
            // una tarjeta sin detalle de compras se reconstruye calibrada contra
            // el interés que el extracto ya cobró. Escribir la nominal aquí haría
            // que el libro recalculara con una tasa que la app no usó.
            tasaMensual = obligaciones
                .filter { it.instrumentoId == instrumento.id && it.tasaMensual > 0.0 }
                .maxOfOrNull { it.tasaMensual }
                ?: creditos.firstOrNull { it.id == instrumento.id }?.tasaMensual
                ?: instrumento.tasaMensual
                ?: instrumento.tasaEfectivaAnual
                    ?.let { AmortizationEngine.mensualDesdeEfectivaAnual(it) }
                ?: 0.0,
            cargosFijos = datos.portafolio.productos
                .firstOrNull { it.instrumentoId == instrumento.id }
                ?.cargosFijos
                ?: 0.0,
        )
    }

    /**
     * Los sumandos de todos los saldos, uno por fila.
     *
     * Es lo que convierte cada saldo de una cifra en una cuenta: en la hoja
     * `Saldos` se ve "facturado en el corte + compras sin facturar − pagos
     * posteriores", y el saldo del producto es la suma de esas filas, no un
     * número puesto a mano.
     */
    val terminosDeSaldo: List<TerminoDeSaldo> = productos.flatMap { producto ->
        producto.saldo.terminos.map { termino ->
            TerminoDeSaldo(producto.nombre, termino.concepto, termino.origen.orEmpty(), termino.valor)
        }
    }

    val filasSaldos: Int = maxOf(terminosDeSaldo.size, 1)
    val ultimaFilaSaldos = PRIMERA_FILA + filasSaldos - 1

    fun rangoSaldos(columna: Int) = rango(Hojas.SALDOS, columna, ultimaFilaSaldos)

    /**
     * Cuántos meses se proyectan.
     *
     * No son los 360 del motor: un libro con 360 filas por hoja y una columna
     * por deuda en la de escenarios pesa varios megas para responder lo mismo.
     * Se toma el plan que ya calculó la app y se le deja holgura de sobra para
     * que siga sirviendo después de editarlo —subir una tasa alarga el plazo— y
     * se respeta el tope del motor.
     */
    val meses: Int = datos.portafolio.base.meses.size
        .let { calculado -> maxOf(MESES_MINIMOS, calculado + HOLGURA_MESES) }
        .coerceAtMost(MAX_MESES)

    /** Filas de la tabla, ya con las de reserva para poder añadir conceptos. */
    val filasProductos: Int = datos.productos.size + RESERVA_PRODUCTOS
    val filasDeudas: Int = obligaciones.size + RESERVA_DEUDAS
    val filasCreditos: Int = creditos.size + RESERVA_CREDITOS
    val filasCategorias: Int = datos.categorias.size + RESERVA_CATEGORIAS
    val filasMovimientos: Int = maxOf(datos.movimientos.size, 1)

    /**
     * Ranuras de la grilla de escenarios: una columna por deuda.
     *
     * A diferencia del plan base —que suma con `SUMPRODUCT` sobre la tabla y no
     * tiene tope—, el escenario con prepago necesita seguir el saldo de cada
     * deuda mes a mes, y eso son columnas físicas. Se abren tantas como filas
     * tenga la tabla de deudas, de modo que cualquier fila que el usuario llene
     * ahí tenga su ranura esperándola.
     */
    val ranurasDeudas: Int = filasDeudas
    val ranurasCreditos: Int = filasCreditos

    val ultimaFilaProductos = PRIMERA_FILA + filasProductos - 1
    val ultimaFilaDeudas = PRIMERA_FILA + filasDeudas - 1
    val ultimaFilaCreditos = PRIMERA_FILA + filasCreditos - 1
    val ultimaFilaCategorias = PRIMERA_FILA + filasCategorias - 1

    /** El rango vertical de una columna de una tabla, listo para una fórmula. */
    fun rango(hoja: String, columna: Int, ultimaFila: Int): String =
        Ref.en(hoja, Ref.rangoVertical(columna, PRIMERA_FILA, ultimaFila))

    fun rangoProductos(columna: Int) = rango(Hojas.PRODUCTOS, columna, ultimaFilaProductos)
    fun rangoDeudas(columna: Int) = rango(Hojas.DEUDAS, columna, ultimaFilaDeudas)
    fun rangoCreditos(columna: Int) = rango(Hojas.CREDITOS, columna, ultimaFilaCreditos)
    fun rangoCategorias(columna: Int) = rango(Hojas.CATEGORIAS, columna, ultimaFilaCategorias)

    /** Fila de la hoja que corresponde al mes [numero] (base 1) de la proyección. */
    fun filaDelMes(numero: Int): Int = PRIMERA_FILA + numero - 1

    val ultimaFilaMeses = filaDelMes(meses)

    fun rangoMeses(hoja: String, columna: Int): String =
        Ref.en(hoja, Ref.rangoVertical(columna, PRIMERA_FILA, ultimaFilaMeses))

    companion object {
        /** Fila del título de cada hoja. */
        const val FILA_TITULO = 1

        /** Fila de la explicación que va bajo el título. */
        const val FILA_NOTA = 2

        /** Fila de encabezados de la tabla. Se congela para que no se pierda. */
        const val FILA_ENCABEZADO = 4

        /** Primera fila con datos. Todas las tablas del libro arrancan aquí. */
        const val PRIMERA_FILA = 5

        const val RESERVA_PRODUCTOS = 5
        const val RESERVA_DEUDAS = 15
        const val RESERVA_CREDITOS = 3
        const val RESERVA_CATEGORIAS = 3

        const val MESES_MINIMOS = 72
        const val HOLGURA_MESES = 36

        /** El mismo tope que `MotorProyeccion`: 30 años. */
        const val MAX_MESES = 360
    }
}

// --- Columnas de cada tabla ------------------------------------------------

/** Columnas de la hoja `Productos`. */
internal object ColProducto {
    const val NOMBRE = 0
    const val TIPO = 1
    const val ULTIMOS4 = 2
    const val EMISOR = 3
    const val CUPO = 4
    const val TASA_MENSUAL = 5
    const val TASA_ANUAL = 6
    const val CARGOS_FIJOS = 7
    const val SALDO = 8
    const val CONFIANZA = 9
    const val ULTIMO_CORTE = 10
    const val MINIMO_CORTE = 11
    const val INTERES_CORTE = 12

    /**
     * La tasa que se deduce de lo que el banco ya cobró: `intereses / saldo`.
     *
     * Es la que permite calibrar el modelo contra el extracto en vez de confiar
     * en la nominal. En una tarjeta casi nunca coinciden, y no porque el banco se
     * equivoque: solo la parte diferida causa intereses, así que la tasa efectiva
     * sobre el saldo total siempre sale por debajo de la nominal.
     */
    const val TASA_IMPLICITA = 13
    const val DESVIACION = 14

    /** Lo que suman las deudas de este producto en las hojas `Deudas` y `Créditos`. */
    const val DEUDAS_REGISTRADAS = 15

    /** Lo que el saldo tiene y las deudas no explican. Debería ser cero. */
    const val DIFERENCIA = 16
    const val TOTAL = 17
}

/** Columnas de la hoja `Saldos`, donde cada saldo se abre en sus sumandos. */
internal object ColSaldo {
    const val PRODUCTO = 0
    const val CONCEPTO = 1
    const val ORIGEN = 2
    const val VALOR = 3
    const val TOTAL = 4
}

/** Columnas de la hoja `Deudas`. */
internal object ColDeuda {
    const val PRODUCTO = 0
    const val DESCRIPCION = 1
    const val CATEGORIA = 2
    const val VALOR_ORIGINAL = 3
    const val CUOTA_CAPITAL = 4
    const val RESTANTES = 5
    const val TOTALES = 6
    const val CUOTA_ACTUAL = 7

    /**
     * Si el banco cobra intereses por esta compra.
     *
     * No se deduce del número de cuotas. Lo normal es que sí: a una cuota van al
     * 0 % y las diferidas a la tasa del producto. Pero cuando una tarjeta llega
     * sin detalle de compras, `ConstructorPortafolio` reconstruye **una** deuda a
     * una sola cuota que **sí** causa intereses, calibrada contra lo que el
     * extracto ya cobró. Con la regla "una cuota = 0 %" esa deuda perdería su
     * interés y el libro diría que se debe menos de lo que se debe.
     */
    const val FINANCIADA = 8
    const val TASA = 9
    const val SALDO = 10

    /**
     * Interés que causa una sola cuota pendiente: `tasa × cuota de capital`.
     *
     * Existe para que el plan pueda calcular el interés del mes `m` sin recorrer
     * las deudas una por una. El interés de una deuda en el mes `m` es
     * `tasa·c·(r − m + 1)`, que se abre en `tasa·c·r − (m−1)·tasa·c`: el primer
     * término es [INTERES_DEL_MES] y el segundo, esta columna. Así las dos partes
     * se suman con un `SUMIF` sobre las cuotas restantes y el plan no necesita
     * una fila por deuda.
     */
    const val INTERES_POR_CUOTA = 11

    /** Interés que causa esta deuda el próximo mes: `tasa × capital pendiente`. */
    const val INTERES_DEL_MES = 12
    const val CUOTA_DEL_MES = 13
    const val INTERES_REMANENTE = 14
    const val AHORRO_POR_PESO = 15
    const val TOTAL = 16
}

/** Columnas de la hoja `Créditos`. */
internal object ColCredito {
    const val PRODUCTO = 0
    const val CATEGORIA = 1
    const val SALDO = 2
    const val TASA = 3
    const val CUOTA_TOTAL = 4
    const val CARGOS = 5
    const val DISPONIBLE = 6
    const val INTERES_MES = 7
    const val FACTIBLE = 8
    const val MESES = 9
    const val INTERES_REMANENTE = 10
    const val CUOTA_ACTUAL = 11
    const val TOTAL = 12
}

/** Columnas de la hoja `Categorías`. */
internal object ColCategoria {
    const val NOMBRE = 0
    const val SALDO = 1
    const val CUOTA = 2
    const val INTERES = 3
    const val PARTICIPACION = 4
    const val TOTAL = 5
}

/** Columnas de resumen de `Plan base`. Las auxiliares empiezan después. */
internal object ColPlan {
    const val MES = 0
    const val FECHA = 1
    const val VIVAS = 2
    const val CAPITAL = 3
    const val INTERES = 4
    const val CAPITAL_CREDITO = 5
    const val INTERES_CREDITO = 6
    const val FIJOS = 7
    const val EXIGIDO = 8
    const val SALDO_CIERRE = 9

    /** 1 mientras el mes todavía amortice algo. Sumarla da el plazo. */
    const val ACTIVO = 10
    const val CARGA = 11
    const val TOTAL = 12
}

/** Columnas de resumen de `Créditos mes a mes`. Los bloques por crédito siguen. */
internal object ColCreditoMes {
    const val MES = 0
    const val FECHA = 1
    const val CAPITAL = 2
    const val INTERES = 3
    const val CARGOS = 4
    const val SALDO_INICIO = 5
    const val SALDO_CIERRE = 6
    const val TOTAL = 7
}

/** Columnas de resumen de `Sosteniendo`. Los bloques por deuda siguen. */
internal object ColSostener {
    const val MES = 0
    const val FECHA = 1
    const val VIVAS = 2
    const val CAPITAL = 3
    const val INTERES = 4
    const val CAPITAL_CREDITO = 5
    const val INTERES_CREDITO = 6
    const val FIJOS = 7
    const val EXIGIDO = 8
    const val PRESUPUESTO = 9
    const val EXCEDENTE = 10
    const val PREPAGO = 11
    const val PAGADO = 12
    const val SALDO_CIERRE = 13
    const val ACTIVO = 14
    const val TOTAL = 15
}

/** Columnas de la hoja `Movimientos`. */
internal object ColMovimiento {
    const val FECHA = 0
    const val PRODUCTO = 1
    const val TIPO = 2
    const val DESCRIPCION = 3
    const val CATEGORIA = 4
    const val VALOR = 5
    const val SIGNO = 6
    const val EFECTO = 7
    const val CUOTA = 8
    const val DE = 9
    const val VALOR_CUOTA = 10
    const val FUENTE = 11
    const val ARCHIVO = 12
    const val AUTORIZACION = 13
    const val CONCILIADO = 14
    const val TOTAL = 15
}
