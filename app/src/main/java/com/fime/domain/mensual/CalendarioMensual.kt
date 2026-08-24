package com.fime.domain.mensual

import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.simulador.ClaseProducto
import com.fime.domain.simulador.CreditoFrances
import com.fime.domain.simulador.Obligacion
import com.fime.domain.simulador.Portafolio
import com.fime.domain.simulador.ProductoEnPlan
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Lo que aporta una deuda concreta a la cuota de un mes. */
data class CuotaDelMes(
    val obligacionId: Long,
    val descripcion: String,
    /** Número de cuota dentro de su plan: la `5` de `5/36`. */
    val numeroCuota: Int?,
    val cuotasTotales: Int?,
    val capital: Double,
    val interes: Double,
    val categoriaId: Long,
    /** Movimiento del que salió, cuando existe: es lo que permite recategorizar. */
    val movimientoId: Long?,
    /** Comercio, para poder recordar la corrección para todo el comercio. */
    val comercio: String?,
    /**
     * Las compras que resume esta fila, cuando resume varias. Es lo que deja
     * abrir "Compras a una cuota" y etiquetar cada compra por separado.
     */
    val componentes: List<Long> = emptyList(),
) {
    val total: Double get() = capital + interes

    val esUltima: Boolean get() = numeroCuota != null && numeroCuota == cuotasTotales
}

/**
 * Lo que el extracto de ese mes exigía, abierto en sus partes.
 *
 * Se guardan las tres cifras y no solo el total porque el desglose de pantalla
 * tiene que sumar exactamente el titular: mezclar un titular del banco con unas
 * líneas del modelo daba $3.393.106 arriba y $1.974.275 al sumarlas.
 */
data class CorteCertificado(
    val exigido: Double,
    val interes: Double,
    val cargos: Double,
) {
    /** Lo que del mínimo sí baja la deuda. */
    val capital: Double get() = (exigido - interes - cargos).coerceAtLeast(0.0)
}

/** Lo que se paga por un producto en un mes, abierto deuda por deuda. */
data class ProductoDelMes(
    val instrumentoId: Long,
    val nombre: String,
    val clase: ClaseProducto,
    val cuotas: List<CuotaDelMes>,
    /** Cuota de manejo o seguro del modelo: se paga y no baja la deuda ni un peso. */
    val cargosFijosProyectados: Double,
    /** Dónde caen los cargos fijos y, en un crédito, toda la cuota. */
    val categoriaId: Long,
    /**
     * El corte que el banco facturó para este mes. Solo existe en meses ya
     * facturados, y manda sobre lo reconstruido: es lo único verificable contra
     * un papel.
     */
    val certificado: CorteCertificado? = null,
    /** Abonos que corresponden a este mes. */
    val pagado: Double = 0.0,
    /** Capital que sigue debiéndose al cerrar el mes. */
    val saldoAlCierre: Double = 0.0,
    /**
     * Las compras a una cuota que el corte de este mes facturó completas.
     *
     * Son las que explican [noExplicadoPorElDetalle]: el banco las cobra
     * íntegras en el corte, pero el modelo deriva su bloque del saldo, que es
     * otra cantidad, y la diferencia quedaba como un monto ciego que no se podía
     * abrir ni entender —"$620.220" sin decir de qué—.
     */
    val comprasDelCorte: List<Long> = emptyList(),
) {
    val capital: Double get() = certificado?.capital ?: cuotas.sumOf { it.capital }
    val interes: Double get() = certificado?.interes ?: cuotas.sumOf { it.interes }
    val cargosFijos: Double get() = certificado?.cargos ?: cargosFijosProyectados

    /** Las tres partes de lo que hay que girar. Suman [aPagar] por construcción. */
    val total: Double get() = capital + interes + cargosFijos

    val aPagar: Double get() = certificado?.exigido ?: total

    /**
     * Lo que suman las cuotas del detalle.
     *
     * Puede quedar por debajo del mínimo del banco, y la diferencia tiene un
     * nombre: las compras a una cuota, que el corte cobra completas. En la Gold,
     * $1.053.909 de cuotas frente a un mínimo de $2.511.457.
     */
    val totalDelDetalle: Double
        get() = cuotas.sumOf { it.total } + cargosFijosProyectados

    val hayDetalle: Boolean get() = cuotas.isNotEmpty()

    /** Cuánto del mínimo no lo explican las cuotas conocidas. */
    val noExplicadoPorElDetalle: Double
        get() = (aPagar - totalDelDetalle).coerceAtLeast(0.0)
}

