package com.fime.importer

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import com.fime.data.repo.InstrumentoRepository
import com.fime.data.repo.MovimientoRepository
import com.fime.data.repo.StatementRepository
import com.fime.domain.AmortizationEngine
import kotlinx.coroutines.flow.first
import java.io.InputStream

sealed interface ResultadoImportacion {
    data class Ok(
        val instrumentoId: Long,
        val movimientosNuevos: Int,
        val movimientosDuplicados: Int,
        val yaExistiaElCorte: Boolean,
        /** Cosas que el usuario debería saber sobre lo importado. */
        val avisos: List<String> = emptyList(),
    ) : ResultadoImportacion

    data class Error(val mensaje: String) : ResultadoImportacion

    /**
     * El PDF viene cifrado. Los extractos que el banco envía por correo o
     * WhatsApp usan la cédula como contraseña.
     */
    data class RequiereContrasena(
        val bytes: ByteArray,
        val nombreArchivo: String?,
        val intentoFallido: Boolean = false,
    ) : ResultadoImportacion

    /**
     * El archivo es un export de movimientos y no identifica la tarjeta.
     * Hay que preguntarle al usuario a cuál pertenece antes de guardarlos.
     */
    data class FaltaElegirTarjeta(
        val movimientos: List<MovimientoExportado>,
        val nombreArchivo: String?,
    ) : ResultadoImportacion

    /**
     * Igual que el anterior pero para el export de cuentas: tampoco identifica
     * a cuál pertenece.
     */
    data class FaltaElegirCuenta(
        val movimientos: List<MovimientoCuenta>,
        val nombreArchivo: String?,
    ) : ResultadoImportacion
}

/**
 * Lleva un extracto en Excel a la base de datos.
 *
 * Los movimientos que ya habían entrado por SMS se descartan por la huella de
 * de-duplicación, así que importar un extracto nunca infla la deuda.
 */
