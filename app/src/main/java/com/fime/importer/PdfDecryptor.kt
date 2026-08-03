package com.fime.importer

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** El PDF está protegido y hace falta la contraseña para leerlo. */
class PdfProtegidoException : Exception("El PDF está protegido con contraseña")

/** La contraseña dada no abre el documento. */
class ContrasenaIncorrectaException : Exception("La contraseña no abre este PDF")

/**
 * Descifra los PDF protegidos que entrega Bancolombia.
 *
 * Usa el manejador de seguridad estándar en su revisión 6 (`/R 6`, `/CFM AESV3`),
 * que es AES-256. Se implementó a mano porque `javax.crypto` y `MessageDigest`
 * ya traen todo lo necesario en Android y así no hace falta una librería de PDF.
 *
 * Sin esto, el extracto que el banco envía por correo o WhatsApp no se puede
 * importar: hay que abrirlo aparte y volver a guardarlo sin contraseña.
 *
 * Ojo con la revisión: en AES-256 la clave del archivo cifra **todos** los
 * objetos por igual. En las revisiones anteriores (AES-128, RC4) cada objeto
 * deriva su propia clave, y ese camino no está implementado.
 */
internal object PdfDecryptor {

    private val OCTETOS_HEX = Regex("""<([0-9A-Fa-f\s]+)>""")

    fun estaCifrado(bytes: ByteArray): Boolean =
        indiceDe(bytes, "/Encrypt".toByteArray(Charsets.ISO_8859_1)) >= 0

    /**
     * Deriva la clave del archivo a partir de la contraseña del usuario.
     *
     * @throws ContrasenaIncorrectaException si la contraseña no valida contra /U.
     */
    fun clave(bytes: ByteArray, contrasena: String): ByteArray {
        val dict = diccionarioCifrado(bytes)
            ?: throw PdfProtegidoException()

        val revision = Regex("""/R\s+(\d+)""").find(dict)?.groupValues?.get(1)?.toIntOrNull()
        if (revision != 5 && revision != 6) {
            throw PdfProtegidoException()
        }

        val u = hex(dict, "/U") ?: throw PdfProtegidoException()
        val ue = hex(dict, "/UE") ?: throw PdfProtegidoException()
        if (u.size < 48 || ue.size < 32) throw PdfProtegidoException()

        val clave = contrasena.toByteArray(Charsets.UTF_8).take(127).toByteArray()

        // /U son 48 bytes: 32 de hash, 8 de sal de validación y 8 de sal de clave.
        val salValidacion = u.copyOfRange(32, 40)
        val salClave = u.copyOfRange(40, 48)

        val calculado = hashDuro(clave, salValidacion, ByteArray(0), revision)
        if (!calculado.copyOfRange(0, 32).contentEquals(u.copyOfRange(0, 32))) {
            throw ContrasenaIncorrectaException()
        }

        // La clave intermedia abre /UE, que contiene la clave real del archivo.
        val intermedia = hashDuro(clave, salClave, ByteArray(0), revision)
        return aes(
            datos = ue.copyOfRange(0, 32),
            clave = intermedia.copyOfRange(0, 32),
            iv = ByteArray(16),
            descifrar = true,
            conRelleno = false,
        )
    }

    /**
     * Descifra un stream. En AESV3 los primeros 16 bytes son el vector de
     * inicialización y el resto el contenido.
     */
    fun descifrarStream(datos: ByteArray, claveArchivo: ByteArray): ByteArray? {
        if (datos.size <= 16) return null
        return runCatching {
            aes(
                datos = datos.copyOfRange(16, datos.size),
                clave = claveArchivo,
                iv = datos.copyOfRange(0, 16),
                descifrar = true,
                conRelleno = true,
            )
        }.getOrNull()
    }

    /**
     * Algoritmo 2.B del estándar: hash endurecido por iteración.
     *
     * Repite una ronda de AES-128-CBC y vuelve a resumir con SHA-256, 384 o 512
     * según el resto de los primeros 16 bytes. Termina cuando lleva al menos 64
     * rondas y el último byte cabe en el margen. Encarece a propósito el probar
     * contraseñas por fuerza bruta.
     */
    private fun hashDuro(
        contrasena: ByteArray,
        sal: ByteArray,
        datosUsuario: ByteArray,
        revision: Int,
    ): ByteArray {
        var k = MessageDigest.getInstance("SHA-256")
            .digest(contrasena + sal + datosUsuario)

        // La revisión 5 se queda en el primer resumen; la 6 itera.
        if (revision == 5) return k

        var ronda = 0
        while (true) {
            val bloque = contrasena + k + datosUsuario
            val k1 = ByteArray(bloque.size * 64)
            for (i in 0 until 64) bloque.copyInto(k1, i * bloque.size)

            val e = aes(
                datos = k1,
                clave = k.copyOfRange(0, 16),
                iv = k.copyOfRange(16, 32),
                descifrar = false,
                conRelleno = false,
            )

            // El resto define con qué SHA se sigue.
            var suma = 0
            for (i in 0 until 16) suma += e[i].toInt() and 0xFF
            k = when (suma % 3) {
                0 -> MessageDigest.getInstance("SHA-256").digest(e)
                1 -> MessageDigest.getInstance("SHA-384").digest(e)
                else -> MessageDigest.getInstance("SHA-512").digest(e)
            }

            ronda++
            if (ronda >= 64 && (e[e.size - 1].toInt() and 0xFF) <= ronda - 32) break
        }
        return k.copyOfRange(0, 32)
    }

    private fun aes(
        datos: ByteArray,
        clave: ByteArray,
        iv: ByteArray,
        descifrar: Boolean,
        conRelleno: Boolean,
    ): ByteArray {
        val transformacion = if (conRelleno) "AES/CBC/PKCS5Padding" else "AES/CBC/NoPadding"
        val cipher = Cipher.getInstance(transformacion)
        cipher.init(
            if (descifrar) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
            SecretKeySpec(clave, "AES"),
            IvParameterSpec(iv),
        )
        return cipher.doFinal(datos)
    }

    /** El diccionario /Encrypt nunca va cifrado: se puede leer tal cual. */
    private fun diccionarioCifrado(bytes: ByteArray): String? {
        val texto = bytes.toString(Charsets.ISO_8859_1)
        val i = texto.indexOf("/Filter /Standard").takeIf { it >= 0 }
            ?: texto.indexOf("/Filter/Standard").takeIf { it >= 0 }
            ?: return null

        // El objeto empieza antes del filtro; se toma una ventana holgada.
        val desde = (i - 400).coerceAtLeast(0)
        val hasta = (i + 900).coerceAtMost(texto.length)
        return texto.substring(desde, hasta)
    }

    private fun hex(dict: String, campo: String): ByteArray? {
        val i = dict.indexOf(campo).takeIf { it >= 0 } ?: return null
        val m = OCTETOS_HEX.find(dict, i) ?: return null
        val limpio = m.groupValues[1].filter { !it.isWhitespace() }
        if (limpio.length % 2 != 0) return null
        return ByteArray(limpio.length / 2) {
            limpio.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
    }

    private fun indiceDe(datos: ByteArray, patron: ByteArray): Int {
        outer@ for (i in 0..datos.size - patron.size) {
            for (j in patron.indices) if (datos[i + j] != patron[j]) continue@outer
            return i
        }
        return -1
    }
}
