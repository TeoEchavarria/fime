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
            // Pedir la contraseña solo tiene sentido si todavía no se dio. Si ya
            // venía una y el PDF sigue sin abrirse, el problema no es la clave
            // sino el tipo de protección, y volver a abrir el mismo diálogo deja
            // al usuario en un bucle mudo: ni error, ni datos, ni pista.
            return if (contrasenaPdf.isNullOrEmpty()) {
                ResultadoImportacion.RequiereContrasena(bytes, nombreArchivo)
            } else {
                ResultadoImportacion.Error(
                    "Este PDF usa una protección que la app todavía no sabe abrir. " +
                        "Ábrelo con otro lector y vuelve a guardarlo sin contraseña."
                )
            }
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

        // Ningún fallo puede quedarse mudo. Los parsers avisan de lo que
        // esperan con `ExtractoInvalidoException`, pero un archivo con una forma
        // que nadie previó rompe de cualquier otra manera —un índice, un número
        // que no parsea—, y esa excepción salía del importador sin que la
        // pantalla mostrara error ni datos: el usuario se quedaba mirando.
        return try {
            despachar(filas, hojas, nombreArchivo)
        } catch (e: ExtractoInvalidoException) {
            ResultadoImportacion.Error(e.message ?: "Formato no reconocido")
        } catch (e: Exception) {
            ResultadoImportacion.Error(
                "No se pudo interpretar el archivo: ${e.message ?: e::class.simpleName}"
            )
        }
    }

    /** Elige el parser que corresponde al archivo y lo importa. */
    private suspend fun despachar(
        filas: List<List<String>>,
        hojas: List<Hoja>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        return when {
            // Nu va primero porque su extracto es el más específico: se reconoce
            // por el NIT del emisor, así que nunca se confunde con otro banco.
            NuTarjetaParser.reconoce(filas) -> importarTarjetaNu(filas, nombreArchivo)

            NuCuentaParser.reconoce(filas) -> importarCuentaNu(filas, nombreArchivo)

            // Va antes que el extracto de ahorros porque ambos dicen "Cuenta de
            // Ahorros": este es la lista de movimientos, no el corte certificado.
            MovimientosCuentaPdfParser.reconoce(filas) -> elegirCuentaPdf(filas, nombreArchivo)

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

            // El extracto de tarjeta en PDF: los movimientos son los mismos que
            // en el Excel, pero el resumen se maqueta distinto y necesita su
            // propia lectura.
            // Solo si el archivo ES un PDF. El Excel del mismo extracto también
            // trae las cabeceras "Información de la Tarjeta" y "Resumen Saldo
            // Total", y reconocerlo por su contenido mandaba los .xlsx de tarjeta
            // por el lector de PDF, que no encuentra el número de la tarjeta: el
            // extracto Amex de septiembre de 2026 no se podía importar.
            vieneDePdf(hojas) && ExtractoTarjetaPdfParser.reconoce(filas) ->
                importarTarjetaPdf(filas, nombreArchivo)

            else -> importarTarjeta(hojas, nombreArchivo)
        }
    }

    private fun vieneDePdf(hojas: List<Hoja>): Boolean = hojas.singleOrNull()?.nombre == "pdf"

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
     * Importa el extracto de la tarjeta de crédito de Nu.
     *
     * Es el formato más rico de los que entra a la app: Nu publica **compra por
     * compra** su tasa, la cuota de capital del mes y el saldo que queda vivo,
     * que es justo lo que el simulador necesita y que con Bancolombia hay que
     * inferir del pago mínimo. Por eso aquí no se infiere nada.
     *
     * El capital se toma de la columna "Restante por pagar" y no de la etiqueta
     * "n de m": ver [MovimientoNu.cuotasRestantes].
     */
    private suspend fun importarTarjetaNu(
        filas: List<List<String>>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        val extracto = try {
            NuTarjetaParser.leer(filas)
        } catch (e: ExtractoInvalidoException) {
            return ResultadoImportacion.Error(e.message ?: "Formato no reconocido")
        }

        val last4 = extracto.last4
            ?: return ResultadoImportacion.Error(
                "No se encontró el número de la tarjeta en el extracto de Nu"
            )

        // El último día FACTURADO, no el de la fecha de corte. Nu las imprime
        // aparte —"Periodo facturado 20 JUL - 19 AGO" y "Fecha de corte 20 AGO"—
        // y difieren en un día. `periodoFin` es lo que separa este corte del
        // siguiente en toda la app, así que tiene que ser el último día incluido:
        // con el 20 de agosto, una compra de ese día caía en el corte que ya
        // cerró, y el ciclo se proyectaba al 20 de septiembre en vez del 19.
        val periodoFin = extracto.periodoFin
            ?: extracto.fechaCorte
            ?: return ResultadoImportacion.Error("No se encontró la fecha de corte del extracto")

        val instrumento = instrumentos.obtenerOCrearPorLast4(
            last4 = last4,
            tipo = TipoInstrumento.TARJETA_CREDITO,
        )

        // Nu no publica una tasa de la tarjeta, solo la de cada compra. Como
        // respaldo —para los movimientos que entran por SMS, que no traen tasa—
        // se guarda la más cara de las vigentes, que es el supuesto prudente.
        val tasaMensual = extracto.compras.mapNotNull { it.tasaMensual }.maxOrNull()

        instrumentos.actualizar(
            instrumento.copy(
                // El extracto es la fuente autorizada del emisor: si estos cuatro
                // dígitos vienen en un extracto de Nu, la tarjeta es de Nu.
                emisor = "Nu",
                cupoTotal = extracto.cupoTotal ?: instrumento.cupoTotal,
                tasaMensual = tasaMensual ?: instrumento.tasaMensual,
                tasaEfectivaAnual = tasaMensual
                    ?.let { AmortizationEngine.efectivaAnualDesdeMensual(it) }
                    ?: instrumento.tasaEfectivaAnual,
            )
        )

        val yaExistia = statements.yaImportado(instrumento.id, periodoFin)
        val periodoInicio = extracto.periodoInicio ?: periodoFin

        val statementId = statements.insertar(
            Statement(
                instrumentoId = instrumento.id,
                periodoInicio = periodoInicio,
                periodoFin = periodoFin,
                pagarAntesDe = extracto.fechaLimitePago ?: periodoFin,
                pagoMinimo = extracto.pagoMinimo,
                // Cancelar la tarjeta hoy cuesta la deuda total, no el mínimo.
                pagoTotal = extracto.deudaTotal,
                saldoTotal = extracto.deudaTotal,
                // El capital vivo es la deuda total menos los intereses ya
                // causados. Se deriva del total y no de sumar "deuda del mes" y
                // "deuda restante": esas dos no incluyen los abonos aplicados al
                // total, y en el corte de julio 2026 sobraban $79.386.
                saldoCapital = extracto.deudaTotal - extracto.intereses,
                saldoAnterior = 0.0,
                comprasDelMes = extracto.compras
                    .filter { it.fecha in periodoInicio..periodoFin }
                    .sumOf { it.valor },
                interesesCorrientes = extracto.intereses,
                otrosCargos = extracto.comisionesAvances +
                    extracto.comisionesServicio +
                    extracto.cargosConversion,
                pagosAbonos = extracto.pagos.sumOf { it.valor },
                cupoDisponible = extracto.cupoDisponible,
                archivoOrigen = nombreArchivo,
            )
        )

        val aInsertar = extracto.movimientos.map { m ->
            Movimiento(
                instrumentoId = instrumento.id,
                statementId = statementId,
                tipo = if (m.esPago) TipoMovimiento.ABONO else clasificarNu(m.descripcion),
                fechaHora = m.fecha,
                valor = kotlin.math.abs(m.valor),
                contraparte = m.descripcion,
                cuotaActual = m.cuotaActualDerivada?.takeIf { (m.cuotaTotal ?: 0) > 1 },
                cuotaTotal = m.cuotaTotal?.takeIf { it > 1 },
                valorCuota = m.capitalDelMes?.takeIf { (m.cuotaTotal ?: 0) > 1 },
                interesMensual = m.tasaMensual,
                interesAnual = m.tasaMensual
                    ?.let { AmortizationEngine.efectivaAnualDesdeMensual(it) },
                saldoPendiente = m.restantePorPagar,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            )
        }

        val resultado = movimientos.registrarLote(aInsertar)
        val reemplazados = superarRefinanciadoAnterior(instrumento.id)

        return ResultadoImportacion.Ok(
            instrumentoId = instrumento.id,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = yaExistia,
            avisos = avisosDeNu(extracto) + reemplazados,
        )
    }

    /**
     * Deja vivo un solo "Refinanciado" por tarjeta: el del corte más reciente.
     *
     * El refinanciado de Nu no es una compra, es **el saldo de la tarjeta
     * reexpresado**, y Nu lo reimprime cada corte con fecha y monto nuevos: en
     * julio iba como `02 JUL / $2.570.461 / cuota 1 de 36` y en agosto como
     * `20 JUL / $2.420.461 / cuota 1 de 35`, ya descontado un pago. Para la
     * de-duplicación —que compara por día y valor— son dos deudas distintas, así
     * que al importar los dos cortes la tarjeta quedaba con el refinanciado por
     * duplicado y su cuota del mes se cobraba dos veces ($71.402 + $69.156).
     *
     * Al anterior se le quitan las cuotas en vez de borrarlo: el movimiento sigue
     * en el histórico —ocurrió— pero deja de contar como obligación viva.
     */
    private suspend fun superarRefinanciadoAnterior(instrumentoId: Long): List<String> {
        val refinanciados = movimientos.observarPorInstrumento(instrumentoId).first()
            .filter { it.contraparte.startsWith("Refinanciado", ignoreCase = true) }
        if (refinanciados.size < 2) return emptyList()

        val vigente = refinanciados.maxByOrNull { it.fechaHora } ?: return emptyList()
        val viejos = refinanciados.filter { it.id != vigente.id && it.cuotaTotal != null }
        if (viejos.isEmpty()) return emptyList()

        viejos.forEach {
            movimientos.actualizar(
                it.copy(cuotaActual = null, cuotaTotal = null, valorCuota = null, saldoPendiente = null)
            )
        }
        return listOf(
            "El refinanciado de un corte anterior se reemplazó por el vigente: " +
                "era el mismo saldo y se estaba cobrando dos veces"
        )
    }

    /**
     * Importa el extracto de la Cuenta Nu.
     *
     * Igual que con Bancolombia, es la única fuente del saldo real, y el saldo
     * certificado se guarda como corte —no solo en el instrumento— porque sin la
     * FECHA del ancla no se puede calcular "ancla + delta".
     */
    private suspend fun importarCuentaNu(
        filas: List<List<String>>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        val extracto = try {
            NuCuentaParser.leer(filas)
        } catch (e: ExtractoInvalidoException) {
            return ResultadoImportacion.Error(e.message ?: "Formato no reconocido")
        }

        val last4 = extracto.last4
            ?: return ResultadoImportacion.Error(
                "No se encontró el número de cuenta en el extracto de Nu"
            )

        val cuenta = instrumentos.obtenerOAdoptarCuenta(last4)
        val avisos = mutableListOf<String>()

        extracto.saldoFinal?.let { saldo ->
            instrumentos.actualizar(cuenta.copy(emisor = "Nu", saldoInicial = saldo))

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
                    saldoAnterior = extracto.saldoInicial,
                    interesesCorrientes = extracto.rendimientos,
                    archivoOrigen = nombreArchivo ?: "extracto Cuenta Nu",
                )
            )
        }

        val resultado = movimientos.registrarLote(
            extracto.movimientos.map { m ->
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
        )

        avisos += reflejarPagosDeLaCuentaNu(extracto.movimientos, cuenta.id)

        if (!extracto.cuadra) {
            avisos += "El saldo de cierre de la Cuenta Nu no cuadra con sus movimientos: " +
                "revisa el extracto antes de fiarte del saldo"
        }
        if (extracto.saldoCajitas > 0.005) {
            avisos += "Tienes ${"%,.0f".format(extracto.saldoCajitas)} en cajitas, " +
                "que no entran en el saldo disponible"
        }

        return ResultadoImportacion.Ok(
            instrumentoId = cuenta.id,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = false,
            avisos = avisos,
        )
    }

    /**
     * Franquicias que el banco nombra en el concepto de un pago de tarjeta.
     * El orden no importa: se busca cuál aparece.
     */
    private val FRANQUICIAS = listOf("VISA", "AMEX", "MASTERCARD", "MASTER", "DINERS")

    /**
     * Registra en cada tarjeta los pagos que la cuenta dice haberle hecho.
     *
     * Un `PAGO SUC VIRT TC VISA` sale de la cuenta y **baja la deuda de una
     * tarjeta**, pero el banco solo lo reporta del lado de la cuenta: ni el SMS
     * ni el extracto de la tarjeta lo traen hasta el corte siguiente. Sin este
     * cruce la tarjeta nunca se entera de que se pagó, y eso arrastra dos cosas:
     * su saldo se queda congelado en el del corte, y como el corte figura sin
     * pagar, **cada compra diferida proyecta una cuota de más**. En el corte de
     * septiembre de 2026 eso infló la Gold en $607.430 y la Blue en $680.313.
     *
     * Vivía solo en la pantalla de importación, que pregunta a cuál tarjeta va
     * cada pago y guarda la respuesta como regla. Eso deja fuera a todo el que
     * llame al importador directamente, así que aquí se resuelve lo que se puede
     * deducir sin preguntar: la franquicia que el propio concepto nombra
     * (`… TC VISA`) contra la que aparece en el historial de cada tarjeta. Lo
     * ambiguo no se adivina; se avisa y lo sigue decidiendo el usuario.
     */
    private suspend fun reflejarPagosDeTarjeta(
        movs: List<MovimientoCuenta>,
        cuentaId: Long,
    ): List<String> {
        // El pago de la deuda en dólares sale de la cuenta en pesos, pero baja la
        // deuda en USD y no la de pesos que lleva la app: abonarlo a la tarjeta
        // restaba $80.189 a una deuda que no lo incluía.
        val (enDolares, pagos) = movs.filter { it.esPagoDeTarjeta }
            .partition { it.descripcion.contains("DOLAR", ignoreCase = true) }
        if (pagos.isEmpty() && enDolares.isEmpty()) return emptyList()
        if (pagos.isEmpty()) return listOf(avisoDeDolares(enDolares))

        val tarjetas = instrumentos.observarTarjetas().first().filter { it.id != cuentaId }
        if (tarjetas.isEmpty()) return emptyList()

        // La franquicia de cada tarjeta se deduce de su propio historial: sus
        // abonos anteriores ya vinieron rotulados ("PAGO SUC VIRT TC AMEX").
        val franquiciaDe = tarjetas.associateWith { tarjeta ->
            movimientos.observarPorInstrumento(tarjeta.id).first()
                .firstNotNullOfOrNull { franquicia(it.contraparte) }
        }

        val aplicar = mutableListOf<Movimiento>()
        var sinAsignar = 0

        for (pago in pagos) {
            val marca = franquicia(pago.descripcion)
            val candidatas = when {
                marca != null -> tarjetas.filter { franquiciaDe[it] == marca }
                else -> tarjetas
            }
            val tarjeta = candidatas.singleOrNull() ?: tarjetas.singleOrNull()
            if (tarjeta == null) {
                sinAsignar++
                continue
            }

            aplicar += Movimiento(
                instrumentoId = tarjeta.id,
                tipo = TipoMovimiento.ABONO,
                fechaHora = pago.fecha,
                valor = kotlin.math.abs(pago.valor),
                contraparte = pago.descripcion,
                fuente = FuenteMovimiento.EXTRACTO,
                conciliado = true,
            )
        }

        val avisos = mutableListOf<String>()
        if (enDolares.isNotEmpty()) avisos += avisoDeDolares(enDolares)
        if (aplicar.isNotEmpty()) {
            movimientos.registrarLote(aplicar)
            avisos += "Se aplicaron ${aplicar.size} pagos por " +
                "${"%,.0f".format(aplicar.sumOf { it.valor })} a tus tarjetas"
        }
        if (sinAsignar > 0) {
            avisos += "Hay $sinAsignar pagos de tarjeta que no se pudo saber a cuál van: " +
                "asígnalos desde la pantalla de importación para que bajen esa deuda"
        }
        return avisos
    }

    private fun avisoDeDolares(pagos: List<MovimientoCuenta>) =
        "${pagos.size} pago de tarjeta en dólares por " +
            "${"%,.0f".format(pagos.sumOf { kotlin.math.abs(it.valor) })} salió de la cuenta, " +
            "pero no se abonó a la tarjeta: la app lleva su deuda en pesos"

    /** La franquicia que nombra un concepto, si nombra alguna. */
    private fun franquicia(texto: String): String? {
        val t = texto.uppercase()
        return FRANQUICIAS.firstOrNull { t.contains(it) }
    }

    /**
     * Registra en la tarjeta de Nu los pagos que la Cuenta Nu dice haberle hecho.
     *
     * Es el mismo cruce que [reflejarPagosEnLaCuenta] pero al revés: allá el
     * extracto de la tarjeta revela una salida de la cuenta, y aquí el de la
     * cuenta revela un abono a la tarjeta. Sin esto la deuda se queda congelada
     * en la del corte: los $276.481 que salieron el 28 de agosto son posteriores
     * al corte del 20, así que no están en ningún extracto de la tarjeta todavía
     * y la app seguiría mostrando $2.720.839 cuando ya se deben $2.444.357.
     *
     * La huella de de-duplicación evita contarlos dos veces cuando llegue el
     * extracto de la tarjeta que sí los lista.
     */
    private suspend fun reflejarPagosDeLaCuentaNu(
        movimientosCuenta: List<MovimientoNuCuenta>,
        cuentaId: Long,
    ): List<String> {
        val pagos = movimientosCuenta.filter {
            it.valor < 0 && it.descripcion.contains("tarjeta", ignoreCase = true)
        }
        if (pagos.isEmpty()) return emptyList()

        // El extracto dice "Pagaste tu tarjeta" sin decir cuál. Con una sola
        // tarjeta de Nu no hay ambigüedad; con varias, adivinar sería peor que
        // no hacer nada.
        val tarjetas = instrumentos.observarTarjetas().first()
            .filter { it.emisor.equals("Nu", ignoreCase = true) && it.id != cuentaId }

        val tarjeta = tarjetas.singleOrNull()
            ?: return if (tarjetas.isEmpty()) {
                listOf(
                    "La cuenta registra ${pagos.size} pagos a tu tarjeta Nu, pero esa " +
                        "tarjeta no está importada: su deuda no baja hasta que importes su extracto"
                )
            } else {
                listOf(
                    "La cuenta registra pagos a «tu tarjeta» y tienes ${tarjetas.size} " +
                        "de Nu: no se puede saber a cuál, así que no se aplicaron"
                )
            }

        movimientos.registrarLote(
            pagos.map { pago ->
                Movimiento(
                    instrumentoId = tarjeta.id,
                    tipo = TipoMovimiento.ABONO,
                    fechaHora = pago.fecha,
                    valor = kotlin.math.abs(pago.valor),
                    contraparte = pago.descripcion,
                    fuente = FuenteMovimiento.EXTRACTO,
                    conciliado = true,
                )
            }
        )

        return listOf(
            "Se aplicaron ${pagos.size} pagos por ${"%,.0f".format(pagos.sumOf { -it.valor })} " +
                "a ${tarjeta.alias}, que salieron de la cuenta"
        )
    }

    /**
     * Enruta el export de movimientos de cuenta en PDF.
     *
     * A diferencia del export en Excel, este PDF **sí trae el número de cuenta**
     * en su encabezado, así que cuando esa cuenta ya está registrada se importa
     * directo, sin molestar al usuario. Solo si no se reconoce se le pregunta.
     */
    private suspend fun elegirCuentaPdf(
        filas: List<List<String>>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        val movs = MovimientosCuentaPdfParser.leer(filas)
        if (movs.isEmpty()) {
            return ResultadoImportacion.Error("No se encontraron movimientos en el archivo")
        }

        val last4 = MovimientosCuentaPdfParser.numeroCuenta(filas)
            ?.takeLast(4)?.takeIf { it.length == 4 }

        val cuenta = last4?.let {
            instrumentos.observarCuentas().first().firstOrNull { c -> c.last4 == it }
        }

        return if (cuenta != null) {
            importarMovimientosCuenta(movs, cuenta.id)
        } else {
            ResultadoImportacion.FaltaElegirCuenta(movs, nombreArchivo)
        }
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
        // El modelo guarda pesos. Una compra de 23,19 USD guardada como $23 y un
        // pago de 24 USD como un abono de $24 descuadran la deuda sin que nadie
        // lo note, así que lo que viene en otra moneda no entra: se avisa.
        val (enPesos, enOtraMoneda) = movimientos_.partition {
            it.moneda.equals("COP", ignoreCase = true)
        }
        val avisos = if (enOtraMoneda.isEmpty()) {
            emptyList()
        } else {
            listOf(
                "${enOtraMoneda.size} movimientos en otra moneda " +
                    "(${enOtraMoneda.map { it.moneda.uppercase() }.distinct().joinToString()}) " +
                    "no se importaron: la app solo lleva pesos"
            )
        }

        val aInsertar = enPesos.map { m ->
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
        reflejarPagosEnLaCuenta(aInsertar, instrumentos.porId(instrumentoId)?.emisor)

        return ResultadoImportacion.Ok(
            instrumentoId = instrumentoId,
            movimientosNuevos = resultado.nuevos,
            movimientosDuplicados = resultado.duplicados,
            yaExistiaElCorte = false,
            avisos = avisos,
        )
    }

    /**
     * Registra en la cuenta de ahorros la salida de dinero que corresponde a
     * cada pago de tarjeta.
     */
    private suspend fun reflejarPagosEnLaCuenta(
        movimientosTarjeta: List<Movimiento>,
        emisor: String?,
    ) {
        // Solo lo que de verdad salió de la cuenta en pesos. Un abono en dólares
        // (24 USD) copiado tal cual dejaba una salida de $24, y "APLICACION SALDO
        // A FAV" es la tarjeta usando un saldo suyo: no movió plata de la cuenta.
        val pagos = movimientosTarjeta.filter {
            it.tipo == TipoMovimiento.ABONO &&
                it.moneda.equals("COP", ignoreCase = true) &&
                !it.contraparte.contains("SALDO A FAV", ignoreCase = true)
        }
        if (pagos.isEmpty()) return

        // Sin cuenta registrada no hay dónde reflejarlo; no se inventa una. Se
        // busca la del mismo banco que la tarjeta: sin predeterminada, "la primera"
        // sale de ordenar por alias, y la Cuenta Nu *1033 le gana a la *7462 —los
        // pagos de la Amex y la Visa de Bancolombia quedaban como salidas de Nu.
        val cuenta = instrumentos.cuentaPrincipal(emisor) ?: return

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
            avisos = reflejarPagosDeTarjeta(movs, instrumentoId),
        )
    }

    /**
     * Importa el extracto de tarjeta que el banco entrega en PDF.
     *
     * La tabla de movimientos es idéntica a la del Excel, así que se reutiliza
     * su lector; lo único propio es el resumen de pago, que se maqueta a dos
     * columnas. Ver [ExtractoTarjetaPdfParser].
     */
    private suspend fun importarTarjetaPdf(
        filas: List<List<String>>,
        nombreArchivo: String?,
    ): ResultadoImportacion {
        val cabecera = ExtractoTarjetaPdfParser.leer(filas)
        val movimientos = XlsxStatementParser.leer(filas).movimientos

        // El mínimo y el total se derivan sumando sus componentes, así que hay
        // que comprobar que la cifra derivada sea la que el banco imprime. Si no
        // aparece, algo se leyó mal y es mejor decirlo que guardar un número
        // inventado con el que el usuario va a pagar.
        val avisos = mutableListOf<String>()
        listOf("pago mínimo" to cabecera.pagoMinimo, "pago total" to cabecera.pagoTotal)
            .forEach { (que, monto) ->
                if (!ExtractoTarjetaPdfParser.apareceImpreso(filas, monto)) {
                    avisos += "El $que que sale de sumar el desglose (" +
                        "${"%,.0f".format(monto)}) no aparece impreso en el extracto: " +
                        "contrástalo con el recibo del banco antes de pagar"
                }
            }

        return guardarExtractoDeTarjeta(
            ExtractoLeido(cabecera, movimientos),
            nombreArchivo,
            avisos,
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
        return guardarExtractoDeTarjeta(extracto, nombreArchivo)
    }

    /**
     * Guarda un extracto de tarjeta, venga del Excel o del PDF.
     *
     * Los dos formatos terminan en el mismo [ExtractoLeido], así que a partir de
     * aquí no se distinguen: si se separaran, el corte quedaría descrito de dos
     * maneras según por dónde entró.
     */
    private suspend fun guardarExtractoDeTarjeta(
        extracto: ExtractoLeido,
        nombreArchivo: String?,
        avisosPrevios: List<String> = emptyList(),
    ): ResultadoImportacion {
        val cabecera = extracto.cabecera
        val last4 = cabecera.last4
            ?: return ResultadoImportacion.Error(
                "No se encontró el número de la tarjeta en el extracto"
            )

        // Un extracto sin ninguna cifra de cabecera no es un extracto que se
        // entendió a medias: es uno que no se entendió. Guardarlo igual crea un
        // corte en ceros que pisa al bueno y deja la proyección sin pago mínimo
        // ni deuda, que es peor que no importar nada. Pasa cuando el banco
        // cambia de formato —el extracto de tarjeta en PDF, frente al de Excel—
        // y los movimientos sí se leen pero el resumen no.
        if (cabecera.pagoMinimo == 0.0 && cabecera.pagoTotal == 0.0 &&
            cabecera.saldoAnterior == 0.0
        ) {
            return ResultadoImportacion.Error(
                "Se reconoció la tarjeta *$last4 y sus ${extracto.movimientos.size} movimientos, " +
                    "pero no el resumen de pago de este archivo. Si lo descargaste en PDF, " +
                    "bájalo en Excel: ese formato sí se entiende."
            )
        }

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
            avisos = avisosPrevios,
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
 * Clasifica una fila de la tabla de Nu por su descripción.
 *
 * Nu no trae columna de tipo ni signo: los pagos se distinguen por su desglose y
 * ya vienen marcados, así que aquí solo queda separar la compra en un comercio
 * del cargo que no lo es.
 */
internal fun clasificarNu(descripcion: String): TipoMovimiento {
    val texto = descripcion.uppercase()
    return when {
        texto.contains("AVANCE") -> TipoMovimiento.AVANCE

        // Un refinanciado no es una compra: es el saldo viejo reprogramado. Nu lo
        // lista como un movimiento más y suele ser el más grande de la tabla,
        // así que mostrarlo como si fuera un comercio confundiría el gasto del mes.
        texto.contains("REFINANCIA") ||
            texto.contains("INTERES") ||
            texto.contains("CUOTA DE MANEJO") ||
            texto.contains("SEGURO") ||
            texto.contains("IMPUESTO") -> TipoMovimiento.CARGO

        else -> TipoMovimiento.COMPRA
    }
}

/**
 * Contrasta el extracto de Nu contra sí mismo y reporta lo que no cuadra.
 *
 * El extracto trae tres totales que se pueden verificar por separado, y vale la
 * pena hacerlo: si el lector perdiera una fila de la tabla, las sumas no darían
 * y el plan de pagos saldría corto sin que nadie se enterara.
 */
internal fun avisosDeNu(extracto: ExtractoNuTarjeta): List<String> {
    val avisos = mutableListOf<String>()

    fun descuadre(calculado: Double, declarado: Double) = kotlin.math.abs(calculado - declarado)

    // Que los intereses de las filas sumen los del resumen es lo que demuestra
    // que no se perdió ninguna fila, y es el único total de la tabla que se
    // cumple en los dos cortes que se han visto.
    //
    // El capital NO sirve para eso: cuando Nu refinancia a mitad de ciclo deja en
    // la tabla las compras absorbidas con su saldo entero en "Valor del mes", y
    // esas no entran en la deuda del mes. En el corte de julio 2026 las filas
    // sumaban $1.420.393 de capital contra una deuda del mes de $96.796, y las
    // dos cifras eran correctas.
    val interesDeLasFilas = extracto.compras.sumOf { it.interesDelMes ?: 0.0 }
    if (descuadre(interesDeLasFilas, extracto.intereses) > 1.0) {
        avisos += "Los intereses de las filas suman ${"%,.0f".format(interesDeLasFilas)} " +
            "pero el extracto cobra ${"%,.0f".format(extracto.intereses)}: puede faltar alguna fila"
    }

    // Las dos identidades del resumen. No dependen de cómo se lea la tabla, así
    // que si fallan es que se leyó mal el propio resumen.
    val minimo = extracto.deudaDelMes + extracto.intereses + extracto.comisionesAvances +
        extracto.comisionesServicio + extracto.cargosConversion -
        extracto.abonos - extracto.devoluciones
    if (descuadre(minimo, extracto.pagoMinimo) > 1.0) {
        avisos += "El pago mínimo del extracto no cuadra con sus componentes: " +
            "revisa el archivo antes de fiarte de la proyección"
    }

    val total = extracto.pagoMinimo - extracto.abonosAlTotal + extracto.deudaRestante
    if (descuadre(total, extracto.deudaTotal) > 1.0) {
        avisos += "La deuda total del extracto no cuadra con sus componentes: " +
            "revisa el archivo antes de fiarte de la proyección"
    }

    // Donde Nu se contradice manda el dinero, que sí está auditado por tres
    // totales. Conviene decirlo, porque la etiqueta es lo que el usuario ve en
    // la app del banco.
    extracto.compras.forEach { m ->
        val impresa = m.cuotaActual ?: return@forEach
        val derivada = m.cuotaActualDerivada ?: return@forEach
        if (impresa != derivada) {
            avisos += "En «${m.descripcion}» Nu imprime la cuota $impresa de ${m.cuotaTotal}, " +
                "pero el saldo que reporta equivale a la $derivada: se usa el saldo"
        }
    }

    val disponible = extracto.cupoDisponible
    if (disponible != null && disponible < 0) {
        avisos += "Estás sobre el cupo por ${"%,.0f".format(-disponible)}"
    }

    extracto.last4Virtual?.let {
        avisos += "El extracto cubre también la tarjeta virtual *$it"
    }

    return avisos
}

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
