package com.fime.importer

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId

/** Una cuenta tal como la reporta la API del banco. */
data class CuentaJson(
    val numero: String,
    val last4: String,
    val tipo: String,
    /** Saldo disponible. Incluye lo que esté en bolsillos. */
    val saldoDisponible: Double,
    val moneda: String,
    val tieneBolsillos: Boolean,
    val plan: String?,
)

/** Una transacción de tarjeta. */
data class TransaccionJson(
    /** Referencia única del banco. Es la mejor llave para no duplicar. */
    val refMov: String?,
    val descripcion: String,
    val fecha: Long,
    /** Corte en el que se facturó. `null` si todavía no entró a ninguno. */
    val fechaFacturacion: Long?,
    val monto: Double,
    val moneda: String,
    val cuotas: Int,
    val cuotasFacturadas: Int,
    /** Si el banco permite todavía cambiarle el número de cuotas. */
    val permiteDiferir: Boolean,
) {
    val sinFacturar: Boolean get() = fechaFacturacion == null

    /** Cuotas que faltan por cobrarse. */
    val cuotasRestantes: Int get() = (cuotas - cuotasFacturadas).coerceAtLeast(0)

    val valorCuota: Double get() = if (cuotas > 0) monto / cuotas else monto

    /** Capital pendiente de esta compra. */
    val saldoPendiente: Double get() = valorCuota * cuotasRestantes
}

/** Una tarjeta con sus saldos y, si vienen, sus transacciones. */
data class TarjetaJson(
    val last4: String,
    val descripcion: String?,
    val franquicia: String?,
    /** Lo que se debe hoy, según el banco. */
    val deudaActual: Double?,
    val cupoDisponible: Double?,
    /** `null` cuando el banco reporta 0, que significa "sin dato", no "no debes nada". */
    val pagoMinimo: Double?,
    val pagoTotal: Double?,
    val fechaLimite: Long?,
    val transacciones: List<TransaccionJson>,
    /** Saldos en moneda distinta al peso que no estén en cero. */
    val saldosEnOtraMoneda: Map<String, Double>,
)

/**
 * Un crédito con cuota fija, tal como lo describe la API.
 *
 * A diferencia de las tarjetas, aquí el banco **sí publica la tasa**, y además el
 * plazo completo: datos que el extracto en Excel no traía.
 */
data class CreditoJson(
    val capitalInicial: Double,
    /** Deuda total: capital + intereses causados + seguros. */
    val saldoTotal: Double,
    /** Solo capital: la base sobre la que corren los intereses. */
    val saldoCapital: Double,
    val interesesCausados: Double,
    val seguroVida: Double,
    val cuotaRegular: Double,
    val cuotasTotales: Int,
    val cuotasRestantes: Int,
    val tasaEfectivaAnual: Double?,
    val fechaDesembolso: Long?,
    val fechaVencimiento: Long?,
    val proximoPago: Long?,
    val diasEnMora: Int,
)

data class ExtractoJson(
    val cuentas: List<CuentaJson>,
    val tarjetas: List<TarjetaJson>,
    val creditos: List<CreditoJson> = emptyList(),
)

/**
 * Lee la respuesta JSON de la app de Bancolombia.
 *
 * Es la fuente más completa: trae cuentas y tarjetas juntas, con saldos al día y
 * una referencia única por transacción. Dos decisiones de diseño, tomadas tras
 * cotejar el archivo con el extracto en Excel:
 *
 *  - **La deuda sale de `DEUDA_A_LA_FECHA`**, no de sumar transacciones. Sumar
 *    `debtToDate` daba $5.060.348 contra los $4.328.627 que declara el banco: un
 *    17 % de más. El total del banco además cuadra al peso con el extracto de
 *    julio menos el pago mínimo abonado.
 *  - **Un `PAGO_MINIMO` de 0 se trata como "sin dato"**. Aparece en cero cuando el
 *    corte ya se pagó, y tomarlo al pie de la letra haría proyectar que no hay
 *    nada que pagar.
 */
object JsonBancolombiaParser {

    fun reconoce(texto: String): Boolean {
        val inicio = texto.trimStart().firstOrNull() ?: return false
        if (inicio != '[' && inicio != '{') return false
        return texto.contains("customerCard") ||
            texto.contains("CUENTA_DE_AHORRO") ||
            texto.contains("DEUDA_A_LA_FECHA")
    }

    fun parse(input: InputStream): ExtractoJson =
        leer(input.bufferedReader().use { it.readText() })

