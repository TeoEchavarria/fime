package com.fime.protocolo

import org.json.JSONArray
import org.json.JSONObject

/**
 * Lo que se dicen el teléfono y el reloj.
 *
 * Este archivo lo compilan **los dos módulos** (`:app` y `:reloj`) desde la misma
 * carpeta, para que el formato no pueda divergir: si un lado cambia un campo, el
 * otro deja de compilar en vez de fallar en silencio en la muñeca.
 *
 * Viaja por la capa de datos de Wear OS (Bluetooth entre los dos aparatos): no
 * usa internet ni necesita el permiso, que Fime no declara a propósito.
 */
object Protocolo {
    /** Capacidad que anuncia el reloj; el teléfono la busca para saber si hay app allí. */
    const val CAPACIDAD_RELOJ = "fime_reloj"

    /** Teléfono → reloj, DataItem persistente: el resumen de bolsillos por periodo. */
    const val RUTA_RESUMEN = "/fime/bolsillos"

    /** Teléfono → reloj, mensaje efímero: un movimiento que acaba de registrarse. */
    const val RUTA_MOVIMIENTO = "/fime/movimiento"

    /** Reloj → teléfono, mensaje: «mándame el resumen otra vez». */
    const val RUTA_PEDIR_RESUMEN = "/fime/pedir_resumen"

    const val CLAVE_JSON = "json"
    const val CLAVE_GENERADO = "generado"

    /** Cuántos periodos hacia atrás se publican, contando el vigente. */
    const val PERIODOS_PUBLICADOS = 6
}

/** El gasto de una categoría dentro de un bolsillo. */
data class CategoriaGastoDto(val nombre: String, val gastado: Double)

/** Un periodo de un bolsillo: «Octubre 2026», cuánto se gastó y en qué. */
data class PeriodoDto(
    val etiqueta: String,
    val gastado: Double,
    val categorias: List<CategoriaGastoDto>,
)

data class BolsilloDto(
    val id: Long,
    val nombre: String,
    /** Emoji del bolsillo: es lo que lo identifica en los anillos, donde no cabe el nombre. */
    val emoji: String,
    val tope: Double,
    /** Color ARGB ya resuelto en el teléfono, para que el reloj no replique la paleta. */
    val color: Int,
    val periodicidad: String,
    /** El usuario lo destacó para el tile del reloj. */
    val enTile: Boolean,
    /** El índice 0 es el periodo vigente; los siguientes, los anteriores. */
    val periodos: List<PeriodoDto>,
)

data class ResumenDto(
    val generadoEn: Long,
    val bolsillos: List<BolsilloDto>,
) {
    fun toJson(): String = JSONObject().apply {
        put("generadoEn", generadoEn)
        put("bolsillos", JSONArray().apply {
            bolsillos.forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id)
                    put("nombre", b.nombre)
                    put("emoji", b.emoji)
                    put("tope", b.tope)
                    put("color", b.color)
                    put("periodicidad", b.periodicidad)
                    put("enTile", b.enTile)
                    put("periodos", JSONArray().apply {
                        b.periodos.forEach { p ->
                            put(JSONObject().apply {
                                put("etiqueta", p.etiqueta)
                                put("gastado", p.gastado)
                                put("categorias", JSONArray().apply {
                                    p.categorias.forEach { c ->
                                        put(JSONObject().apply {
                                            put("nombre", c.nombre)
                                            put("gastado", c.gastado)
                                        })
                                    }
                                })
                            })
                        }
                    })
                })
            }
        })
    }.toString()

    companion object {
        fun desdeJson(texto: String): ResumenDto {
            val raiz = JSONObject(texto)
            val bolsillos = raiz.getJSONArray("bolsillos")
            return ResumenDto(
                generadoEn = raiz.getLong("generadoEn"),
                bolsillos = List(bolsillos.length()) { i ->
                    val b = bolsillos.getJSONObject(i)
                    val periodos = b.getJSONArray("periodos")
                    BolsilloDto(
                        id = b.getLong("id"),
                        nombre = b.getString("nombre"),
                        emoji = b.optString("emoji", ""),
                        tope = b.getDouble("tope"),
                        color = b.getInt("color"),
                        periodicidad = b.getString("periodicidad"),
                        // Opcional: un resumen publicado por una versión anterior no lo trae.
                        enTile = b.optBoolean("enTile", false),
                        periodos = List(periodos.length()) { j ->
                            val p = periodos.getJSONObject(j)
                            val categorias = p.getJSONArray("categorias")
                            PeriodoDto(
                                etiqueta = p.getString("etiqueta"),
                                gastado = p.getDouble("gastado"),
                                categorias = List(categorias.length()) { k ->
                                    val c = categorias.getJSONObject(k)
                                    CategoriaGastoDto(c.getString("nombre"), c.getDouble("gastado"))
                                },
                            )
                        },
                    )
                },
            )
        }
    }
}

/**
 * Un movimiento recién registrado, tal como lo ve el reloj.
 *
 * Lo primero que importa es **a qué pertenece**: [destino] es el bolsillo si la
 * categoría cuenta para uno, y si no, la propia categoría. El reloj lo pone como
 * título; el monto y el comercio van debajo.
 */
data class AvisoMovimientoDto(
    val movimientoId: Long,
    /** Bolsillo, o categoría cuando no hay bolsillo. Es lo más grande de la notificación. */
    val destino: String,
    /** Emoji del bolsillo; vacío cuando el título es una categoría. */
    val emoji: String,
    /** Categoría, siempre. Con bolsillo se muestra como contexto. */
    val categoria: String,
    val esBolsillo: Boolean,
    val color: Int,
    /** «Compra», «Transferencia», «Pago»… */
    val tipo: String,
    val valor: Double,
    val comercio: String,
    /** Producto de donde salió: «Visa *5678». */
    val producto: String,
    /** Gastado y tope del bolsillo en su periodo vigente; null si no hay bolsillo. */
    val gastado: Double?,
    val tope: Double?,
) {
    fun toJson(): String = JSONObject().apply {
        put("movimientoId", movimientoId)
        put("destino", destino)
        put("emoji", emoji)
        put("categoria", categoria)
        put("esBolsillo", esBolsillo)
        put("color", color)
        put("tipo", tipo)
        put("valor", valor)
        put("comercio", comercio)
        put("producto", producto)
        gastado?.let { put("gastado", it) }
        tope?.let { put("tope", it) }
    }.toString()

    companion object {
        fun desdeJson(texto: String): AvisoMovimientoDto {
            val o = JSONObject(texto)
            return AvisoMovimientoDto(
                movimientoId = o.getLong("movimientoId"),
                destino = o.getString("destino"),
                emoji = o.optString("emoji", ""),
                categoria = o.getString("categoria"),
                esBolsillo = o.getBoolean("esBolsillo"),
                color = o.getInt("color"),
                tipo = o.getString("tipo"),
                valor = o.getDouble("valor"),
                comercio = o.getString("comercio"),
                producto = o.getString("producto"),
                gastado = if (o.has("gastado")) o.getDouble("gastado") else null,
                tope = if (o.has("tope")) o.getDouble("tope") else null,
            )
        }
    }
}
