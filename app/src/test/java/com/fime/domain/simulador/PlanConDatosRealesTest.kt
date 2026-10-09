package com.fime.domain.simulador

import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Instrumento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.Statement
import com.fime.data.db.entity.TipoInstrumento
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Reproduce el plan de pagos con el contenido **real** de la base del teléfono.
 *
 * Existe para poder contrastar lo que la app calcula contra lo que el banco
 * cobra de verdad, sin tener que leerlo en la pantalla. El volcado va aparte
 * (`estado_real.tsv`, sin versionar) porque son datos personales.
 */
class PlanConDatosRealesTest {

    private val recurso = "/estado_real.tsv"

    @Before
    fun comprobarRecurso() {
        assumeTrue(
            "Falta $recurso (volcado de la base real, no se versiona)",
            javaClass.getResourceAsStream(recurso) != null,
        )
    }

    private fun epoch(f: LocalDate) =
        f.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private class Estado(
        val productos: List<Instrumento>,
        val extractos: List<Statement>,
        val movimientos: List<Movimiento>,
    )

    private fun cargar(): Estado {
        val productos = mutableListOf<Instrumento>()
        val extractos = mutableListOf<Statement>()
        val movimientos = mutableListOf<Movimiento>()

        javaClass.getResourceAsStream(recurso)!!.bufferedReader().forEachLine { linea ->
            val c = linea.split("\t")
            fun d(i: Int) = c.getOrNull(i)?.takeIf { it.isNotBlank() }?.toDoubleOrNull()
            fun l(i: Int) = c.getOrNull(i)?.takeIf { it.isNotBlank() }?.toLongOrNull()
            fun n(i: Int) = c.getOrNull(i)?.takeIf { it.isNotBlank() }?.toIntOrNull()
            fun s(i: Int) = c.getOrNull(i).orEmpty()

            when (c[0]) {
                "I" -> productos += Instrumento(
                    id = l(1)!!,
                    tipo = TipoInstrumento.valueOf(s(2)),
                    alias = s(3),
                    last4 = s(4),
                    emisor = s(5),
                    cupoTotal = d(6),
                    tasaMensual = d(7),
                    tasaEfectivaAnual = d(8),
                    saldoInicial = d(9),
                    valorInicial = d(10),
                )

                "S" -> extractos += Statement(
                    id = l(1)!!,
                    instrumentoId = l(2)!!,
                    periodoInicio = l(3)!!,
                    periodoFin = l(4)!!,
                    pagarAntesDe = l(5)!!,
                    pagoMinimo = d(6) ?: 0.0,
                    pagoTotal = d(7) ?: 0.0,
                    saldoAnterior = d(8) ?: 0.0,
                    comprasDelMes = d(9) ?: 0.0,
                    interesesCorrientes = d(10) ?: 0.0,
                    interesesMora = d(11) ?: 0.0,
                    otrosCargos = d(12) ?: 0.0,
                    pagosAbonos = d(13) ?: 0.0,
                    cupoDisponible = d(14),
                    saldoTotal = d(15),
                    saldoCapital = d(16),
                    cuotaNumero = n(17),
                    saldoOtraMoneda = d(18),
                    otraMoneda = c.getOrNull(19)?.takeIf { it.isNotBlank() },
                )

                "M" -> movimientos += Movimiento(
                    id = l(1)!!,
                    instrumentoId = l(2)!!,
                    statementId = l(3),
                    tipo = TipoMovimiento.valueOf(s(4)),
                    fechaHora = l(5)!!,
                    valor = d(6) ?: 0.0,
                    contraparte = s(7),
                    cuotaActual = n(8),
                    cuotaTotal = n(9),
                    valorCuota = d(10),
                    interesMensual = d(11),
                    saldoPendiente = d(12),
                    fuente = FuenteMovimiento.valueOf(s(13)),
                    conciliado = s(14) == "1",
                )
            }
        }
        return Estado(productos, extractos, movimientos)
    }

    /**
     * Imprime el plan tal como lo arma la app, para poder contrastarlo contra el
     * recibo del banco línea por línea.
     */
    @Test
    fun `que cobra la app el proximo mes`() {
        val e = cargar()
        val hoy = epoch(LocalDate.of(2026, 9, 17))

        val p = ConstructorPortafolio.construir(
            productos = e.productos,
            movimientos = e.movimientos,
            extractos = e.extractos,
            hoy = hoy,
        )

        println("==== PLAN QUE MUESTRA LA APP (al 17 sep 2026) ====")
        p.desglose.lineas.forEach { l ->
            println(
                "%-22s capital=%,12.0f  interes=%,10.0f  cargos=%,9.0f  TOTAL=%,12.0f  saldo=%,13.0f  deudas=%d"
                    .format(l.nombre, l.capital, l.interes, l.cargosFijos, l.total, l.saldo, l.deudasVivas)
            )
        }
        println("TOTAL del mes: %,.0f".format(p.desglose.total))
        println("deuda total  : %,.0f".format(p.deudaTotal))
        println("falta corte  : %,.0f".format(p.faltaDeEsteCorte))
        p.avisos.forEach { println("AVISO: $it") }

        // Ojo con qué se compara. Cuando el corte del mes ya está importado, lo
        // que el banco cobra **ahora** es `faltaDeEsteCorte`, y el desglose de
        // abajo es la proyección del corte SIGUIENTE. Solo son la misma cifra
        // mientras el corte del mes no haya entrado.
        println()
        println("==== PROYECCIÓN DEL PRÓXIMO CORTE vs RECIBO DE SEPTIEMBRE ====")
        listOf(
            "Gold" to 1_154_666.0,
            "Blue" to 212_424.0,
        ).forEach { (nombre, real) ->
            val linea = p.desglose.lineas.firstOrNull { it.nombre == nombre }
            if (linea == null) {
                println("%-6s real=%,12.0f | la app no le proyecta cuota".format(nombre, real))
            } else {
                println(
                    "%-6s real=%,12.0f | app=%,12.0f (%+,.0f)"
                        .format(nombre, real, linea.total, linea.total - real)
                )
            }
        }

        println()
        println("==== OBLIGACIONES VIVAS POR TARJETA ====")
        p.snapshot.obligaciones
            .groupBy { it.instrumentoId }
            .forEach { (id, obs) ->
                val nombre = e.productos.first { it.id == id }.alias
                println("-- $nombre")
                obs.sortedByDescending { it.saldoPendiente }.forEach { o ->
                    println(
                        "   %-28s cuota=%,10.0f x %2d restantes  tasa=%.4f%%  saldo=%,12.0f  gracia=%d"
                            .format(
                                o.descripcion.take(28), o.cuotaCapital, o.cuotasRestantes,
                                o.tasaMensual * 100, o.saldoPendiente, o.mesesDeGracia,
                            )
                    )
                }
            }
    }
}