    internal fun leer(texto: String): ExtractoJson {
        val raiz = runCatching { JSONArray(texto) }.getOrElse {
            // Un objeto suelto también vale: se trata como un array de uno.
            JSONArray().put(runCatching { JSONObject(texto) }.getOrElse {
                throw ExtractoInvalidoException("El archivo no es un JSON válido")
            })
        }

        val cuentas = mutableListOf<CuentaJson>()
        val tarjetas = mutableListOf<TarjetaJson>()
        val creditos = mutableListOf<CreditoJson>()

        for (i in 0 until raiz.length()) {
            val data = raiz.optJSONObject(i)?.optJSONObject("data") ?: continue

            data.optJSONArray("account")?.let { arr ->
                for (j in 0 until arr.length()) {
                    arr.optJSONObject(j)?.let { leerCuenta(it) }?.let(cuentas::add)
                }
            }

            data.optJSONObject("card")?.let { leerTarjeta(it) }?.let(tarjetas::add)
            data.optJSONObject("loanDetails")?.let { leerCredito(it) }?.let(creditos::add)
        }

        if (cuentas.isEmpty() && tarjetas.isEmpty() && creditos.isEmpty()) {
            throw ExtractoInvalidoException(
                "El JSON no contiene cuentas ni tarjetas reconocibles"
            )
        }

        return ExtractoJson(
            cuentas = cuentas,
            tarjetas = unificar(tarjetas),
            creditos = creditos,
        )
    }

    /**
     * Lee el detalle de un crédito.
     *
     * OJO: **no trae el número de obligación**. `businessAgreementCode` es el
     * convenio, no la obligación, así que no hay forma de emparejarlo por número
     * con un crédito ya registrado; eso lo resuelve quien importa.
     */
    private fun leerCredito(o: JSONObject): CreditoJson? {
        val capital = o.optDouble("principalBalance", -1.0)
        if (capital < 0) return null

        return CreditoJson(
            capitalInicial = o.optDouble("initialCapital", 0.0),
            saldoTotal = o.optDouble("totalBalance", 0.0),
            saldoCapital = capital,
            interesesCausados = o.optDouble("interestBalance", 0.0),
            seguroVida = o.optDouble("lifeInsuranceBalance", 0.0),
            cuotaRegular = o.optDouble("regularInstallment", 0.0),
            cuotasTotales = o.optInt("term", 0),
            cuotasRestantes = o.optInt("remainingInstallments", 0),
            tasaEfectivaAnual = o.optDouble("effectiveAnnualInterestRate", 0.0)
                .takeIf { it > 0.0 },
            fechaDesembolso = parseFecha(o.optString("disbursementDate")),
            fechaVencimiento = parseFecha(o.optString("expirationDate")),
            proximoPago = parseFecha(o.optString("nextPaymentDate")),
            diasEnMora = o.optInt("daysInArrears", 0),
        )
    }

    /**
     * El archivo repite la misma tarjeta en varios objetos: uno con los saldos y
     * otro con las transacciones. Se combinan en una sola, quedándose con el dato
     * más completo de cada campo.
     */
    private fun unificar(tarjetas: List<TarjetaJson>): List<TarjetaJson> =
        tarjetas.groupBy { it.last4 }.map { (_, repetidas) ->
            repetidas.reduce { acc, otra ->
                acc.copy(
                    descripcion = acc.descripcion ?: otra.descripcion,
                    franquicia = acc.franquicia ?: otra.franquicia,
                    deudaActual = acc.deudaActual ?: otra.deudaActual,
                    cupoDisponible = acc.cupoDisponible ?: otra.cupoDisponible,
                    pagoMinimo = acc.pagoMinimo ?: otra.pagoMinimo,
                    pagoTotal = acc.pagoTotal ?: otra.pagoTotal,
                    fechaLimite = acc.fechaLimite ?: otra.fechaLimite,
                    transacciones = acc.transacciones.ifEmpty { otra.transacciones },
                    saldosEnOtraMoneda = acc.saldosEnOtraMoneda + otra.saldosEnOtraMoneda,
                )
            }
        }

    private fun leerCuenta(o: JSONObject): CuentaJson? {
        val numero = o.optString("number").takeIf { it.isNotBlank() } ?: return null
        val last4 = numero.filter { it.isDigit() }.takeLast(4)
        if (last4.length != 4) return null

        val saldos = o.optJSONObject("balances")
        val especificaciones = o.optJSONArray("specifications")

        fun especificacion(nombre: String): Boolean {
            especificaciones ?: return false
            for (i in 0 until especificaciones.length()) {
                val e = especificaciones.optJSONObject(i) ?: continue
                if (e.optString("name") == nombre) return e.optBoolean("value")
            }
            return false
        }

        return CuentaJson(
            numero = numero,
            last4 = last4,
            tipo = o.optString("type"),
            saldoDisponible = saldos?.optDouble("available", 0.0) ?: 0.0,
            moneda = o.optString("currency", "COP"),
            tieneBolsillos = especificacion("Tiene bolsillos"),
            plan = o.optJSONObject("plan")?.optString("name")?.takeIf { it.isNotBlank() },
        )
    }

