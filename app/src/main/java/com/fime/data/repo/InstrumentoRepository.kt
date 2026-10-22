package com.fime.data.repo

import com.fime.data.db.dao.InstrumentoDao
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.SIN_NUMERO
import com.fime.data.db.entity.TipoInstrumento
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class InstrumentoRepository(
    private val dao: InstrumentoDao,
) {

    fun observarActivos(): Flow<List<Instrumento>> = dao.observarActivos()

    fun observarTarjetas(): Flow<List<Instrumento>> =
        dao.observarPorTipo(TipoInstrumento.TARJETA_CREDITO)

    fun observarCreditos(): Flow<List<Instrumento>> =
        dao.observarPorTipo(TipoInstrumento.CREDITO)

    fun observarCuentas(): Flow<List<Instrumento>> =
        dao.observarPorTipo(TipoInstrumento.CUENTA)

    fun observarPorId(id: Long): Flow<Instrumento?> = dao.observarPorId(id)

    fun observarPendientesDeNombrar(): Flow<List<Instrumento>> = dao.observarPendientesDeNombrar()

    suspend fun porId(id: Long): Instrumento? = dao.porId(id)

    suspend fun predeterminada(): Instrumento? = dao.predeterminada()

    /** true si ya existe algún producto. Lo usa la siembra para no duplicar. */
    suspend fun hayAlguno(): Boolean = dao.contar() > 0

    /**
     * Crea la cuenta de Ahorros cuando no hay ningún producto.
     *
     * La condición es "no hay nada", no "no existe la predeterminada": así, si el
     * usuario borra Ahorros pero conserva sus tarjetas, la cuenta no reaparece
     * sola. Solo vuelve si la app queda completamente vacía, que es el arranque
     * inicial o un borrado total.
     */
    suspend fun sembrarCuentaPorDefecto() {
        if (dao.contar() > 0) return

        dao.insertar(
            Instrumento(
                tipo = TipoInstrumento.CUENTA,
                alias = "Ahorros",
                // Sin dígitos reales: no corresponde a ninguna cuenta del banco
                // todavía, así que no debe competir con las que crean los SMS.
                last4 = SIN_NUMERO,
                esPredeterminada = true,
                pendienteDeNombrar = false,
            )
        )
    }

    /**
     * Devuelve el instrumento de esos 4 dígitos, creándolo si no existe.
     *
     * Los SMS llegan sin aviso previo: si el usuario todavía no registró la tarjeta,
     * se crea sola marcada como [Instrumento.pendienteDeNombrar] para no perder el
     * movimiento, y el dashboard le pide un alias después.
     */
    suspend fun obtenerOCrearPorLast4(last4: String, tipo: TipoInstrumento): Instrumento {
        dao.porLast4(last4, tipo)?.let { return it }

        val nuevo = Instrumento(
            tipo = tipo,
            alias = aliasProvisional(tipo, last4),
            last4 = last4,
            pendienteDeNombrar = true,
        )
        val id = dao.insertar(nuevo)
        return nuevo.copy(id = id)
    }

    private fun aliasProvisional(tipo: TipoInstrumento, last4: String) = when (tipo) {
        TipoInstrumento.TARJETA_CREDITO -> "Tarjeta *$last4"
        TipoInstrumento.CUENTA -> "Cuenta *$last4"
        TipoInstrumento.CREDITO -> "Crédito *$last4"
    }

    /**
     * Devuelve la cuenta de esos 4 dígitos, reutilizando la cuenta por defecto
     * si todavía no tiene número real.
     *
     * Evita que al importar el extracto aparezca una segunda cuenta al lado de
     * "Ahorros": la que ya está simplemente adopta el número.
     */
    suspend fun obtenerOAdoptarCuenta(last4: String): Instrumento {
        dao.porLast4(last4, TipoInstrumento.CUENTA)?.let { return it }

        val porDefecto = dao.predeterminada()
        if (porDefecto != null && porDefecto.last4 == SIN_NUMERO) {
            val adoptada = porDefecto.copy(last4 = last4)
            dao.actualizar(adoptada)
            return adoptada
        }

        return obtenerOCrearPorLast4(last4, TipoInstrumento.CUENTA)
    }

    /**
     * La cuenta a la que se imputa lo que no dice a cuál pertenece.
     *
     * Los SMS de nómina no traen número —"en tu cuenta de Ahorros"— y hay que
     * decidir dónde van. El orden es: la predeterminada, la del mismo banco que
     * mandó el aviso, y solo entonces la primera que haya.
     *
     * El paso del emisor no es un adorno. Sin él, "la primera cuenta" sale de un
     * `ORDER BY alias`, y en cuanto entró la Cuenta Nu *1033 pasó a ordenarse
     * antes que la Cuenta *7462: la nómina de $3.094.561 de Bancolombia terminó
     * abonada en la cuenta de Nu, y la de Bancolombia quedó $3 millones corta.
     *
     * @param emisor el banco que reporta el movimiento. Ver [com.fime.sms.SmsParser.EMISOR].
     */
    suspend fun cuentaPrincipal(emisor: String? = null): Instrumento? {
        dao.predeterminada()?.takeIf { it.tipo == TipoInstrumento.CUENTA }?.let { return it }

        val cuentas = dao.observarPorTipo(TipoInstrumento.CUENTA).first()
        if (emisor != null) {
            cuentas.firstOrNull { it.emisor.equals(emisor, ignoreCase = true) }?.let { return it }
        }
        return cuentas.firstOrNull()
    }

    suspend fun insertar(instrumento: Instrumento): Long = dao.insertar(instrumento)

    suspend fun actualizar(instrumento: Instrumento) = dao.actualizar(instrumento)

    suspend fun renombrar(instrumento: Instrumento, alias: String) =
        dao.actualizar(instrumento.copy(alias = alias, pendienteDeNombrar = false))

    suspend fun eliminar(instrumento: Instrumento) = dao.eliminar(instrumento)
}
