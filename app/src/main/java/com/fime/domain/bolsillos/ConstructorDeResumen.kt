package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import com.fime.data.db.entity.TipoMovimiento
import com.fime.domain.categorias.Categorizador
import com.fime.protocolo.AvisoMovimientoDto
import com.fime.protocolo.BolsilloDto
import com.fime.protocolo.CategoriaGastoDto
import com.fime.protocolo.PeriodoDto
import com.fime.protocolo.Protocolo
import com.fime.protocolo.ResumenDto
import java.time.LocalDate
import java.time.ZoneId

/**
 * Arma lo que se le manda al reloj.
 *
 * Es una función pura de los datos: no toca la base ni Android, para poder probar
 * qué verá el reloj sin tener un reloj. Quien la llama lee las tablas y pasa
 * las listas.
 */
object ConstructorDeResumen {

    /**
     * Cada bolsillo con sus últimos periodos, el vigente primero.
     *
     * @param colorArgb color ARGB de un índice de la paleta; se recibe para que
     *   el dominio no dependa de Compose.
     */
    fun resumen(
        bolsillos: List<Bolsillo>,
        categorias: List<Categoria>,
        reglas: List<ReglaCategoria>,
        movimientos: List<Movimiento>,
        hoy: LocalDate,
        ahora: Long,
        colorArgb: (Int) -> Int,
        zona: ZoneId = ZoneId.systemDefault(),
        periodos: Int = Protocolo.PERIODOS_PUBLICADOS,
    ): ResumenDto {
        val categorizador = categorizadorDe(categorias, reglas)

        // Solo los que el usuario quiere ver en el reloj, y con tope: más de cinco
        // anillos en una muñeca dejan de leerse.
        val enReloj = bolsillos
            .filter { it.mostrarEnReloj }
            .take(Bolsillo.MAXIMO_EN_RELOJ)

        // Un cálculo por cada periodo hacia atrás, no uno por bolsillo: así los
        // gastos se agrupan una sola vez por pasada.
        val porPeriodo: List<List<GastoDeBolsillo>> = (0 until periodos).map { atras ->
            CalculadoraBolsillos.calcular(
                bolsillos = enReloj,
                categorias = categorias,
                movimientos = movimientos,
                categorizador = categorizador,
                hoy = hoy,
                atras = atras,
                zona = zona,
            )
        }

        return ResumenDto(
            generadoEn = ahora,
            bolsillos = enReloj.mapIndexed { indice, bolsillo ->
                BolsilloDto(
                    id = bolsillo.id,
                    nombre = bolsillo.nombre,
                    emoji = bolsillo.emojiVisible,
                    tope = bolsillo.tope,
                    color = colorArgb(bolsillo.colorIndex),
                    periodicidad = bolsillo.periodicidad.etiqueta,
                    enTile = bolsillo.mostrarEnTile,
                    periodos = porPeriodo.map { gastos ->
                        val gasto = gastos[indice]
                        PeriodoDto(
                            etiqueta = gasto.periodo.etiqueta(),
                            gastado = gasto.gastado,
                            categorias = gasto.porCategoria.map { (categoria, valor) ->
                                CategoriaGastoDto(categoria.nombre, valor)
                            },
                        )
                    },
                )
            },
        )
    }

    /**
     * El aviso de un movimiento recién registrado.
     *
     * Lo que se resalta es a dónde pertenece: el bolsillo, si la categoría
     * cuenta para uno, o la categoría si no. Un ingreso o el pago de una tarjeta
     * no son gasto de nada, así que se rotulan por lo que son en vez de
     * inventarles un bolsillo.
     */
    fun aviso(
        movimiento: Movimiento,
        producto: String,
        bolsillos: List<Bolsillo>,
        categorias: List<Categoria>,
        reglas: List<ReglaCategoria>,
        movimientos: List<Movimiento>,
        hoy: LocalDate,
        colorArgb: (Int) -> Int,
        zona: ZoneId = ZoneId.systemDefault(),
    ): AvisoMovimientoDto {
        val categorizador = categorizadorDe(categorias, reglas)
        val asignador = AsignadorDeBolsillo(categorias, bolsillos, categorizador)
        val tipo = etiquetaDeTipo(movimiento.tipo)
        val comercio = movimiento.contraparte.trim()

        if (!CalculadoraBolsillos.esGasto(movimiento)) {
            return AvisoMovimientoDto(
                movimientoId = movimiento.id,
                destino = tipo,
                emoji = "",
                categoria = "",
                esBolsillo = false,
                color = colorArgb(Categoria.BASE.first { it.id == Categoria.VARIOS }.colorIndex),
                tipo = tipo,
                valor = movimiento.valor,
                comercio = comercio,
                producto = producto,
                gastado = null,
                tope = null,
            )
        }

        val categoria = asignador.categoriaDe(movimiento)
        val bolsillo = asignador.bolsilloDe(movimiento)
        val estado = bolsillo?.let { b ->
            CalculadoraBolsillos.calcular(
                bolsillos = listOf(b),
                categorias = categorias,
                movimientos = movimientos,
                categorizador = categorizador,
                hoy = hoy,
                zona = zona,
            ).single()
        }

        return AvisoMovimientoDto(
            movimientoId = movimiento.id,
            destino = bolsillo?.nombre ?: categoria?.nombre ?: "Sin categoría",
            emoji = bolsillo?.emojiVisible.orEmpty(),
            categoria = categoria?.nombre ?: "Sin categoría",
            esBolsillo = bolsillo != null,
            color = colorArgb(bolsillo?.colorIndex ?: categoria?.colorIndex ?: 0),
            tipo = tipo,
            valor = movimiento.valor,
            comercio = comercio,
            producto = producto,
            gastado = estado?.gastado,
            tope = estado?.tope,
        )
    }

    private fun categorizadorDe(categorias: List<Categoria>, reglas: List<ReglaCategoria>) =
        Categorizador(reglas = reglas, existentes = categorias.map { it.id }.toSet())

    fun etiquetaDeTipo(tipo: TipoMovimiento): String = when (tipo) {
        TipoMovimiento.COMPRA -> "Compra"
        TipoMovimiento.AVANCE -> "Avance"
        TipoMovimiento.ABONO -> "Pago"
        TipoMovimiento.CARGO -> "Cargo"
        TipoMovimiento.TRANSFERENCIA_SALIDA -> "Transferencia"
        TipoMovimiento.TRANSFERENCIA_ENTRADA -> "Ingreso"
        TipoMovimiento.OTRO -> "Movimiento"
    }
}