/**
 * Un mes del plan, ya sea vivido o proyectado.
 */
data class MesDelPlan(
    val mes: YearMonth,
    /** 0 = el mes en curso. Negativo hacia atrás, positivo hacia adelante. */
    val desplazamiento: Int,
    val productos: List<ProductoDelMes>,
) {
    /**
     * Un mes es pasado cuando ya se facturó. El mes en curso no lo es: su cuota
     * todavía hay que pagarla, y es la cifra que se abre la app a mirar.
     */
    val esPasado: Boolean get() = desplazamiento < 0

    val total: Double get() = productos.sumOf { it.aPagar }
    val capital: Double get() = productos.sumOf { it.capital }
    val interes: Double get() = productos.sumOf { it.interes }
    val cargosFijos: Double get() = productos.sumOf { it.cargosFijos }
    val pagado: Double get() = productos.sumOf { it.pagado }
    val saldoAlCierre: Double get() = productos.sumOf { it.saldoAlCierre }

    val hayAlgo: Boolean get() = productos.any { it.aPagar > 0.005 || it.pagado > 0.005 }

    /** Cuántas de las cifras del mes las respalda un extracto del banco. */
    val certificados: Int get() = productos.count { it.certificado != null }

    val todoCertificado: Boolean
        get() = productos.isNotEmpty() && certificados == productos.size
}

/**
 * Arma la cuota de un mes cualquiera, hacia atrás o hacia adelante.
 *
 * **Pasado y futuro salen de la misma fórmula.** En una compra diferida el
 * capital de la cuota es constante y el interés se cobra sobre el saldo vivo, así
 * que basta saber en qué cuota va: a `d` meses de hoy, a una deuda con `r`
 * cuotas restantes le quedan `r − d`, su saldo es `capital · (r − d)` y su
 * interés `tasa · saldo`. Con `r − d ≤ 0` la deuda ya se extinguió y con
 * `r − d > N` todavía no existía. Reconstruir el pasado con un motor distinto al
 * que proyecta el futuro habría dado dos cifras para el mismo mes.
 *
 * El crédito de cuota fija sí necesita recorrer la recurrencia, pero es
 * invertible: de `S(t) = S(t−1)·(1+i) − D` sale `S(t−1) = (S(t) + D)/(1+i)`, así
 * que también se camina hacia atrás sin motor aparte.
 *
 * Lo reconstruido nunca pisa al extracto: cuando el banco ya facturó ese mes,
 * manda su cifra y el detalle queda como explicación de cómo se compuso.
 */
object CalendarioMensual {

    /** Cuántos meses se pueden mirar hacia atrás y hacia adelante. */
    const val MESES_ATRAS = 24
    const val MESES_ADELANTE = 36

