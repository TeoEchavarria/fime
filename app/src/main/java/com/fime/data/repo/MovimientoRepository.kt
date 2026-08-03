package com.fime.data.repo

import com.fime.data.db.dao.MovimientoDao
import com.fime.data.db.dao.SaldoPorInstrumento
import com.fime.data.db.entity.Movimiento
import com.fime.domain.Deduplicator
import kotlinx.coroutines.flow.Flow

class MovimientoRepository(
    private val dao: MovimientoDao,
) {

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

    fun observarEgresosEnRango(instrumentoId: Long, desde: Long, hasta: Long): Flow<Double> =
        dao.observarEgresosEnRango(instrumentoId, desde, hasta)

    /**
     * Inserta calculando la huella de de-duplicación.
     *
     * @return el id del movimiento, o `null` si ya existía uno equivalente.
     */
    suspend fun registrar(movimiento: Movimiento): Long? {
        val conHuella = movimiento.copy(huellaDedup = movimiento.calcularHuella(mutableMapOf()))

        // Un SMS puede ser el mismo gasto que ya trajo el extracto con su
        // autorización: sin esta comprobación entraría por segunda vez.
        val ocupadas = clavesGuardadas(listOf(movimiento.instrumentoId))
        if (claveDeFecha(conHuella, mutableMapOf()) in ocupadas) return null

        val id = dao.insertar(conHuella)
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
        val ocupadas = clavesGuardadas(movimientos.map { it.instrumentoId }.distinct())
        val contador = mutableMapOf<String, Int>()
        val nuevos = conHuella.filter { claveDeFecha(it, contador) !in ocupadas }

        val ids = dao.insertarTodos(nuevos)
        val insertados = ids.count { it != -1L }

        return ResultadoImportacion(
            nuevos = insertados,
            duplicados = conHuella.size - insertados,
        )
    }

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
    private suspend fun clavesGuardadas(instrumentos: List<Long>): Set<String> {
        val contador = mutableMapOf<String, Int>()
        return dao.deInstrumentos(instrumentos)
            .map { claveDeFecha(it, contador) }
            .toSet()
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
