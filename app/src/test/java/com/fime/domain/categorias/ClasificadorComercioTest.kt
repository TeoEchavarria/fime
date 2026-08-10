package com.fime.domain.categorias

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.FuenteMovimiento
import com.fime.data.db.entity.Movimiento
import com.fime.data.db.entity.ReglaCategoria
import com.fime.data.db.entity.TipoMovimiento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * El clasificador solo tiene el nombre del comercio para trabajar, así que lo
 * que hay que proteger es que no se pase de listo: acertar en lo frecuente y
 * callarse en lo demás.
 */
class ClasificadorComercioTest {

    @Test
    fun `reconoce las cadenas de mercado aunque traigan el local pegado`() {
        assertEquals(Categoria.ALIMENTACION, ClasificadorComercio.clasificar("EXITO POBLADO 4471"))
        assertEquals(Categoria.ALIMENTACION, ClasificadorComercio.clasificar("D1 LAURELES 2210"))
        assertEquals(Categoria.ALIMENTACION, ClasificadorComercio.clasificar("Rappi Colombia"))
    }

    @Test
    fun `reconoce movilidad y combustible`() {
        assertEquals(Categoria.TRANSPORTE, ClasificadorComercio.clasificar("UBER TRIP"))
        assertEquals(Categoria.TRANSPORTE, ClasificadorComercio.clasificar("EDS TERPEL LA 33"))
        assertEquals(Categoria.TRANSPORTE, ClasificadorComercio.clasificar("PEAJE AMAGA"))
    }

    /**
     * El caso que obliga a que el orden de las reglas importe: una pasarela de
     * pagos no dice qué se compró, y `MERCADO PAGO` contiene `MERCADO`.
     */
    @Test
    fun `una pasarela de pagos no se clasifica como mercado`() {
        assertEquals(Categoria.VARIOS, ClasificadorComercio.clasificar("MERCADO PAGO*SPOTIFY"))
        assertEquals(Categoria.ALIMENTACION, ClasificadorComercio.clasificar("MERCADO DEL BARRIO"))
    }

    /**
     * El caso que obliga a casar palabra completa: `BAR` es un prefijo de
     * `BARBERIA`, y la regla de alimentación se evalúa antes que la de personal.
     */
    @Test
    fun `una barberia no entra como alimentacion`() {
        assertEquals(Categoria.PERSONAL, ClasificadorComercio.clasificar("BARBERIA EL PARCE"))
    }

    @Test
    fun `las raices marcadas si casan por prefijo`() {
        assertEquals(Categoria.PERSONAL, ClasificadorComercio.clasificar("ODONTOLOGIA INTEGRAL"))
        assertEquals(Categoria.PERSONAL, ClasificadorComercio.clasificar("DROGUERIAS UNIDAS"))
    }

    @Test
    fun `un comercio desconocido no se inventa una categoria`() {
        assertNull(ClasificadorComercio.clasificar("ZZQ SERVICIOS SAS"))
        assertNull(ClasificadorComercio.clasificar(""))
    }

    @Test
    fun `los acentos no cambian el resultado`() {
        assertEquals(
            ClasificadorComercio.clasificar("PANADERIA LA ESPIGA"),
            ClasificadorComercio.clasificar("Panadería La Espiga"),
        )
    }
}

/** La precedencia entre lo corregido a mano, la regla del comercio y el diccionario. */
class CategorizadorTest {

    private fun compra(comercio: String, categoriaId: Long? = null) = Movimiento(
        id = 1,
        instrumentoId = 1,
        tipo = TipoMovimiento.COMPRA,
        fechaHora = 0,
        valor = 50_000.0,
        contraparte = comercio,
        categoriaId = categoriaId,
        fuente = FuenteMovimiento.SMS,
    )

    @Test
    fun `sin nada que lo decida cae en varios`() {
        assertEquals(Categoria.VARIOS, Categorizador().de(compra("ZZQ SERVICIOS SAS")))
    }

    @Test
    fun `el diccionario decide cuando no hay regla`() {
        assertEquals(Categoria.TRANSPORTE, Categorizador().de(compra("UBER TRIP")))
    }

    /**
     * Lo corregido para un comercio tiene que ganarle al diccionario: si no, la
     * corrección del usuario se revertiría sola en la siguiente lectura.
     */
    @Test
    fun `la regla del comercio le gana al diccionario`() {
        val categorizador = Categorizador(
            reglas = listOf(ReglaCategoria("UBER TRIP", Categoria.PERSONAL)),
        )

        assertEquals(Categoria.PERSONAL, categorizador.de(compra("Uber Trip")))
    }

    @Test
    fun `lo marcado en la compra concreta le gana a la regla del comercio`() {
        val categorizador = Categorizador(
            reglas = listOf(ReglaCategoria("UBER TRIP", Categoria.PERSONAL)),
        )

        assertEquals(
            Categoria.ALIMENTACION,
            categorizador.de(compra("UBER TRIP", categoriaId = Categoria.ALIMENTACION)),
        )
    }

    /**
     * Una categoría borrada no puede seguir apareciendo: su deuda quedaría fuera
     * del reparto y los porcentajes sumarían menos de 100 sin explicación.
     */
    @Test
    fun `una categoria que ya no existe cae de vuelta en varios`() {
        val categorizador = Categorizador(
            reglas = emptyList(),
            existentes = setOf(Categoria.PERSONAL, Categoria.VARIOS),
        )

        assertEquals(
            Categoria.VARIOS,
            categorizador.de(compra("EXITO POBLADO", categoriaId = 99)),
        )
    }
}
