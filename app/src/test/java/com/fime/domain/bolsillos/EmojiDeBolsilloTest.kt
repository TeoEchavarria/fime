package com.fime.domain.bolsillos

import com.fime.data.db.entity.Bolsillo
import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiDeBolsilloTest {

    @Test
    fun `sugiere por el nombre sin importar mayusculas ni tildes`() {
        assertEquals("🛒", EmojiDeBolsillo.sugerir("Mercado"))
        assertEquals("🚌", EmojiDeBolsillo.sugerir("TRANSPORTE"))
        assertEquals("🍻", EmojiDeBolsillo.sugerir("Salidas con amigos"))
        assertEquals("🚨", EmojiDeBolsillo.sugerir("Imprevistos"))
        assertEquals("📚", EmojiDeBolsillo.sugerir("Educación"))
    }

    @Test
    fun `sin pista usa el emoji por defecto`() {
        assertEquals(EmojiDeBolsillo.POR_DEFECTO, EmojiDeBolsillo.sugerir("Xyzzy"))
        assertEquals(EmojiDeBolsillo.POR_DEFECTO, EmojiDeBolsillo.sugerir(""))
    }

    @Test
    fun `un bolsillo sin emoji elegido muestra el sugerido y el elegido gana`() {
        assertEquals("🛒", Bolsillo(nombre = "Mercado", tope = 1.0).emojiVisible)
        assertEquals("🎁", Bolsillo(nombre = "Mercado", tope = 1.0, emoji = "🎁").emojiVisible)
    }

    @Test
    fun `todas las opciones del selector son distintas`() {
        assertEquals(EmojiDeBolsillo.OPCIONES.size, EmojiDeBolsillo.OPCIONES.toSet().size)
    }
}
