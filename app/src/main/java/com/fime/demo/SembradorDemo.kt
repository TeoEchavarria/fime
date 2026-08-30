package com.fime.demo

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.di.AppContainer
import java.time.LocalDate
import java.time.ZoneId

/**
 * Rellena la base con datos INVENTADOS para el sabor `demo`.
 *
 * Existe para poder enseñar la app en redes sociales sin exponer el estado
 * bancario real. El sabor `demo` se instala como un paquete aparte
 * (`fime.echavarrias.demo`) con su propia base de datos, y aquí se siembra con
 * productos, movimientos y extractos verosímiles pero ficticios: ninguna cifra
 * corresponde a una cuenta de verdad.
 *
 * Las cifras se mantienen coherentes entre sí a propósito: el saldo que muestra
 * cada tarjeta se deriva de `CalculadoraSaldo` como *facturado del extracto +
 * compras sin facturar − abonos posteriores*, así que el extracto de cada
 * tarjeta se arma sumando en código sus propias compras facturadas. Así la
 * vitrina cuadra igual que la app real y las pantallas de detalle no se
 * contradicen.
 *
 * Corre una sola vez y solo bajo `BuildConfig.DEMO`: si ya hay algún producto,
 * no vuelve a tocar nada.
 */
object SembradorDemo {

    private val zona: ZoneId = ZoneId.systemDefault()

    /** El corte de los extractos: hace 8 días. Todo lo "facturado" es anterior. */
    private const val DIAS_CORTE = 8L

    /** epoch millis de hace [dias] días (a mediodía, para no cruzar cambios de día). */
    private fun haceDias(dias: Long): Long =
        LocalDate.now(zona).minusDays(dias).atTime(12, 0).atZone(zona).toInstant().toEpochMilli()

    /** epoch millis dentro de [dias] días. Para la fecha límite de pago, que es futura. */
    private fun enDias(dias: Long): Long =
        LocalDate.now(zona).plusDays(dias).atTime(12, 0).atZone(zona).toInstant().toEpochMilli()