    fun mes(
        portafolio: Portafolio,
        desplazamiento: Int,
        extractos: List<Statement> = emptyList(),
        movimientos: List<Movimiento> = emptyList(),
        hoy: YearMonth = YearMonth.now(),
        zona: ZoneId = ZoneId.systemDefault(),
    ): MesDelPlan {
        val objetivo = hoy.plusMonths(desplazamiento.toLong())

        // Indexado una vez: buscar el movimiento de cada obligación recorriendo
        // la lista entera convertía el mes en un producto de dos listas largas.
        val porId = movimientos.associateBy { it.id }

        // Cuántas cuotas hay que avanzar el modelo de **cada** producto para
        // llegar a este mes. No es el mismo número para todos: una tarjeta con
        // el corte ya pagado arranca un mes más adelante que otra que aún debe.
        val avanceDe = portafolio.productos.associate { producto ->
            producto.instrumentoId to mesesDesdeElAncla(producto, objetivo, hoy, zona)
        }

        val cuotasPorProducto = portafolio.snapshot.obligaciones
            .mapNotNull { obligacion ->
                val avance = avanceDe[obligacion.instrumentoId] ?: desplazamiento
                cuotaDe(obligacion, avance, porId)
            }
            .groupBy { (instrumentoId, _) -> instrumentoId }
            .mapValues { (_, pares) -> pares.map { it.second } }

        val creditoPorProducto = portafolio.snapshot.creditos
            .mapNotNull { credito ->
                val avance = avanceDe[credito.id] ?: desplazamiento
                cuotaDe(credito, avance)?.let { credito.id to it }
            }
            .toMap()

        val abonos = abonosPorProducto(movimientos, extractos, objetivo, zona)
        val certificados = certificadosPorProducto(extractos, objetivo, zona)
        // El corte que cerró este mes, para saber qué compras facturó.
        val cortesDelMes = extractos
            .filter { mesDe(it.periodoFin, zona) == objetivo }
            .associateBy { it.instrumentoId }

        val productos = portafolio.productos.map { producto ->
            when (producto.clase) {
                ClaseProducto.TARJETA -> deTarjeta(
                    producto = producto,
                    cuotas = cuotasPorProducto[producto.instrumentoId].orEmpty(),
                    certificado = certificados[producto.instrumentoId],
                    pagado = abonos[producto.instrumentoId] ?: 0.0,
                    comprasDelCorte = comprasDelCorte(
                        corte = cortesDelMes[producto.instrumentoId],
                        movimientos = movimientos,
                        instrumentoId = producto.instrumentoId,
                    ),
                )

                ClaseProducto.CREDITO -> deCredito(
                    producto = producto,
                    cuota = creditoPorProducto[producto.instrumentoId],
                    certificado = certificados[producto.instrumentoId],
                    pagado = abonos[producto.instrumentoId] ?: 0.0,
                )
            }
        }

        return MesDelPlan(
            mes = objetivo,
            desplazamiento = desplazamiento,
            // Lo que más pesa arriba: al abrir un mes lo primero que hay que ver
            // es qué producto se está llevando el dinero.
            productos = productos.sortedByDescending { it.aPagar },
        )
    }

    private fun deTarjeta(
        producto: ProductoEnPlan,
        cuotas: List<CuotaDelMes>,
        certificado: CorteCertificado?,
        pagado: Double,
        comprasDelCorte: List<Long> = emptyList(),
    ): ProductoDelMes {
        // La cuota de manejo se cobra mientras la tarjeta exista, pero solo
        // tiene sentido cobrarla en un mes donde hubo algo: en un mes vacío,
        // enseñarla sola sugeriría una deuda que no está.
        val hayActividad = cuotas.isNotEmpty() || certificado != null || pagado > 0.005
        return ProductoDelMes(
            instrumentoId = producto.instrumentoId,
            nombre = producto.nombre,
            clase = producto.clase,
            cuotas = cuotas.sortedByDescending { it.total },
            cargosFijosProyectados = if (hayActividad) producto.cargosFijos else 0.0,
            categoriaId = producto.categoriaId,
            certificado = certificado,
            pagado = pagado,
            saldoAlCierre = cuotas.sumOf { it.capital * cuotasQueSiguen(it) },
            comprasDelCorte = comprasDelCorte,
        )
    }

    /**
     * Las compras a una cuota que ese corte facturó.
     *
     * Se acota al periodo del extracto porque es exactamente lo que el banco
     * cobra completo en él: `Cuota transacciones` en el resumen del mínimo.
     */
    private fun comprasDelCorte(
        corte: Statement?,
        movimientos: List<Movimiento>,
        instrumentoId: Long,
    ): List<Long> {
        if (corte == null) return emptyList()

        return movimientos
            .filter {
                it.instrumentoId == instrumentoId &&
                    it.tipo.signo > 0 &&
                    (it.cuotaTotal ?: 1) <= 1 &&
                    it.fechaHora > corte.periodoInicio &&
                    it.fechaHora <= corte.periodoFin
            }
            .map { it.id }
    }

    private fun deCredito(
        producto: ProductoEnPlan,
        cuota: CuotaDelMes?,
        certificado: CorteCertificado?,
        pagado: Double,
    ) = ProductoDelMes(
        instrumentoId = producto.instrumentoId,
        nombre = producto.nombre,
        clase = producto.clase,
        cuotas = listOfNotNull(cuota),
        cargosFijosProyectados = if (cuota != null) producto.cargosFijos else 0.0,
        categoriaId = producto.categoriaId,
        certificado = certificado,
        pagado = pagado,
        saldoAlCierre = 0.0,
    )

