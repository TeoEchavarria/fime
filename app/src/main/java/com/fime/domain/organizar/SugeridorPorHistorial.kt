package com.fime.domain.organizar

import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min

/** Una categoría propuesta para un movimiento, con la razón en palabras. */
data class Sugerencia(val categoriaId: Long, val motivo: String)

/**
 * Propone la categoría de un movimiento a partir de los que el usuario ya organizó
 * **con el mismo destino**.
 *
 * Existe por las transferencias: «TRANSFERENCIAS A NEQUI» es el mismo texto cuando
 * se paga el bus que cuando se paga el almuerzo, así que ni el nombre ni una regla
 * por comercio sirven. Lo que sí distingue un caso de otro es **cuánto** y
 * **a qué hora**: seis mil pesos a las siete de la mañana se parecen a los
 * transportes anteriores, no a los almuerzos de veinte mil al mediodía.
 *
 * Es un vecino más cercano sencillo y explicable, no un modelo: mira los
 * movimientos ya decididos del mismo destino, mide qué tan parecidos son en monto
 * y hora, y deja votar a los más cercanos. Si no hay suficiente historia o los
 * vecinos no se ponen de acuerdo, **no sugiere nada**: inventar una respuesta
 * sería peor que preguntar.
 */
object SugeridorPorHistorial {

    /** Con menos movimientos decididos del mismo destino no hay de dónde aprender. */
    const val MINIMO_DE_HISTORIA = 2

    private const val VECINOS = 5

    /** El ganador debe reunir al menos esta parte de los votos para sugerirse. */
    private const val CONSENSO_MINIMO = 0.6

    /** Cuánto pesa la hora frente al monto en la distancia entre dos movimientos. */
    private const val PESO_DE_LA_HORA = 0.7

    /** Cuánto pesa el lugar en esa misma distancia. */
    private const val PESO_DEL_LUGAR = 0.8

    /**
     * Radio mínimo para decir que dos gastos son «del mismo lugar», en metros. Ni con
     * dos fixes perfectos tiene sentido ir por debajo: el GPS de un teléfono no baja de
     * unos 5 m y entre dos fixes se suma el error.
     */
    const val RADIO_MINIMO_M = 15.0

    /** Precisión que se supone cuando un fix guardado no la trae. */
    private const val PRECISION_SUPUESTA_M = 30.0

    /** Gastos ya organizados en un lugar para que se pueda aprender de él. */
    private const val MINIMO_EN_EL_LUGAR = 2

    /** Qué parte de los gastos de un lugar debe coincidir para sugerir por lugar. */
    private const val CONSENSO_DEL_LUGAR = 0.7

    fun sugerir(
        movimiento: Movimiento,
        decididos: List<Movimiento>,
        zona: ZoneId = ZoneId.systemDefault(),
    ): Sugerencia? =
        porDestino(movimiento, decididos, zona) ?: porLugar(movimiento, decididos)

    /** Lo que se aprende de los gastos con el mismo destino, afinado por monto, hora y lugar. */
    private fun porDestino(
        movimiento: Movimiento,
        decididos: List<Movimiento>,
        zona: ZoneId,
    ): Sugerencia? {
        val destino = ReglaCategoria.normalizar(movimiento.contraparte)
        if (destino.isEmpty()) return null

        val historia = decididos.filter {
            it.id != movimiento.id &&
                it.categoriaId != null &&
                ReglaCategoria.normalizar(it.contraparte) == destino
        }
        if (historia.size < MINIMO_DE_HISTORIA) return null

        val categorias = historia.map { it.categoriaId!! }.toSet()
        if (categorias.size == 1) {
            val unica = categorias.first()
            return Sugerencia(
                unica,
                if (historia.size >= 3) "Siempre la has puesto aquí" else "La última vez fue aquí",
            )
        }

        val cercanos = historia
            .map { it to distancia(movimiento, it, zona) }
            .sortedBy { it.second }
            .take(VECINOS)

        // Voto ponderado: el movimiento casi idéntico pesa mucho más que el lejano.
        val votos = HashMap<Long, Double>()
        for ((vecino, d) in cercanos) {
            val peso = 1.0 / (0.05 + d)
            votos.merge(vecino.categoriaId!!, peso, Double::plus)
        }
        val total = votos.values.sum()
        val (ganadora, puntos) = votos.maxByOrNull { it.value } ?: return null
        if (puntos / total < CONSENSO_MINIMO) return null

        val usoElLugar = movimiento.tieneUbicacion && cercanos.any { it.first.tieneUbicacion }
        return Sugerencia(
            ganadora,
            if (usoElLugar) {
                "Monto, hora y lugar parecidos a otros que ya organizaste"
            } else {
                "Monto y hora parecidos a otros que ya organizaste"
            },
        )
    }

