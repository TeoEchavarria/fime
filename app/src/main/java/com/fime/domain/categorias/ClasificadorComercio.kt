package com.fime.domain.categorias

import com.fime.data.db.entity.Categoria
import com.fime.data.db.entity.ReglaCategoria

/**
 * Adivina la categoría de una compra por el nombre del comercio.
 *
 * Es un diccionario local, no un modelo: la app no tiene acceso a internet y el
 * nombre del comercio es lo único que traen el SMS y el extracto. Acierta en los
 * comercios frecuentes de Colombia y deja el resto sin clasificar, que es lo
 * honesto: inventar una categoría es peor que admitir que no se sabe.
 *
 * **El orden importa.** Gana la primera regla que casa, así que las frases
 * específicas van antes que las genéricas: `MERCADO PAGO` es una pasarela de
 * pagos —puede ser cualquier cosa— y tiene que ganarle a `MERCADO`, que sí es
 * alimentación.
 *
 * Lo que el usuario corrija a mano pesa más que esto: ver [Categorizador].
 */
object ClasificadorComercio {

    /**
     * Una frase a buscar dentro del nombre del comercio.
     *
     * Por defecto casa **palabra completa**, porque casar por prefijo confunde
     * comercios de categorías distintas: `BAR` casaría con `BARBERIA` y una
     * peluquería entraría como alimentación. Cuando de verdad hace falta la raíz
     * —`ODONTOLOG` para cubrir odontología y odontológica— se marca con `*`.
     */
    @JvmInline
    private value class Frase(private val patron: String) {
        fun casa(textoConBordes: String): Boolean =
            if (patron.endsWith("*")) {
                textoConBordes.contains(" " + patron.dropLast(1))
            } else {
                textoConBordes.contains(" $patron ")
            }
    }

    private data class Regla(val categoriaId: Long, val frases: List<Frase>)

    private fun regla(categoriaId: Long, vararg frases: String) =
        Regla(categoriaId, frases.map { Frase(it) })