class StatementImporter(
    private val instrumentos: InstrumentoRepository,
    private val movimientos: MovimientoRepository,
    private val statements: StatementRepository,
) {

    /**
     * Detecta el tipo de extracto y lo importa.
     *
     * Bancolombia usa formatos distintos para tarjeta de crédito y para créditos
     * con cuota fija, así que primero se leen las filas y se decide con su
     * contenido, no con el nombre del archivo.
     */
    suspend fun importar(
        input: InputStream,
        nombreArchivo: String?,
        contrasenaPdf: String? = null,
    ): ResultadoImportacion {
        // Se lee todo a memoria (los archivos son de pocos KB) para poder mirar
        // el contenido y decidir el formato: un JSON no se puede abrir como ZIP.
        val bytes = try {
            input.readBytes()
        } catch (e: Exception) {
            return ResultadoImportacion.Error("No se pudo leer el archivo: ${e.message}")
        }

        val comoTexto = bytes.take(2048).toByteArray().decodeToString()
        if (JsonBancolombiaParser.reconoce(comoTexto)) {
            return importarJson(bytes.decodeToString())
        }

        val hojas = try {
            // El PDF se reconoce por su firma, no por la extensión del archivo.
            if (PdfTextReader.esPdf(bytes)) {
                listOf(Hoja("pdf", PdfTextReader.leerFilas(bytes, contrasenaPdf)))
            } else {
                XlsxReader.leerHojas(bytes.inputStream())
            }
        } catch (e: PdfProtegidoException) {
            return ResultadoImportacion.RequiereContrasena(bytes, nombreArchivo)
        } catch (e: ContrasenaIncorrectaException) {
            return ResultadoImportacion.RequiereContrasena(bytes, nombreArchivo, intentoFallido = true)
        } catch (e: ExtractoInvalidoException) {
            return ResultadoImportacion.Error(e.message ?: "Formato no reconocido")
        } catch (e: Exception) {
            return ResultadoImportacion.Error("No se pudo leer el archivo: ${e.message}")
        }

        // Para detectar el formato basta con mirar cualquier hoja: la de PESOS es
        // la que trae los datos cuando hay varias.
        val filas = hojas.firstOrNull { it.filas.isNotEmpty() }?.filas ?: emptyList()

        return when {
            CreditoStatementParser.reconoce(filas) -> importarCredito(filas, nombreArchivo)

            CuentaAhorrosParser.reconoce(filas) -> importarAhorros(filas)

            // El export de movimientos no dice a qué tarjeta pertenece, así que
            // no se puede importar sin que el usuario la elija.
            MovimientosParser.reconoce(filas) -> ResultadoImportacion.FaltaElegirTarjeta(
                movimientos = MovimientosParser.leer(filas),
                nombreArchivo = nombreArchivo,
            )

            MovimientosCuentaParser.reconoce(filas) -> ResultadoImportacion.FaltaElegirCuenta(
                movimientos = MovimientosCuentaParser.leer(filas),
                nombreArchivo = nombreArchivo,
            )

            else -> importarTarjeta(hojas, nombreArchivo)
        }
    }

    /**
     * Importa la respuesta JSON de la app del banco: cuentas y tarjetas a la vez.
     *
     * La deuda se toma de `DEUDA_A_LA_FECHA` y no de sumar las transacciones,
     * porque esa suma no cuadra con lo que declara el banco.
     */
    private suspend fun importarJson(texto: String): ResultadoImportacion {
        val extracto = try {
            JsonBancolombiaParser.leer(texto)
        } catch (e: ExtractoInvalidoException) {
            return ResultadoImportacion.Error(e.message ?: "JSON no reconocido")
        }

        var nuevos = 0
        var duplicados = 0
        var primerInstrumento = 0L
        val avisos = mutableListOf<String>()

        for (cuenta in extracto.cuentas) {
            val instrumento = instrumentos.obtenerOAdoptarCuenta(cuenta.last4)
            instrumentos.actualizar(instrumento.copy(saldoInicial = cuenta.saldoDisponible))
            if (primerInstrumento == 0L) primerInstrumento = instrumento.id
            if (cuenta.tieneBolsillos) {
                avisos += "El saldo de ${instrumento.alias} incluye tus bolsillos"
            }
        }

        // El detalle de crédito no trae número de obligación, así que solo se
        // puede aplicar sin ambigüedad si hay un único crédito registrado.
        val creditosRegistrados = instrumentos.observarCreditos().first()
        for (credito in extracto.creditos) {
            val instrumento = creditosRegistrados.singleOrNull()
            if (instrumento == null) {
                avisos += if (creditosRegistrados.isEmpty()) {
                    "Hay un crédito en el archivo pero ninguno registrado: impórtalo primero desde su extracto"
                } else {
                    "El archivo no dice a qué crédito pertenece y tienes ${creditosRegistrados.size}"
                }
                continue
            }

            val mensual = credito.tasaEfectivaAnual
                ?.let { AmortizationEngine.mensualDesdeEfectivaAnual(it) }

            instrumentos.actualizar(
                instrumento.copy(
                    valorInicial = credito.capitalInicial.takeIf { it > 0 } ?: instrumento.valorInicial,
                    tasaMensual = mensual ?: instrumento.tasaMensual,
                    tasaEfectivaAnual = credito.tasaEfectivaAnual ?: instrumento.tasaEfectivaAnual,
                )
            )

            val fecha = credito.proximoPago ?: System.currentTimeMillis()
            statements.insertar(
                Statement(
                    instrumentoId = instrumento.id,
                    periodoInicio = fecha,
                    periodoFin = fecha,
                    pagarAntesDe = fecha,
                    pagoMinimo = credito.cuotaRegular,
                    pagoTotal = credito.cuotaRegular,
                    saldoTotal = credito.saldoTotal,
                    saldoCapital = credito.saldoCapital,
                    saldoAnterior = 0.0,
                    comprasDelMes = 0.0,
                    interesesCorrientes = credito.interesesCausados,
                    otrosCargos = credito.seguroVida,
                    cuotaNumero = credito.cuotasTotales - credito.cuotasRestantes,
                    archivoOrigen = "app del banco (JSON)",
                )
            )
            if (primerInstrumento == 0L) primerInstrumento = instrumento.id
            avisos += "Crédito actualizado: ${credito.cuotasRestantes} cuotas de " +
                "${credito.cuotasTotales} restantes"
        }

        for (tarjeta in extracto.tarjetas) {
            val instrumento = instrumentos.obtenerOCrearPorLast4(
                last4 = tarjeta.last4,
                tipo = TipoInstrumento.TARJETA_CREDITO,
            )
            if (primerInstrumento == 0L) primerInstrumento = instrumento.id

            // El nombre del banco ("VISA GOLD") es mejor que "Tarjeta *5678",
            // pero no pisa el alias que el usuario haya puesto.
            if (instrumento.pendienteDeNombrar && tarjeta.descripcion != null) {
                instrumentos.actualizar(
                    instrumento.copy(
                        alias = tarjeta.descripcion,
                        pendienteDeNombrar = false,
                    )
                )
            }

            guardarCorteJson(tarjeta, instrumento.id)

            val resultado = movimientos.registrarLote(
                tarjeta.transacciones.map { t ->
                    Movimiento(
                        instrumentoId = instrumento.id,
                        tipo = if (t.monto < 0) TipoMovimiento.ABONO else TipoMovimiento.COMPRA,
                        fechaHora = t.fecha,
                        valor = kotlin.math.abs(t.monto),
                        moneda = t.moneda,
                        contraparte = t.descripcion,
                        // refMov es único por transacción: la mejor llave posible
                        // para no duplicar frente a los otros formatos.
                        numeroAutorizacion = t.refMov,
                        cuotaActual = t.cuotasFacturadas.takeIf { t.cuotas > 1 },
                        cuotaTotal = t.cuotas.takeIf { it > 1 },
                        valorCuota = t.valorCuota.takeIf { t.cuotas > 1 },
                        fuente = FuenteMovimiento.EXTRACTO,
                        conciliado = !t.sinFacturar,
                    )
                }
            )
            nuevos += resultado.nuevos
            duplicados += resultado.duplicados

            tarjeta.saldosEnOtraMoneda.forEach { (concepto, valor) ->
                avisos += "$concepto: $valor (no se convierte a pesos)"
            }
        }

        return ResultadoImportacion.Ok(
            instrumentoId = primerInstrumento,
            movimientosNuevos = nuevos,
            movimientosDuplicados = duplicados,
            yaExistiaElCorte = false,
            avisos = avisos,
        )
    }

    /**
     * Guarda el estado de la tarjeta como un corte.
     *
     * Solo se sobrescribe el pago mínimo si el JSON trae uno real: cuando el corte
     * ya se pagó llega en cero, y pisar con eso el mínimo del extracto haría
     * proyectar que no hay nada que pagar.
     */
    private suspend fun guardarCorteJson(tarjeta: TarjetaJson, instrumentoId: Long) {
        val fecha = tarjeta.fechaLimite ?: System.currentTimeMillis()
        val anterior = statements.ultimo(instrumentoId)

        statements.insertar(
            Statement(
                instrumentoId = instrumentoId,
                periodoInicio = fecha,
                periodoFin = fecha,
                pagarAntesDe = fecha,
                pagoMinimo = tarjeta.pagoMinimo ?: anterior?.pagoMinimo ?: 0.0,
                pagoTotal = tarjeta.pagoTotal ?: tarjeta.deudaActual ?: 0.0,
                saldoTotal = tarjeta.deudaActual,
                saldoAnterior = 0.0,
                comprasDelMes = 0.0,
                // El JSON no publica intereses; se conservan los del extracto.
                interesesCorrientes = anterior?.interesesCorrientes ?: 0.0,
                otrosCargos = anterior?.otrosCargos ?: 0.0,
                cupoDisponible = tarjeta.cupoDisponible,
                archivoOrigen = "app del banco (JSON)",
            )
        )
    }

    /**
     * Importa el extracto de una cuenta de ahorros.
     *
     * Es la única fuente del saldo real: los SMS solo reportan movimientos
     * sueltos. Ese saldo se guarda en el instrumento para poder mostrarlo.
     */
    private suspend fun importarAhorros(filas: List<List<String>>): ResultadoImportacion {
        val extracto = CuentaAhorrosParser.leer(filas)

        val last4 = extracto.last4
            ?: return ResultadoImportacion.Error(
                "No se encontró el número de cuenta en el extracto"
            )

        val cuenta = instrumentos.obtenerOAdoptarCuenta(last4)

        // El saldo certificado se guarda como un corte, no solo en el instrumento:
        // sin la FECHA del ancla no se puede calcular "ancla + delta".
        extracto.saldoActual?.let { saldo ->
            instrumentos.actualizar(cuenta.copy(saldoInicial = saldo))

            val corte = extracto.hasta ?: System.currentTimeMillis()
            statements.insertar(
                Statement(
                    instrumentoId = cuenta.id,
                    periodoInicio = extracto.desde ?: corte,
                    periodoFin = corte,
                    pagarAntesDe = corte,
                    pagoMinimo = 0.0,
                    pagoTotal = 0.0,
                    saldoTotal = saldo,
                    saldoAnterior = extracto.saldoAnterior,
                    interesesCorrientes = extracto.intereses,
                    archivoOrigen = "extracto de cuenta",
                )
            )
        }

        val aInsertar = extracto.movimientos.map { m ->
            Movimiento(
                instrumentoId = cuenta.id,
                tipo = if (m.valor >= 0) {
                    TipoMovimiento.TRANSFERENCIA_ENTRADA
                } else {
                    TipoMovimiento.TRANSFERENCIA_SALIDA
                },
                fechaHora = m.fecha,
                valor = kotlin.math.abs(m.valor),
                contraparte = m.descripcion,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            )
        }

        val resultado = movimientos.registrarLote(aInsertar)

        return ResultadoImportacion.Ok(
            instrumentoId = cuenta.id,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = false,
        )
    }

    /**
     * Importa el export de movimientos una vez se sabe la tarjeta.
     *
     * Los movimientos sin fecha de corte son los que todavía no se facturaron:
     * se marcan como no conciliados porque aún pueden cambiar (el banco permite
     * modificarles las cuotas hasta que entran a un corte).
     */
    suspend fun importarMovimientos(
        movimientos_: List<MovimientoExportado>,
        instrumentoId: Long,
    ): ResultadoImportacion {
        val aInsertar = movimientos_.map { m ->
            Movimiento(
                instrumentoId = instrumentoId,
                tipo = clasificarExportado(m),
                fechaHora = m.fecha,
                valor = kotlin.math.abs(m.valor),
                contraparte = m.descripcion,
                moneda = m.moneda,
                // Se cuentan los cortes que ya la facturaron: darlas todas por
                // recién compradas dejaba una diferida de enero a 42 cuotas con
                // las 42 pendientes.
                cuotaActual = m.cuotas?.takeIf { it > 1 }?.let { minOf(m.cuotaActual, it) },
                cuotaTotal = m.cuotas?.takeIf { it > 1 },
                valorCuota = m.cuotas
                    ?.takeIf { it > 1 }
                    ?.let { kotlin.math.abs(m.valor) / it },
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = m.fechaCorte != null,
            )
        }

        val resultado = movimientos.registrarLote(aInsertar)

        // Un pago a la tarjeta es dinero que salió de la cuenta: se registra
        // también ahí para que el saldo de la cuenta lo refleje. Si el usuario
        // además importa el extracto de la cuenta, la huella de de-duplicación
        // evita que la salida quede contada dos veces.
        reflejarPagosEnLaCuenta(aInsertar)

        return ResultadoImportacion.Ok(
            instrumentoId = instrumentoId,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = false,
        )
    }

    /**
     * Registra en la cuenta de ahorros la salida de dinero que corresponde a
     * cada pago de tarjeta.
     */
    private suspend fun reflejarPagosEnLaCuenta(movimientosTarjeta: List<Movimiento>) {
        val pagos = movimientosTarjeta.filter { it.tipo == TipoMovimiento.ABONO }
        if (pagos.isEmpty()) return

        // Sin cuenta registrada no hay dónde reflejarlo; no se inventa una.
        val cuenta = instrumentos.cuentaPrincipal() ?: return

        movimientos.registrarLote(
            pagos.map { pago ->
                Movimiento(
                    instrumentoId = cuenta.id,
                    tipo = TipoMovimiento.TRANSFERENCIA_SALIDA,
                    fechaHora = pago.fechaHora,
                    valor = pago.valor,
                    contraparte = "Pago tarjeta: ${pago.contraparte}",
                    fuente = FuenteMovimiento.EXTRACTO,
                    conciliado = true,
                )
            }
        )
    }

    /** Guarda los movimientos de cuenta una vez se sabe de cuál son. */
    suspend fun importarMovimientosCuenta(
        movs: List<MovimientoCuenta>,
        instrumentoId: Long,
    ): ResultadoImportacion {
        val aInsertar = movs.map { m ->
            Movimiento(
                instrumentoId = instrumentoId,
                tipo = if (m.valor >= 0) {
                    TipoMovimiento.TRANSFERENCIA_ENTRADA
                } else {
                    TipoMovimiento.TRANSFERENCIA_SALIDA
                },
                fechaHora = m.fecha,
                valor = kotlin.math.abs(m.valor),
                contraparte = m.descripcion,
                // La columna "Referencia" del export de cuentas NO identifica la
                // transacción: es el número de la cuenta contraparte, y se repite
                // entre movimientos distintos. Tratarla como autorización hacía
                // que una salida de $50.000 el 09/07 y una entrada de $50.000 el
                // 13/07 —misma cuenta destino— colapsaran en una sola.
                numeroAutorizacion = null,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            )
        }

        val resultado = movimientos.registrarLote(aInsertar)

        return ResultadoImportacion.Ok(
            instrumentoId = instrumentoId,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = false,
        )
    }

    private suspend fun importarTarjeta(
        hojas: List<Hoja>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        val extracto = try {
            XlsxStatementParser.leerLibro(hojas)
        } catch (e: ExtractoInvalidoException) {
            return ResultadoImportacion.Error(e.message ?: "Formato no reconocido")
        }

        val cabecera = extracto.cabecera
        val last4 = cabecera.last4
            ?: return ResultadoImportacion.Error(
                "No se encontró el número de la tarjeta en el extracto"
            )

        val instrumento = instrumentos.obtenerOCrearPorLast4(
            last4 = last4,
            tipo = TipoInstrumento.TARJETA_CREDITO,
        )

        // El extracto es la fuente autorizada del cupo y las tasas: se refrescan
        // en el instrumento con cada importación.
        instrumentos.actualizar(
            instrumento.copy(
                cupoTotal = cabecera.cupoTotal ?: instrumento.cupoTotal,
                tasaMensual = cabecera.tasaMensual ?: instrumento.tasaMensual,
                tasaEfectivaAnual = cabecera.tasaEfectivaAnual ?: instrumento.tasaEfectivaAnual,
            )
        )

        val periodoFin = cabecera.periodoFin
            ?: return ResultadoImportacion.Error(
                "No se encontró la fecha de corte del extracto"
            )

        val yaExistia = statements.yaImportado(instrumento.id, periodoFin)

        val statementId = statements.insertar(
            Statement(
                instrumentoId = instrumento.id,
                periodoInicio = cabecera.periodoInicio ?: periodoFin,
                periodoFin = periodoFin,
                pagarAntesDe = cabecera.pagarAntesDe ?: periodoFin,
                pagoMinimo = cabecera.pagoMinimo,
                pagoTotal = cabecera.pagoTotal,
                saldoTotal = cabecera.pagoTotal,
                saldoAnterior = cabecera.saldoAnterior,
                comprasDelMes = cabecera.comprasDelMes,
                interesesCorrientes = cabecera.interesesCorrientes,
                interesesMora = cabecera.interesesMora,
                otrosCargos = cabecera.otrosCargos,
                pagosAbonos = cabecera.pagosAbonos,
                cupoDisponible = cabecera.cupoDisponible,
                archivoOrigen = nombreArchivo,
                saldoOtraMoneda = extracto.enOtrasMonedas.firstOrNull()?.pagoTotal,
                otraMoneda = extracto.enOtrasMonedas.firstOrNull()?.moneda,
            )
        )

        val aInsertar = extracto.movimientos.map { m ->
            Movimiento(
                instrumentoId = instrumento.id,
                statementId = statementId,
                tipo = clasificar(m),
                fechaHora = m.fecha,
                // El extracto trae los abonos en negativo; el signo lo aporta el tipo.
                valor = kotlin.math.abs(m.valor),
                contraparte = m.descripcion,
                numeroAutorizacion = m.numeroAutorizacion,
                cuotaActual = m.cuotaActual,
                cuotaTotal = m.cuotaTotal,
                valorCuota = m.valorCuota,
                interesMensual = m.interesMensual,
                interesAnual = m.interesAnual,
                saldoPendiente = m.saldoPendiente,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            )
        }

        val resultado = movimientos.registrarLote(aInsertar)

        return ResultadoImportacion.Ok(
            instrumentoId = instrumento.id,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = yaExistia,
        )
    }

    /**
     * Importa un extracto de crédito con cuota fija.
     *
     * A diferencia de la tarjeta no hay lista de movimientos: el extracto solo
     * informa el estado del préstamo, así que se registra la cuota del mes como
     * un único movimiento para que quede en el histórico.
     */
    private suspend fun importarCredito(
        filas: List<List<String>>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        val credito = CreditoStatementParser.leer(filas)

        val last4 = credito.last4
            ?: return ResultadoImportacion.Error(
                "No se encontró el número de obligación en el extracto"
            )

        val instrumento = instrumentos.obtenerOCrearPorLast4(
            last4 = last4,
            tipo = TipoInstrumento.CREDITO,
        )

        // El crédito solo publica la tasa efectiva anual; la mensual se deriva.
        val tasaMensual = credito.tasaEfectivaAnual
            ?.let { AmortizationEngine.mensualDesdeEfectivaAnual(it) }

        instrumentos.actualizar(
            instrumento.copy(
                valorInicial = credito.valorInicial ?: instrumento.valorInicial,
                tasaMensual = tasaMensual ?: instrumento.tasaMensual,
                tasaEfectivaAnual = credito.tasaEfectivaAnual ?: instrumento.tasaEfectivaAnual,
            )
        )

        val fechaCorte = credito.fechaCorte
            ?: return ResultadoImportacion.Error("No se encontró la fecha de corte del extracto")

        val yaExistia = statements.yaImportado(instrumento.id, fechaCorte)

        val statementId = statements.insertar(
            statementDeCredito(credito, instrumento.id, fechaCorte, nombreArchivo)
        )

        val cuotaDelMes = Movimiento(
            instrumentoId = instrumento.id,
            statementId = statementId,
            tipo = TipoMovimiento.CARGO,
            fechaHora = credito.fechaPago ?: fechaCorte,
            valor = credito.cuotaTotal,
            contraparte = "Cuota ${credito.cuotaNumero ?: "-"} del crédito",
            cuotaActual = credito.cuotaNumero,
            fuente = FuenteMovimiento.EXTRACTO,
            conciliado = true,
        )

        val resultado = movimientos.registrarLote(listOf(cuotaDelMes))

        return ResultadoImportacion.Ok(
            instrumentoId = instrumento.id,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = yaExistia,
        )
    }

    /**
     * Deduce el tipo de movimiento a partir del signo y la descripción.
     * El extracto no trae una columna de tipo.
     */
    private fun clasificar(m: ExtractoMovimiento): TipoMovimiento {
        // Mismo criterio que en el export: manda el signo. En el extracto los
        // abonos ya vienen en negativo.
        if (m.valor < 0) return TipoMovimiento.ABONO

        val texto = m.descripcion.uppercase()
        return when {
            texto.contains("AVANCE") -> TipoMovimiento.AVANCE
            texto.contains("INTERES") ||
                texto.contains("CUOTA DE MANEJO") ||
                texto.contains("SEGURO") ||
                texto.contains("IMPUESTO") -> TipoMovimiento.CARGO

            else -> TipoMovimiento.COMPRA
        }
    }
}