    /**
     * Cuántos meses separan la primera cuota que proyecta el modelo del mes que
     * se está mirando.
     *
     * El modelo no arranca en "hoy": arranca en el próximo corte que se deba.
     * Si el corte del 15 de julio ya se pagó, la primera cuota que proyecta es
     * la del corte del 15 de agosto, que se paga a fin de agosto. Suponer que el
     * modelo empieza en el mes en curso hacía que agosto mostrara el total de un
     * corte sobre el detalle de otro.
     */
    private fun mesesDesdeElAncla(
        producto: ProductoEnPlan,
        objetivo: YearMonth,
        hoy: YearMonth,
        zona: ZoneId,
    ): Int {
        val ancla = producto.ultimoCorte
            ?.let { mesDe(it, zona) }
            ?.plusMonths(if (producto.cortePagado) 1L else 0L)
            ?: hoy

        return ChronoUnit.MONTHS.between(ancla, objetivo).toInt()
    }

    /** Cuotas que quedan **después** de la que se está cobrando. */
    private fun cuotasQueSiguen(cuota: CuotaDelMes): Int {
        val total = cuota.cuotasTotales ?: return 0
        val actual = cuota.numeroCuota ?: return 0
        return (total - actual).coerceAtLeast(0)
    }

    /**
     * Qué le toca pagar a una compra diferida en el mes `d`.
     *
     * @return el producto al que pertenece y su cuota, o null si esa deuda no
     *   estaba viva ese mes.
     */
    private fun cuotaDe(
        obligacion: Obligacion,
        desplazamiento: Int,
        movimientos: Map<Long, Movimiento>,
    ): Pair<Long, CuotaDelMes>? {
        // Una compra posterior al corte todavía no se factura: el reloj de la
        // deuda arranca en su propio corte, no en el que se está mirando.
        //
        // No hace falta cortar aquí con `avance < 0`: quien decide que la deuda
        // aún no existía es `cuotasTotales` unas líneas más abajo, y cortar antes
        // rompía la reconstrucción hacia atrás de las compras normales.
        val avance = desplazamiento - obligacion.mesesDeGracia

        val restantes = obligacion.cuotasRestantes - avance
        if (restantes <= 0) return null

        // Sin plazo conocido no se puede afirmar que la deuda existiera antes de
        // hoy: el extracto solo garantiza el saldo de ahora.
        val totales = obligacion.cuotasTotales
        if (totales != null && restantes > totales) return null
        if (totales == null && avance < 0) return null

        val saldo = obligacion.cuotaCapital * restantes
        val movimiento = movimientos[obligacion.id]

        return obligacion.instrumentoId to CuotaDelMes(
            obligacionId = obligacion.id,
            descripcion = obligacion.descripcion,
            numeroCuota = totales?.let { it - restantes + 1 },
            cuotasTotales = totales,
            capital = obligacion.cuotaCapital,
            interes = obligacion.tasaMensual * saldo,
            categoriaId = obligacion.categoriaId,
            movimientoId = movimiento?.id,
            comercio = movimiento?.contraparte,
            componentes = obligacion.componentes,
        )
    }

    /**
     * Qué le toca pagar a un crédito de cuota fija en el mes `d`.
     *
     * Se camina la recurrencia `d` veces, hacia adelante o hacia atrás. Hacia
     * atrás el saldo crece, así que se corta en la cuota 1: más allá el crédito
     * no existía y seguir devolvería un saldo mayor que el desembolso.
     */
    private fun cuotaDe(credito: CreditoFrances, desplazamiento: Int): CuotaDelMes? {
        if (!credito.esFactible) return null

        val cuotaHoy = credito.cuotaActual
        if (desplazamiento < 0) {
            if (cuotaHoy == null) return null
            if (cuotaHoy + desplazamiento < 1) return null
        }

        val i = credito.tasaMensual
        val disponible = credito.disponible
        var saldo = credito.saldoCapital

        if (desplazamiento > 0) {
            repeat(desplazamiento) {
                val interes = saldo * i
                saldo = (saldo - (disponible - interes)).coerceAtLeast(0.0)
            }
        } else {
            repeat(-desplazamiento) { saldo = (saldo + disponible) / (1 + i) }
        }

        if (saldo <= 0.005) return null

        val interes = saldo * i
        return CuotaDelMes(
            obligacionId = -credito.id,
            descripcion = credito.descripcion,
            numeroCuota = cuotaHoy?.plus(desplazamiento),
            cuotasTotales = cuotaHoy?.let { it + (credito.mesesRestantes ?: 0) - 1 },
            capital = minOf(disponible - interes, saldo).coerceAtLeast(0.0),
            interes = interes,
            categoriaId = credito.categoriaId,
            movimientoId = null,
            comercio = null,
        )
    }