    suspend fun sembrar(container: AppContainer) {
        if (container.instrumentos.hayAlguno()) return

        // --- Productos ------------------------------------------------------
        val cuentaId = container.instrumentos.insertar(
            Instrumento(
                tipo = TipoInstrumento.CUENTA,
                alias = "Ahorros",
                last4 = "0417",
                colorIndex = 3,
                esPredeterminada = true,
                saldoInicial = 4_850_000.0,
            )
        )

        val visaId = container.instrumentos.insertar(
            Instrumento(
                tipo = TipoInstrumento.TARJETA_CREDITO,
                alias = "Visa Oro",
                last4 = "5678",
                colorIndex = 2,
                cupoTotal = 12_000_000.0,
                tasaMensual = 0.0225,
                tasaEfectivaAnual = 0.3068,
            )
        )

        val masterId = container.instrumentos.insertar(
            Instrumento(
                tipo = TipoInstrumento.TARJETA_CREDITO,
                alias = "Mastercard Black",
                last4 = "9012",
                colorIndex = 0,
                cupoTotal = 20_000_000.0,
                tasaMensual = 0.0210,
                tasaEfectivaAnual = 0.2834,
            )
        )

        val creditoId = container.instrumentos.insertar(
            Instrumento(
                tipo = TipoInstrumento.CREDITO,
                alias = "Crédito Vehículo",
                last4 = "3344",
                colorIndex = 1,
                valorInicial = 45_000_000.0,
                tasaMensual = 0.0138,
                categoriaId = Categoria.TRANSPORTE,
            )
        )

        // --- Movimientos ----------------------------------------------------
        val movimientos = mutableListOf<Movimiento>()

        // Cada compra lleva una autorización única e inventada: eso hace que su
        // huella de de-duplicación sea única y ningún movimiento se descarte al
        // sembrar en lote.
        var autorizacion = 480_000

        fun compra(
            instrumentoId: Long,
            dias: Long,
            valor: Double,
            comercio: String,
            categoria: Long,
            facturada: Boolean,
            cuotaActual: Int? = null,
            cuotaTotal: Int? = null,
        ) {
            autorizacion += 1
            movimientos += Movimiento(
                instrumentoId = instrumentoId,
                tipo = TipoMovimiento.COMPRA,
                fechaHora = haceDias(dias),
                valor = valor,
                contraparte = comercio,
                categoriaId = categoria,
                numeroAutorizacion = autorizacion.toString(),
                cuotaActual = cuotaActual,
                cuotaTotal = cuotaTotal,
                valorCuota = cuotaTotal?.let { valor / it },
                // Lo facturado entra por extracto y ya está conciliado; lo
                // reciente entra "por SMS" y aún no aparece en ningún corte.
                fuente = if (facturada) FuenteMovimiento.EXTRACTO else FuenteMovimiento.SMS,
                conciliado = facturada,
            )
        }

        fun abono(instrumentoId: Long, dias: Long, valor: Double) {
            autorizacion += 1
            movimientos += Movimiento(
                instrumentoId = instrumentoId,
                tipo = TipoMovimiento.ABONO,
                fechaHora = haceDias(dias),
                valor = valor,
                contraparte = "Pago desde Ahorros",
                numeroAutorizacion = autorizacion.toString(),
                fuente = FuenteMovimiento.SMS,
            )
        }

        // Visa Oro — compras facturadas (entran en el extracto de esta tarjeta).
        compra(visaId, 30, 342_900.0, "ÉXITO EL POBLADO", Categoria.ALIMENTACION, facturada = true)
        compra(visaId, 27, 195_000.0, "TERPEL LAS VEGAS", Categoria.TRANSPORTE, facturada = true)
        compra(visaId, 26, 1_890_000.0, "FALABELLA", Categoria.PERSONAL, facturada = true, cuotaActual = 3, cuotaTotal = 12)
        compra(visaId, 24, 128_450.0, "CARULLA", Categoria.ALIMENTACION, facturada = true)
        compra(visaId, 22, 44_900.0, "NETFLIX.COM", Categoria.PERSONAL, facturada = true)
        compra(visaId, 21, 16_900.0, "SPOTIFY", Categoria.PERSONAL, facturada = true)
        compra(visaId, 19, 53_700.0, "RAPPI PRIME", Categoria.ALIMENTACION, facturada = true)
        compra(visaId, 15, 27_300.0, "UBER TRIP", Categoria.TRANSPORTE, facturada = true)
        compra(visaId, 13, 74_500.0, "CRUZ VERDE", Categoria.VARIOS, facturada = true)
        // Visa Oro — compras posteriores al corte (aún sin facturar).
        compra(visaId, 5, 187_000.0, "AMAZON MKTP", Categoria.PERSONAL, facturada = false)
        compra(visaId, 2, 38_000.0, "CINE COLOMBIA", Categoria.PERSONAL, facturada = false)
        // Visa Oro — abono posterior al corte.
        abono(visaId, 4, 600_000.0)

        // Mastercard Black — compras facturadas.
        compra(masterId, 31, 1_240_000.0, "AVIANCA", Categoria.TRANSPORTE, facturada = true, cuotaActual = 1, cuotaTotal = 12)
        compra(masterId, 29, 210_000.0, "ÉXITO", Categoria.ALIMENTACION, facturada = true)
        compra(masterId, 28, 675_000.0, "HOMECENTER", Categoria.PERSONAL, facturada = true, cuotaActual = 2, cuotaTotal = 6)
        compra(masterId, 25, 349_900.0, "MERCADO LIBRE", Categoria.PERSONAL, facturada = true)
        compra(masterId, 23, 220_000.0, "PRIMAX", Categoria.TRANSPORTE, facturada = true)
        compra(masterId, 20, 168_000.0, "ANDRES CARNE DE RES", Categoria.ALIMENTACION, facturada = true)
        compra(masterId, 18, 419_000.0, "ZARA", Categoria.PERSONAL, facturada = true)
        compra(masterId, 16, 245_600.0, "EPM SERVICIOS", Categoria.VARIOS, facturada = true)
        compra(masterId, 14, 89_900.0, "CLARO POSTPAGO", Categoria.VARIOS, facturada = true)
        // Mastercard Black — compras posteriores al corte.
        compra(masterId, 6, 52_300.0, "DROGUERIA LA REBAJA", Categoria.VARIOS, facturada = false)
        compra(masterId, 3, 96_000.0, "RESTAURANTE EL CIELO", Categoria.ALIMENTACION, facturada = false)
        // Mastercard Black — abono posterior al corte.
        abono(masterId, 5, 700_000.0)

        // Cuenta de Ahorros — flujo del mes (entradas y salidas). No cambia el
        // saldo mostrado (ese es el saldoInicial certificado), pero da vida a la
        // vista mensual: nómina, arriendo, servicios, ahorro.
        fun flujo(tipo: TipoMovimiento, dias: Long, valor: Double, concepto: String) {
            movimientos += Movimiento(
                instrumentoId = cuentaId,
                tipo = tipo,
                fechaHora = haceDias(dias),
                valor = valor,
                contraparte = concepto,
                fuente = FuenteMovimiento.SMS,
            )
        }
        flujo(TipoMovimiento.TRANSFERENCIA_ENTRADA, 6, 5_200_000.0, "Nómina")
        flujo(TipoMovimiento.TRANSFERENCIA_SALIDA, 5, 1_200_000.0, "Arriendo")
        flujo(TipoMovimiento.TRANSFERENCIA_SALIDA, 4, 350_000.0, "Ahorro programado")
        flujo(TipoMovimiento.TRANSFERENCIA_ENTRADA, 3, 480_000.0, "Reembolso")
        flujo(TipoMovimiento.TRANSFERENCIA_SALIDA, 2, 220_000.0, "Servicios públicos")

        container.movimientos.registrarLote(movimientos)

        // --- Extractos ------------------------------------------------------
        // El "facturado" de cada tarjeta se calcula sumando sus propias compras
        // marcadas como facturadas, para que el saldo derivado cuadre exactamente.
        val facturadoVisa = movimientos
            .filter { it.instrumentoId == visaId && it.tipo == TipoMovimiento.COMPRA && it.conciliado }
            .sumOf { it.valor }
        val facturadoMaster = movimientos
            .filter { it.instrumentoId == masterId && it.tipo == TipoMovimiento.COMPRA && it.conciliado }
            .sumOf { it.valor }

        val periodoInicio = haceDias(DIAS_CORTE + 30)
        val periodoFin = haceDias(DIAS_CORTE)
        val pagarAntesDe = enDias(15)

        // Deuda mostrada = facturado + compras sin facturar − abonos posteriores.
        val deudaVisa = facturadoVisa + 187_000 + 38_000 - 600_000
        val deudaMaster = facturadoMaster + 52_300 + 96_000 - 700_000

        container.statements.insertar(
            Statement(
                instrumentoId = visaId,
                periodoInicio = periodoInicio,
                periodoFin = periodoFin,
                pagarAntesDe = pagarAntesDe,
                pagoMinimo = 285_000.0,
                pagoTotal = facturadoVisa,
                saldoTotal = facturadoVisa,
                saldoAnterior = 810_000.0,
                comprasDelMes = facturadoVisa,
                interesesCorrientes = 41_200.0,
                otrosCargos = 18_900.0,
                pagosAbonos = 810_000.0,
                cupoDisponible = 12_000_000.0 - deudaVisa,
            )
        )

        container.statements.insertar(
            Statement(
                instrumentoId = masterId,
                periodoInicio = periodoInicio,
                periodoFin = periodoFin,
                pagarAntesDe = pagarAntesDe,
                pagoMinimo = 398_000.0,
                pagoTotal = facturadoMaster,
                saldoTotal = facturadoMaster,
                saldoAnterior = 1_050_000.0,
                comprasDelMes = facturadoMaster,
                interesesCorrientes = 63_500.0,
                otrosCargos = 25_400.0,
                pagosAbonos = 1_050_000.0,
                cupoDisponible = 20_000_000.0 - deudaMaster,
            )
        )

        // Crédito de vehículo: solo extracto. Su deuda es el saldo de capital, no
        // la cuota; la cuota fija del mes es el pago mínimo.
        container.statements.insertar(
            Statement(
                instrumentoId = creditoId,
                periodoInicio = periodoInicio,
                periodoFin = periodoFin,
                pagarAntesDe = pagarAntesDe,
                pagoMinimo = 1_180_000.0,
                pagoTotal = 1_180_000.0,
                saldoTotal = 28_640_000.0,
                saldoCapital = 28_640_000.0,
                saldoAnterior = 29_644_300.0,
                interesesCorrientes = 395_200.0,
                otrosCargos = 84_300.0,
                pagosAbonos = 1_180_000.0,
                cuotaNumero = 18,
            )
        )
    }
}