/**
 * Reconstruye las compras diferidas vigentes a partir de los movimientos del
 * último extracto, para alimentar la proyección de pago mínimo.
 */
fun comprasDiferidasDe(movimientos: List<Movimiento>): List<com.fime.domain.CompraDiferida> =
    movimientos.mapNotNull { m ->
        val total = m.cuotaTotal ?: return@mapNotNull null
        val actual = m.cuotaActual ?: return@mapNotNull null
        val cuota = m.valorCuota ?: return@mapNotNull null
        val restantes = total - actual + 1
        // Las compras a una sola cuota no dejan saldo diferido.
        if (total <= 1 || restantes <= 0) return@mapNotNull null

        com.fime.domain.CompraDiferida(
            descripcion = m.contraparte,
            valorCuota = cuota,
            cuotasRestantes = restantes,
        )
    }

/**
 * Traduce un extracto de crédito a [Statement].
 *
 * El punto delicado: en un crédito **`pagoTotal` es la cuota del mes** ($467.188),
 * mientras que la deuda es el saldo del crédito ($21.851.648). Van en campos
 * distintos; confundirlos mostraría una deuda 46 veces menor de la real.
 */
internal fun statementDeCredito(
    credito: ExtractoCredito,
    instrumentoId: Long,
    fechaCorte: Long,
    nombreArchivo: String?,
) = Statement(
    instrumentoId = instrumentoId,
    periodoInicio = fechaCorte,
    periodoFin = fechaCorte,
    pagarAntesDe = credito.fechaPago ?: fechaCorte,
    // La cuota es obligatoria: mínimo y total coinciden.
    pagoMinimo = credito.cuotaTotal,
    pagoTotal = credito.cuotaTotal,
    // Lo que de verdad se debe.
    saldoTotal = credito.saldoCredito,
    saldoCapital = credito.saldoCapital,
    saldoAnterior = 0.0,
    comprasDelMes = 0.0,
    interesesCorrientes = credito.interesCorriente,
    interesesMora = credito.interesMora,
    otrosCargos = credito.seguroVida + credito.otrosConceptos,
    cuotaNumero = credito.cuotaNumero,
    archivoOrigen = nombreArchivo,
)

/**
 * Clasifica un movimiento del export de tarjetas por su signo.
 *
 * La convención del banco: **positivo suma a la deuda** (una compra o un cargo)
 * y **negativo la baja** (un pago). El signo manda sobre la descripción.
 */
internal fun clasificarExportado(m: MovimientoExportado): TipoMovimiento {
    // El SIGNO decide, no la descripción. Mirar el texto primero clasificaba
    // "MERCADO PAGO COLOMBIA" como abono —por contener "PAGO"— y una compra de
    // $292.000 terminaba restando deuda en vez de sumarla.
    if (m.valor < 0) return TipoMovimiento.ABONO

    val texto = m.descripcion.uppercase()
    return when {
        texto.contains("AVANCE") -> TipoMovimiento.AVANCE
        texto.contains("INTERES") ||
            texto.contains("CUOTA DE MANEJO") ||
            texto.contains("SEGURO") ||
            texto.contains("IMPUESTO") -> TipoMovimiento.CARGO

        else -> TipoMovimiento.COMPRA
    }
}