    /**
     * Abonos que corresponden a este mes.
     *
     * **Un abono cuenta contra el corte que paga.** Casi siempre coincide con el
     * mes del movimiento —el corte cierra el 15 y se paga el 30 del mismo mes—,
     * pero no cuando el pago se adelanta o se atrasa cruzando el cambio de mes.
     * Ahí manda el corte, que es lo que el pago salda.
     */
    private fun abonosPorProducto(
        movimientos: List<Movimiento>,
        extractos: List<Statement>,
        mes: YearMonth,
        zona: ZoneId,
    ): Map<Long, Double> {
        val cortesDe = extractos.groupBy { it.instrumentoId }

        return movimientos
            .filter { it.tipo == TipoMovimiento.ABONO }
            .filter { abono ->
                mesImputado(abono, cortesDe[abono.instrumentoId].orEmpty(), zona) == mes
            }
            .groupBy { it.instrumentoId }
            .mapValues { (_, abonos) -> abonos.sumOf { it.valor } }
    }

    /**
     * A qué mes se imputa un abono.
     *
     * Paga el primer corte que ya estaba facturado cuando se hizo el pago y que
     * todavía no había vencido. Las dos condiciones importan:
     *
     * - `periodoFin ≤ pago`: no se puede pagar un corte que aún no se ha
     *   emitido. Sin esto, un abono de junio se imputaría al corte de agosto
     *   solo porque es el único importado.
     * - `pagarAntesDe ≥ pago`: un corte ya vencido lo pagó otro abono, no este.
     *
     * Sin ningún corte que encaje —porque no se importó o porque el pago llegó
     * tarde— manda la fecha del movimiento, que es lo único que se sabe.
     */
    private fun mesImputado(
        abono: Movimiento,
        cortes: List<Statement>,
        zona: ZoneId,
    ): YearMonth {
        val corte = cortes
            .filter { it.periodoFin <= abono.fechaHora && it.pagarAntesDe >= abono.fechaHora }
            .minByOrNull { it.pagarAntesDe }

        return mesDe(corte?.periodoFin ?: abono.fechaHora, zona)
    }

    /**
     * Lo que exigía el corte que cerró ese mes.
     *
     * Se busca por la **fecha de corte** y no por la fecha límite del banco: el
     * ciclo real es "cierra el 15, se paga el 30 del mismo mes", mientras que el
     * banco fecha el vencimiento el 3 del siguiente. Buscando por vencimiento,
     * el corte del 15 de julio caía en agosto y agosto dejaba de responder
     * cuánto hay que pagar a fin de este mes.
     */
    private fun certificadosPorProducto(
        extractos: List<Statement>,
        mes: YearMonth,
        zona: ZoneId,
    ): Map<Long, CorteCertificado> = extractos
        .filter { mesDe(it.periodoFin, zona) == mes }
        .associate { extracto ->
            extracto.instrumentoId to CorteCertificado(
                exigido = extracto.pagoMinimo.takeIf { it > 0.0 } ?: extracto.pagoTotal,
                interes = extracto.interesesCorrientes + extracto.interesesMora,
                cargos = extracto.otrosCargos,
            )
        }

    private fun mesDe(epochMillis: Long, zona: ZoneId): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(epochMillis).atZone(zona))
}

/** Lo que aporta una categoría al total de un mes o de toda la deuda. */
data class TajadaDeCategoria(
    val categoriaId: Long,
    val monto: Double,
    /** Parte del monto que son intereses y cargos: no baja la deuda ni un peso. */
    val costoFinanciero: Double,
) {
    val capital: Double get() = (monto - costoFinanciero).coerceAtLeast(0.0)
}

/**
 * Cómo se reparte una cifra entre las categorías.
 *
 * Las tajadas van de mayor a menor y las fracciones se calculan sobre el total
 * de la propia distribución: si sumaran sobre otra cosa, los porcentajes no
 * darían 100 y la lectura sería falsa.
 */