    /**
     * «Casi todo lo que se paga aquí es esto.» Sirve cuando el destino no dice nada —un
     * comercio nuevo, una cuenta que nunca se había usado— pero el lugar sí.
     *
     * El radio es el **menor posible** para cada par: lo que quepa en la suma de sus
     * precisiones, con piso de [RADIO_MINIMO_M]. Con fixes buenos son unos 15 m; con
     * fixes de interior, más. No se inventa precisión que el GPS no dio.
     */
    private fun porLugar(movimiento: Movimiento, decididos: List<Movimiento>): Sugerencia? {
        if (!movimiento.tieneUbicacion) return null

        val aqui = decididos.filter {
            it.id != movimiento.id && it.categoriaId != null && enElMismoLugar(movimiento, it)
        }
        if (aqui.size < MINIMO_EN_EL_LUGAR) return null

        val porCategoria = aqui.groupingBy { it.categoriaId!! }.eachCount()
        val (ganadora, aciertos) = porCategoria.maxByOrNull { it.value } ?: return null
        if (aciertos.toDouble() / aqui.size < CONSENSO_DEL_LUGAR) return null

        val radio = aqui.maxOf { distanciaEnMetros(movimiento, it) ?: 0.0 }
            .coerceAtLeast(RADIO_MINIMO_M)
        return Sugerencia(
            ganadora,
            "Aquí (a menos de ${((radio / 5).toInt() + 1) * 5} m) pusiste $aciertos de ${aqui.size} gastos en esta categoría",
        )
    }

    /** Metros entre dos gastos, o null si alguno no tiene ubicación. */
    internal fun distanciaEnMetros(a: Movimiento, b: Movimiento): Double? {
        if (!a.tieneUbicacion || !b.tieneUbicacion) return null
        return Geo.distanciaMetros(a.latitud!!, a.longitud!!, b.latitud!!, b.longitud!!)
    }

    /**
     * ¿Se hicieron en el mismo sitio? Sí si la distancia cabe en la suma de lo que cada
     * fix se puede equivocar, con un piso de [RADIO_MINIMO_M]: dos fixes de 5 m se
     * comparan a 15 m, y dos de 60 m, a 120.
     */
    internal fun enElMismoLugar(a: Movimiento, b: Movimiento): Boolean {
        val d = distanciaEnMetros(a, b) ?: return false
        val margen = (a.precisionMetros ?: PRECISION_SUPUESTA_M) + (b.precisionMetros ?: PRECISION_SUPUESTA_M)
        return d <= maxOf(RADIO_MINIMO_M, margen)
    }

    /**
     * Qué tan distintos son dos movimientos: 0 es idéntico.
     *
     * El monto se compara en proporción (6.000 contra 8.000 se parecen; 6.000
     * contra 60.000, no) y la hora en el reloj de 24 h, donde las 23:30 y las
     * 00:30 están a una hora de distancia.
     */
    internal fun distancia(a: Movimiento, b: Movimiento, zona: ZoneId): Double {
        val monto = if (a.valor > 0 && b.valor > 0) abs(ln(a.valor / b.valor)) else 1.0
        val horaA = horaDelDia(a, zona)
        val horaB = horaDelDia(b, zona)
        // Una fila del extracto trae solo la fecha (00:00): su hora no dice nada,
        // así que no debe ni acercar ni alejar.
        val hora = if (horaA == null || horaB == null) {
            0.0
        } else {
            val d = abs(horaA - horaB)
            min(d, 24 - d) / 12.0
        }
        return monto + PESO_DE_LA_HORA * hora + PESO_DEL_LUGAR * distanciaDeLugar(a, b)
    }

    /**
     * Qué tan lejos están dos gastos, descontando lo que los fixes se pueden equivocar:
     * si la distancia cabe en el error, cuentan como el mismo punto (0). Si alguno no
     * tiene ubicación no aporta nada —ni acerca ni aleja—, para no castigar lo viejo.
     */
    internal fun distanciaDeLugar(a: Movimiento, b: Movimiento): Double {
        val d = distanciaEnMetros(a, b) ?: return 0.0
        val error = ((a.precisionMetros ?: PRECISION_SUPUESTA_M) + (b.precisionMetros ?: PRECISION_SUPUESTA_M)) / 2
        return ln(1.0 + maxOf(0.0, d - error) / 25.0)
    }

    /** Hora decimal (14.5 = 14:30), o null si el movimiento no tiene hora real. */
    internal fun horaDelDia(m: Movimiento, zona: ZoneId): Double? {
        val t = Instant.ofEpochMilli(m.fechaHora).atZone(zona)
        if (t.hour == 0 && t.minute == 0) return null
        return t.hour + t.minute / 60.0
    }
}