    private fun leerTarjeta(o: JSONObject): TarjetaJson? {
        val tarjeta = o.optJSONObject("customerCard") ?: return null
        val enmascarado = tarjeta.optJSONObject("number")?.optString("masked").orEmpty()
        val last4 = enmascarado.filter { it.isDigit() }.takeLast(4)
        if (last4.length != 4) return null

        val enPesos = mutableMapOf<String, Double>()
        val otrasMonedas = mutableMapOf<String, Double>()

        tarjeta.optJSONArray("balance")?.let { arr ->
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                val clave = b.optString("description")
                val moneda = b.optString("currency", "COP")
                val valor = b.optJSONObject("amount")?.optDouble("parsedValue", 0.0) ?: 0.0

                if (moneda == "COP") {
                    // El mismo concepto puede repetirse; se conserva el mayor,
                    // que es el que trae dato frente a los ceros de relleno.
                    enPesos[clave] = maxOf(enPesos[clave] ?: 0.0, valor)
                } else if (valor != 0.0) {
                    // Los ceros en otra moneda no aportan nada y solo harían ruido.
                    otrasMonedas["$clave $moneda"] = valor
                }
            }
        }

        // El plan de pagos trae los mismos conceptos en otra forma.
        tarjeta.optJSONObject("paymentPlan")?.optJSONArray("paymentPlanSummary")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (p.optString("currency", "COP") != "COP") continue
                val clave = p.optString("paymentType")
                val valor = p.optJSONObject("amount")?.optDouble("parsedValue", 0.0) ?: 0.0
                enPesos[clave] = maxOf(enPesos[clave] ?: 0.0, valor)
            }
        }

        val vencimiento = tarjeta.optJSONObject("paymentPlan")?.optString("dueDate")

        return TarjetaJson(
            last4 = last4,
            descripcion = o.optString("description").takeIf { it.isNotBlank() },
            franquicia = o.optString("franchise").takeIf { it.isNotBlank() },
            deudaActual = enPesos["DEUDA_A_LA_FECHA"],
            cupoDisponible = enPesos["SALDO_DISPONIBLE_TOTAL"],
            // Un cero aquí significa "ya pagaste el corte", no "no debes nada".
            pagoMinimo = enPesos["PAGO_MINIMO"]?.takeIf { it > 0.0 },
            pagoTotal = enPesos["PAGO_TOTAL"]?.takeIf { it > 0.0 },
            fechaLimite = vencimiento?.let { parseFecha(it) },
            transacciones = leerTransacciones(tarjeta),
            saldosEnOtraMoneda = otrasMonedas,
        )
    }

    private fun leerTransacciones(tarjeta: JSONObject): List<TransaccionJson> {
        val arr = tarjeta.optJSONArray("transactions") ?: return emptyList()
        val lista = mutableListOf<TransaccionJson>()

        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val descripcion = t.optString("description").trim().takeIf { it.isNotBlank() } ?: continue
            val fecha = parseFecha(t.optString("date")) ?: continue

            lista += TransaccionJson(
                refMov = t.optString("refMov").takeIf { it.isNotBlank() },
                descripcion = descripcion,
                fecha = fecha,
                fechaFacturacion = parseFecha(t.optString("billingDate")),
                monto = t.optJSONObject("amount")?.optDouble("parsedValue", 0.0) ?: 0.0,
                moneda = t.optString("currency", "COP"),
                cuotas = t.optInt("installment", 1).coerceAtLeast(1),
                cuotasFacturadas = t.optInt("billedInstallments", 0),
                permiteDiferir = t.optBoolean("allowDeferring", false),
            )
        }
        return lista
    }

    /** Acepta `2026-08-03` y `2026/08/03`. Un texto vacío o en blanco es null. */
    internal fun parseFecha(texto: String?): Long? {
        val limpio = texto?.trim().orEmpty()
        if (limpio.isEmpty()) return null

        val partes = limpio.split("-", "/")
        if (partes.size != 3) return null

        return runCatching {
            LocalDate.of(partes[0].toInt(), partes[1].toInt(), partes[2].toInt())
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }
}