    private val REGLAS: List<Regla> = listOf(
        // Pasarelas y billeteras: el nombre no dice qué se compró, así que
        // clasificarlas sería inventar. Van primero para ganarle a `MERCADO`.
        regla(
            Categoria.VARIOS,
            "MERCADO PAGO", "MERCADOPAGO", "PAYU", "PAYPAL", "NEQUI", "DAVIPLATA",
            "BANCOLOMBIA", "PSE",
        ),

        regla(
            Categoria.ALIMENTACION,
            // Cadenas de mercado
            "EXITO", "CARULLA", "OLIMPICA", "JUMBO", "MAKRO", "ARA", "D1",
            "JUSTO Y BUENO", "SURTIMAX", "SURTIMAYORISTA", "SUPERINTER", "EURO",
            "LA VAQUITA", "ALKOSTO MERCADO", "SUPERMERCADO*", "MINIMERCADO*",
            "MERCADO", "FRUVER", "CARNICERIA*", "PANADERIA*", "PASTELERIA*",
            "REPOSTERIA*", "CIGARRERIA*", "TIENDA D1",
            // Domicilios
            "RAPPI*", "DIDI FOOD", "IFOOD", "DOMICILIOS",
            // Restaurantes y cafés
            "RESTAURANTE*", "ASADERO*", "PARRILLA", "PIZZERIA*", "PIZZA",
            "BURGER*", "HAMBURGU*", "MCDONALD*", "MC DONALD*", "KFC", "FRISBY",
            "EL CORRAL", "CREPES", "SUBWAY", "DOMINO", "PAPA JOHNS",
            "JUAN VALDEZ", "STARBUCKS", "TOSTAO", "DUNKIN", "OMA", "CAFE",
            "CAFETERIA*", "HELADERIA*", "POPSY", "SUSHI", "WOK", "AREPA*",
            "SANDWICH*", "COMIDA", "COMIDAS", "ALMUERZO*", "CERVECERIA*",
            "LICORERA*", "LICORES",
        ),

        regla(
            Categoria.TRANSPORTE,
            // Apps de movilidad
            "UBER", "DIDI", "CABIFY", "INDRIVE", "IN DRIVE", "TAXI*",
            // Combustible
            "TERPEL", "BIOMAX", "PRIMAX", "TEXACO", "PETROBRAS", "MOBIL",
            "ESSO", "ZEUS", "ESTACION DE SERVICIO", "EDS", "GASOLINA",
            "COMBUSTIBLE", "SERVICENTRO",
            // Vía y parqueo
            "PEAJE*", "PARQUEADERO*", "PARKING", "CITY PARKING",
            // Transporte público
            "CIVICA", "METRO DE MEDELLIN", "TRANSMILENIO", "TULLAVE",
            "TERMINAL DE TRANSPORTE", "FLOTA", "EXPRESO",
            // Aéreo
            "AVIANCA", "LATAM", "WINGO", "VIVA AIR", "SATENA", "COPA AIRLINES",
            // Vehículo
            "MONTALLANTAS", "SERVITECA", "LUBRICANTES", "AUTOLAVADO", "LAVADERO",
            "TECNICOMECANICA", "TECNOMECANICA", "SOAT", "RUNT", "AUTOPARTES",
            "REPUESTOS", "LLANTAS", "TALLER", "RENT A CAR", "LOCALIZA", "HERTZ",
            "MOTO", "MOTOS",
        ),

        regla(
            Categoria.PERSONAL,
            // Salud
            "FARMACIA*", "DROGUERIA*", "CRUZ VERDE", "LA REBAJA", "FARMATODO",
            "LOCATEL", "CLINICA*", "HOSPITAL*", "LABORATORIO*", "ODONTOLOG*",
            "CONSULTORIO*", "MEDICO*", "OPTICA*", "SURA", "SANITAS", "COOMEVA",
            "NUEVA EPS", "COLSANITAS",
            // Cuidado personal
            "GIMNASIO*", "SMARTFIT", "SMART FIT", "BODYTECH", "PELUQUERIA*",
            "BARBERIA*", "SPA", "ESTETICA",
            // Ocio y suscripciones
            "NETFLIX", "SPOTIFY", "DISNEY", "HBO", "PRIME VIDEO", "YOUTUBE",
            "APPLE", "GOOGLE", "MICROSOFT", "STEAM", "PLAYSTATION", "XBOX",
            "NINTENDO", "CINE", "CINEMARK", "CINE COLOMBIA", "ROYAL FILMS",
            "PROCINAL", "TEATRO", "TICKETMASTER", "TUBOLETA",
            // Ropa y calzado
            "ZARA", "FALABELLA", "ARTURO CALLE", "ADIDAS", "NIKE", "TENNIS",
            "KOAJ", "VELEZ", "TOTTO", "STUDIO F", "PAT PRIMO", "OFFCORSS",
            "BOSI", "SPRING STEP", "PULL BEAR", "BERSHKA", "AMERICANINO",
            "CHEVIGNON", "MARIO HERNANDEZ",
            // Formación
            "LIBRERIA*", "PANAMERICANA", "UNIVERSIDAD", "PLATZI", "UDEMY",
            "COURSERA", "DOMESTIKA",
        ),
    )

    /**
     * @return la categoría que se deduce del nombre, o null si no hay ninguna
     *   pista. Null y `Varios` no son lo mismo: null deja que decida otra
     *   fuente, y solo al final lo no decidido cae en `Varios`.
     */
    fun clasificar(comercio: String): Long? {
        val normalizado = ReglaCategoria.normalizar(comercio)
        if (normalizado.isEmpty()) return null

        val conBordes = " $normalizado "
        return REGLAS.firstOrNull { regla -> regla.frases.any { it.casa(conBordes) } }
            ?.categoriaId
    }
}
