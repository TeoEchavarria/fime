package com.fime.data.repo

import com.fime.data.db.dao.MovimientoDao
import com.fime.data.db.dao.SaldoPorInstrumento
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.domain.Deduplicator
import kotlinx.coroutines.flow.Flow

class MovimientoRepository(
    private val dao: MovimientoDao,
) {

    private companion object {
        /**
         * Cuántos días de calendario puede desfasarse una anotación manual de la
         * fecha con que el banco asienta el mismo movimiento.
         *
         * Uno, no dos: cubre el caso real —anotarlo hoy y que el banco lo tenga
         * con fecha de ayer— sin llegar a juntar dos movimientos de días
         * distintos. Se cuenta en días de calendario y no en horas porque la
         * hora es arbitraria: lo anotado a mano lleva la hora en que el usuario
         * lo escribió y lo del banco la del asiento, y entre las dos caben más
         * de 24 horas para un solo día de diferencia.
         */
        const val MARGEN_EN_DIAS = 1L
    }

    fun observarPorInstrumento(instrumentoId: Long): Flow<List<Movimiento>> =
        dao.observarPorInstrumento(instrumentoId)

    fun observarRecientes(limite: Int = 50): Flow<List<Movimiento>> = dao.observarRecientes(limite)

    /**
     * Todos los movimientos. Es la fuente que exige la proyección de deuda:
     * ver [com.fime.data.db.dao.MovimientoDao.observarTodos].
     */
    fun observarTodos(): Flow<List<Movimiento>> = dao.observarTodos()

    fun observarEnRango(instrumentoId: Long, desde: Long, hasta: Long): Flow<List<Movimiento>> =
        dao.observarEnRango(instrumentoId, desde, hasta)

    fun observarSaldo(instrumentoId: Long): Flow<Double> = dao.observarSaldo(instrumentoId)

    fun observarSaldos(): Flow<List<SaldoPorInstrumento>> = dao.observarSaldos()

    suspend fun guardarUbicacion(id: Long, ubicacion: com.fime.ubicacion.Ubicacion) =
        dao.guardarUbicacion(id, ubicacion.latitud, ubicacion.longitud, ubicacion.precisionMetros)

    suspend fun borrarUbicaciones() = dao.borrarUbicaciones()

    fun observarEgresosEnRango(instrumentoId: Long, desde: Long, hasta: Long): Flow<Double> =
        dao.observarEgresosEnRango(instrumentoId, desde, hasta)

    /**
     * Inserta calculando la huella de de-duplicación.
     *
     * @return el id del movimiento, o `null` si ya existía uno equivalente.
     */
    suspend fun registrar(movimiento: Movimiento): Long? {
        if (movimiento.fuente == FuenteMovimiento.SMS) return registrarSms(movimiento)

        val conHuella = movimiento.copy(huellaDedup = movimiento.calcularHuella(mutableMapOf()))

        // Un SMS puede ser el mismo gasto que ya trajo el extracto con su
        // autorización: sin esta comprobación entraría por segunda vez.
        val ocupadas = clavesGuardadas(listOf(movimiento.instrumentoId))
        if (claveDeFecha(conHuella, mutableMapOf()) in ocupadas) return null

        val id = dao.insertar(conHuella)
        return id.takeIf { it != -1L }
    }

    /**
     * Un SMS no es un lote: llega solo, y dos mensajes del mismo día y valor
     * pueden ser dos transferencias distintas.
     *
     * Con el ordinal siempre en 0 el segundo choca con el primero y se pierde sin
     * rastro: el 4 de octubre de 2026 una transferencia de $11.000 a las 17:06
     * desapareció porque ya había otra de $11.000 a las 13:41 hacia otra cuenta.
     * Aquí cada SMS que [Deduplicator.admiteSms] deja pasar recibe el primer
     * ordinal libre, de modo que el extracto —que numera por posición— los case
     * uno a uno.
     */
    private suspend fun registrarSms(movimiento: Movimiento): Long? {
        val base = Deduplicator.base(
            instrumentoId = movimiento.instrumentoId,
            fechaHora = movimiento.fechaHora,
            valor = movimiento.valor,
            numeroAutorizacion = null,
            esEntrada = movimiento.tipo.signo > 0,
        )
        val equivalentes = dao.deInstrumentos(listOf(movimiento.instrumentoId)).filter {
            Deduplicator.base(
                instrumentoId = it.instrumentoId,
                fechaHora = it.fechaHora,
                valor = it.valor,
                numeroAutorizacion = null,
                esEntrada = it.tipo.signo > 0,
            ) == base
        }
        if (!Deduplicator.admiteSms(movimiento, equivalentes)) return null

        val usadas = equivalentes.map { it.huellaDedup }.toSet()
        val ordinal = generateSequence(0) { it + 1 }
            .first { "$base${Deduplicator.SEPARADOR_ORDINAL}$it" !in usadas }

        val id = dao.insertar(
            movimiento.copy(
                huellaDedup = Deduplicator.huella(
                    instrumentoId = movimiento.instrumentoId,
                    fechaHora = movimiento.fechaHora,
                    valor = movimiento.valor,
                    numeroAutorizacion = null,
                    esEntrada = movimiento.tipo.signo > 0,
                    ordinal = ordinal,
                )
            )
        )
        return id.takeIf { it != -1L }
    }

    /**
     * Inserta un lote (importación de extracto) descartando los que ya existen.
     *
     * @return cuántos movimientos eran nuevos.
     */
    suspend fun registrarLote(movimientos: List<Movimiento>): ResultadoImportacion {
        // El mapa se comparte en todo el lote: dos movimientos idénticos dentro
        // del mismo archivo reciben ordinales 0 y 1, y ambos se conservan.
        val enLote = mutableMapOf<String, Int>()
        val conHuella = movimientos.map { it.copy(huellaDedup = it.calcularHuella(enLote)) }

        // Se lee lo guardado una sola vez por lote: hacerlo por fila convertiría
        // una importación de 300 movimientos en 300 consultas.
        val guardados = guardadosPorClave(movimientos.map { it.instrumentoId }.distinct())
        val contador = mutableMapOf<String, Int>()

        val nuevos = mutableListOf<Movimiento>()
        val refrescados = mutableListOf<Movimiento>()

        // Primera pasada: los que casan por día exacto, que son casi todos.
        val sinCasar = mutableListOf<Movimiento>()
        val casados = mutableSetOf<Long>()

        conHuella.forEach { entrante ->
            val yaEstaba = guardados[claveDeFecha(entrante, contador)]
            when {
                yaEstaba == null -> sinCasar += entrante
                else -> {
                    casados += yaEstaba.id
                    // El duplicado no se descarta sin más: si el que llega viene de un
                    // extracto, trae datos que el guardado no puede tener. Descartarlo
                    // dejaba una compra ya facturada marcada como "sin facturar" —y el
                    // saldo la sumaba encima del corte, $872.431 de más en la Gold— y
                    // congelaba el plan de cuotas del extracto anterior, así que una
                    // compra rediferida de 12 a 42 cuotas seguía cobrándose a 12.
                    if (entrante.conciliado) {
                        refrescados += yaEstaba.refrescadoCon(entrante)
                    } else if (yaEstaba.fuente == FuenteMovimiento.SMS &&
                        entrante.fuente == FuenteMovimiento.EXTRACTO
                    ) {
                        // El export de movimientos confirma una compra que solo
                        // se conocía por SMS, aunque todavía no esté facturada.
                        // Sin esto seguía figurando "capturada por SMS, sin plan
                        // de cuotas" cuando el banco ya había dicho a cuántas.
                        refrescados += yaEstaba.confirmadoPorExport(entrante)
                    }
                }
            }
        }

        // Segunda pasada: lo anotado a mano que el banco fecha un día distinto.
        // Va después a propósito, sobre lo que sobró de la primera: así una
        // coincidencia exacta siempre gana sobre una del día vecino.
        val aMano = guardados.values
            .filter { it.fuente == FuenteMovimiento.MANUAL && it.id !in casados }
            .toMutableList()

        sinCasar.forEach { entrante ->
            val gemelo = aMano.firstOrNull { it.esElMismoQue(entrante) }
            if (gemelo == null) {
                nuevos += entrante
            } else {
                aMano -= gemelo
                refrescados += gemelo.refrescadoCon(entrante)
            }
        }

        val ids = dao.insertarTodos(nuevos)
        val insertados = ids.count { it != -1L }
        if (refrescados.isNotEmpty()) dao.actualizarTodos(refrescados)

        return ResultadoImportacion(
            nuevos = insertados,
            duplicados = conHuella.size - insertados,
        )
    }

    /**
     * ¿Este movimiento del extracto es el que el usuario ya anotó a mano?
     *
     * La huella compara por **día exacto**, y eso basta entre el SMS y el
     * extracto porque los dos llevan la fecha del banco. Lo anotado a mano no:
     * el usuario lo escribe cuando se acuerda, y el banco lo contabiliza con su
     * propia fecha. Un día de diferencia bastaba para que el mismo pago entrara
     * dos veces.
     *
     * Pasó de verdad: el pago del crédito de $467.188 se anotó el 3 de agosto y
     * el banco lo asentó el 2. Al importar el archivo de movimientos la cuenta
     * quedó con $934.376 de salidas donde solo hubo $467.188, y el saldo se fue
     * a negativo sin ningún aviso.
     *
     * La tolerancia es de **un día y solo contra lo anotado a mano**. Ensancharla
     * o aplicarla al SMS colapsaría transacciones legítimamente iguales en días
     * seguidos, que es el error contrario y se paga igual de caro.
     */
    private fun Movimiento.esElMismoQue(delExtracto: Movimiento): Boolean {
        if (instrumentoId != delExtracto.instrumentoId) return false
        if (tipo.signo != delExtracto.tipo.signo) return false
        // Al peso: el usuario redondea y el banco no.
        if (kotlin.math.abs(valor - delExtracto.valor) >= 1.0) return false
        return diasEntre(fechaHora, delExtracto.fechaHora) <= MARGEN_EN_DIAS
    }

    private fun diasEntre(unaFecha: Long, otraFecha: Long): Long {
        val zona = java.time.ZoneId.systemDefault()
        val dia = { epoch: Long ->
            java.time.Instant.ofEpochMilli(epoch).atZone(zona).toLocalDate()
        }
        return kotlin.math.abs(
            java.time.temporal.ChronoUnit.DAYS.between(dia(unaFecha), dia(otraFecha))
        )
    }

    /**
     * Un SMS que el export de movimientos ya confirmó: pasa a ser dato del banco,
     * con las cuotas que el export trae, pero sigue sin facturar.
     */
    private fun Movimiento.confirmadoPorExport(delExport: Movimiento): Movimiento = copy(
        fuente = FuenteMovimiento.EXTRACTO,
        cuotaActual = delExport.cuotaActual ?: cuotaActual,
        cuotaTotal = delExport.cuotaTotal ?: cuotaTotal,
        valorCuota = delExport.valorCuota ?: valorCuota,
    )

    /**
     * Lo guardado que el extracto puede corregir, indexado por su clave de fecha.
     *
     * Solo se tocan los campos que el banco certifica. La categoría **no** entra:
     * es del usuario, y reimportar el extracto no puede borrar una corrección
     * suya. La fecha y el valor tampoco, porque son la clave de de-duplicación:
     * cambiarlas haría que el mismo movimiento dejara de reconocerse.
     */
    private fun Movimiento.refrescadoCon(delExtracto: Movimiento): Movimiento = copy(
        statementId = delExtracto.statementId ?: statementId,
        numeroAutorizacion = delExtracto.numeroAutorizacion ?: numeroAutorizacion,
        cuotaActual = delExtracto.cuotaActual ?: cuotaActual,
        cuotaTotal = delExtracto.cuotaTotal ?: cuotaTotal,
        valorCuota = delExtracto.valorCuota ?: valorCuota,
        interesMensual = delExtracto.interesMensual ?: interesMensual,
        interesAnual = delExtracto.interesAnual ?: interesAnual,
        saldoPendiente = delExtracto.saldoPendiente ?: saldoPendiente,
        conciliado = true,
    )

    /**
     * Claves de fecha que ya ocupa lo guardado.
     *
     * Es la segunda malla de de-duplicación, y existe porque la huella primaria es
     * **o** por autorización **o** por día, nunca las dos: una misma compra llega
     * con autorización desde el extracto y sin ella desde el export de
     * movimientos, así que sus huellas no pueden coincidir por construcción. En la
     * Gold *5678 eso duplicó las tres compras de MERCADO PAGO.
     *
     * Se calculan al vuelo para no depender de que las filas viejas las tengan
     * almacenadas.
     */
    private suspend fun clavesGuardadas(instrumentos: List<Long>): Set<String> =
        guardadosPorClave(instrumentos).keys

    /** Lo mismo que [clavesGuardadas], pero conservando la fila para poder corregirla. */
    private suspend fun guardadosPorClave(instrumentos: List<Long>): Map<String, Movimiento> {
        val contador = mutableMapOf<String, Int>()
        return dao.deInstrumentos(instrumentos)
            .associateBy { claveDeFecha(it, contador) }
    }

    /**
     * Día + signo + valor, con un ordinal **posicional**.
     *
     * El ordinal cuenta los equivalentes que van antes en la misma secuencia, no
     * los huecos libres: buscar el primer hueco libre nunca devolvería una clave
     * ocupada y la comprobación no detectaría nada.
     *
     * Es lo que conserva las transacciones legítimamente iguales —tres
     * transferencias de $15.000 el mismo día son tres, no una— mientras deja que
     * la primera de cada archivo choque con la primera de lo ya guardado.
     */
    private fun claveDeFecha(movimiento: Movimiento, contador: MutableMap<String, Int>): String {
        val base = Deduplicator.base(
            instrumentoId = movimiento.instrumentoId,
            fechaHora = movimiento.fechaHora,
            valor = movimiento.valor,
            // A propósito sin autorización: es lo que hace comparables las dos fuentes.
            numeroAutorizacion = null,
            esEntrada = movimiento.tipo.signo > 0,
        )

        val ordinal = contador.getOrDefault(base, 0)
        contador[base] = ordinal + 1
        return "$base${Deduplicator.SEPARADOR_ORDINAL}$ordinal"
    }

    suspend fun actualizar(movimiento: Movimiento) = dao.actualizar(movimiento)

    suspend fun eliminar(movimiento: Movimiento) = dao.eliminar(movimiento)

    suspend fun eliminarTodosDe(instrumentoId: Long) = dao.eliminarPorInstrumento(instrumentoId)

    /**
     * Calcula la huella asignando un ordinal **posicional dentro del lote**.
     *
     * El ordinal cuenta los equivalentes que van antes en el mismo archivo, no
     * los que ya están guardados. Esa distinción es la que hace que funcionen los
     * dos casos a la vez:
     *
     *  - Reimportar el archivo da los mismos ordinales, así que no duplica.
     *  - Tres transferencias de $15.000 el mismo día reciben 0, 1 y 2, y se
     *    conservan las tres.
     *  - Un SMS repetido entra siempre con ordinal 0 y choca consigo mismo, que
     *    es justo lo que debe pasar.
     */
    private fun Movimiento.calcularHuella(yaEnLote: MutableMap<String, Int>): String {
        val base = Deduplicator.base(
            instrumentoId = instrumentoId,
            fechaHora = fechaHora,
            valor = valor,
            numeroAutorizacion = numeroAutorizacion,
            esEntrada = tipo.signo > 0,
        )

        if (Deduplicator.tieneReferencia(numeroAutorizacion)) return base

        val posicion = yaEnLote.getOrDefault(base, 0)
        yaEnLote[base] = posicion + 1

        return Deduplicator.huella(
            instrumentoId = instrumentoId,
            fechaHora = fechaHora,
            valor = valor,
            numeroAutorizacion = numeroAutorizacion,
            esEntrada = tipo.signo > 0,
            ordinal = posicion,
        )
    }
}

data class ResultadoImportacion(
    val nuevos: Int,
    val duplicados: Int,
)