data class Distribucion(private val sinOrdenar: List<TajadaDeCategoria>) {

    val tajadas: List<TajadaDeCategoria> = sinOrdenar
        .filter { it.monto > 0.005 }
        .sortedByDescending { it.monto }

    val total: Double get() = tajadas.sumOf { it.monto }

    val costoFinanciero: Double get() = tajadas.sumOf { it.costoFinanciero }

    val hayAlgo: Boolean get() = tajadas.isNotEmpty()

    fun fraccion(tajada: TajadaDeCategoria): Float =
        if (total <= 0.0) 0f else (tajada.monto / total).toFloat().coerceIn(0f, 1f)

    companion object {
        val VACIA = Distribucion(emptyList())

        /**
         * Reparte la cuota de un mes.
         *
         * Los intereses de una compra van a **su** categoría, no a un cajón
         * aparte: el interés de haber diferido el mercado sigue siendo costo del
         * mercado, y sacarlo haría que Alimentación pareciera más barata de lo
         * que es. Lo que no se puede atribuir a ninguna compra —la cuota de
         * manejo, el seguro, la cuota de un crédito sin etiquetar— cae en la
         * categoría del producto, que por defecto es `Varios`.
         */
        fun delMes(mes: MesDelPlan): Distribucion {
            val montos = mutableMapOf<Long, Double>()
            val costos = mutableMapOf<Long, Double>()

            mes.productos.forEach { producto ->
                producto.cuotas.forEach { cuota ->
                    montos.merge(cuota.categoriaId, cuota.total, Double::plus)
                    costos.merge(cuota.categoriaId, cuota.interes, Double::plus)
                }
                if (producto.cargosFijosProyectados > 0.005) {
                    montos.merge(
                        producto.categoriaId,
                        producto.cargosFijosProyectados,
                        Double::plus,
                    )
                    costos.merge(
                        producto.categoriaId,
                        producto.cargosFijosProyectados,
                        Double::plus,
                    )
                }
                // Lo que el mínimo exige por encima de las cuotas conocidas son
                // las compras a una cuota, que el corte cobra completas. Se sabe
                // cuánto pero no en qué se fue, así que cae en `Varios`. Dejarlo
                // fuera haría que el reparto sumara menos que el mes y los
                // porcentajes mintieran sin que nada lo delatara.
                val sinExplicar = producto.noExplicadoPorElDetalle
                if (sinExplicar > 0.005) {
                    montos.merge(producto.categoriaId, sinExplicar, Double::plus)
                }
            }

            return construir(montos, costos)
        }

        /**
         * Reparte la deuda viva completa.
         *
         * Aquí el "costo financiero" es el interés que **falta por causarse**
         * hasta extinguir cada deuda: es lo que todavía se puede evitar, y por
         * eso es la cifra accionable frente a un saldo que ya está fijo.
         */
        fun deLaDeuda(portafolio: Portafolio): Distribucion {
            val montos = mutableMapOf<Long, Double>()
            val costos = mutableMapOf<Long, Double>()

            portafolio.snapshot.obligaciones.forEach { obligacion ->
                montos.merge(
                    obligacion.categoriaId,
                    obligacion.saldoPendiente + obligacion.interesRemanente,
                    Double::plus,
                )
                costos.merge(obligacion.categoriaId, obligacion.interesRemanente, Double::plus)
            }

            portafolio.snapshot.creditos.forEach { credito ->
                val meses = credito.mesesRestantes ?: 0
                val interes = (credito.disponible * meses - credito.saldoCapital)
                    .coerceAtLeast(0.0)
                montos.merge(
                    credito.categoriaId,
                    credito.saldoCapital + interes,
                    Double::plus,
                )
                costos.merge(credito.categoriaId, interes, Double::plus)
            }

            return construir(montos, costos)
        }

        private fun construir(
            montos: Map<Long, Double>,
            costos: Map<Long, Double>,
        ) = Distribucion(
            montos.map { (categoriaId, monto) ->
                TajadaDeCategoria(
                    categoriaId = categoriaId,
                    monto = monto,
                    costoFinanciero = costos[categoriaId] ?: 0.0,
                )
            }
        )
    }
}
