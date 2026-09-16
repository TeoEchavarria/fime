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
 * Clave ya validada de un PDF cifrado. Sabe descifrar sus streams.
 *
 * Es una interfaz y no un `ByteArray` porque las dos familias de cifrado que
 * usan los bancos no se descifran igual: en AES-256 la clave del archivo sirve
 * para todos los objetos, mientras que en RC4 **cada objeto deriva la suya** a
 * partir de su número. Sin esa distinción, el extracto de Nu se descifraba con
 * la clave equivocada y no se recuperaba ni un carácter.
 */
internal interface ClavePdf {
    /**
     * @param objeto número del objeto que contiene el stream (`12` en `12 0 obj`).
     * @param generacion generación del objeto (casi siempre 0).
     * @return el contenido en claro, o null si no se pudo descifrar.
     */
    fun descifrarStream(datos: ByteArray, objeto: Int, generacion: Int): ByteArray?
}

/**
 * Descifra los PDF protegidos que entregan los bancos.
 *
 * Implementa el manejador de seguridad estándar en sus dos familias vigentes:
 *
 *  - **`/R 5` y `/R 6` (AES-256)**, que es lo que manda Bancolombia. La clave del
 *    archivo cifra todos los objetos por igual.
 *  - **`/R 2` y `/R 3` (RC4 de 40 y 128 bits)**, que es lo que manda Nu. Aquí la
 *    clave del archivo solo es la semilla: cada objeto deriva la suya mezclándola
 *    con su número y su generación.
 *
 * Se implementó a mano porque `javax.crypto` y `MessageDigest` ya traen todo lo
 * necesario en Android y así no hace falta arrastrar una librería de PDF.
 *
 * Sin esto, el extracto que el banco envía por correo o WhatsApp no se puede
 * importar: hay que abrirlo aparte y volver a guardarlo sin contraseña.
 */
internal object PdfDecryptor {

    private val OCTETOS_HEX = Regex("""<([0-9A-Fa-f\s]+)>""")

    /**
     * Relleno estándar con el que se completan las contraseñas cortas en RC4.
     * Está fijado en la especificación; no es un valor arbitrario.
     */
    private val RELLENO = byteArrayOf(
        0x28, 0xBF.toByte(), 0x4E, 0x5E, 0x4E, 0x75, 0x8A.toByte(), 0x41,
        0x64, 0x00, 0x4E, 0x56, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0x08,
        0x2E, 0x2E, 0x00, 0xB6.toByte(), 0xD0.toByte(), 0x68, 0x3E, 0x80.toByte(),
        0x2F, 0x0C, 0xA9.toByte(), 0xFE.toByte(), 0x64, 0x53, 0x69, 0x7A,
    )

    fun estaCifrado(bytes: ByteArray): Boolean =
        indiceDe(bytes, "/Encrypt".toByteArray(Charsets.ISO_8859_1)) >= 0

    /**
     * Deriva y valida la clave del documento a partir de la contraseña del usuario.
     *
     * @throws ContrasenaIncorrectaException si la contraseña no valida contra /U.
     * @throws PdfProtegidoException si el cifrado no es de los soportados.
     */
    fun clave(bytes: ByteArray, contrasena: String): ClavePdf {
        val texto = bytes.toString(Charsets.ISO_8859_1)
        val dict = diccionarioCifrado(texto) ?: throw PdfProtegidoException()

        return when (val revision = entero(dict, "/R") ?: throw PdfProtegidoException()) {
            5, 6 -> ClaveAes256(claveAes256(dict, contrasena, revision))

            // Las revisiones 2 y 3 son RC4 por definición. La 4 elige el algoritmo
            // en `/CFM`, y solo `/V2` es RC4: si dice AESV2 hay que descifrar con
            // AES-128 y una clave que lleva sal, que no está implementado.
            // Rechazarlo es mejor que devolver basura silenciosamente.
            2, 3 -> ClaveRc4(claveRc4(dict, texto, contrasena, revision))
            4 -> if (Regex("""/CFM\s*/V2""").containsMatchIn(dict)) {
                ClaveRc4(claveRc4(dict, texto, contrasena, revision))
            } else {
                throw PdfProtegidoException()
            }

            else -> throw PdfProtegidoException()
        }
    }

    // --- AES-256 (revisiones 5 y 6) -----------------------------------------

    /** En AES-256 la clave del archivo cifra todos los objetos por igual. */
    private class ClaveAes256(private val claveArchivo: ByteArray) : ClavePdf {
        /** Los primeros 16 bytes del stream son el vector de inicialización. */
        override fun descifrarStream(datos: ByteArray, objeto: Int, generacion: Int): ByteArray? {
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
    }

    private fun claveAes256(dict: String, contrasena: String, revision: Int): ByteArray {
        val u = octetos(dict, "/U") ?: throw PdfProtegidoException()
        val ue = octetos(dict, "/UE") ?: throw PdfProtegidoException()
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

    // --- RC4 (revisiones 2, 3 y 4) ------------------------------------------

    /**
     * En RC4 la clave del archivo **no** descifra nada por sí sola: de ella y del
     * número de objeto sale una clave distinta para cada stream.
     */
    private class ClaveRc4(private val claveArchivo: ByteArray) : ClavePdf {
        override fun descifrarStream(datos: ByteArray, objeto: Int, generacion: Int): ByteArray? =
            runCatching { rc4(claveDelObjeto(objeto, generacion), datos) }.getOrNull()

        /**
         * Algoritmo 1: se resume la clave del archivo con los tres bytes bajos
         * del número de objeto y los dos de la generación, y se recorta a
         * `n + 5` bytes (16 como máximo).
         */
        private fun claveDelObjeto(objeto: Int, generacion: Int): ByteArray {
            val extendida = claveArchivo + byteArrayOf(
                (objeto and 0xFF).toByte(),
                ((objeto shr 8) and 0xFF).toByte(),
                ((objeto shr 16) and 0xFF).toByte(),
                (generacion and 0xFF).toByte(),
                ((generacion shr 8) and 0xFF).toByte(),
            )
            val resumen = MessageDigest.getInstance("MD5").digest(extendida)
            return resumen.copyOfRange(0, minOf(claveArchivo.size + 5, 16))
        }
    }

    /**
     * Algoritmo 2 del estándar: la clave del archivo sale de resumir la
     * contraseña rellenada junto con `/O`, `/P` y el primer elemento de `/ID`.
     *
     * El `/ID` vive en el tráiler, no en el diccionario de cifrado, y por eso
     * hay que pasar el documento entero.
     */
    private fun claveRc4(
        dict: String,
        texto: String,
        contrasena: String,
        revision: Int,
    ): ByteArray {
        val o = octetos(dict, "/O") ?: throw PdfProtegidoException()
        val u = octetos(dict, "/U") ?: throw PdfProtegidoException()
        val p = entero(dict, "/P") ?: throw PdfProtegidoException()
        val id = primerId(texto) ?: throw PdfProtegidoException()

        // La revisión 2 siempre usa 40 bits; las demás lo declaran en /Length.
        val largoClave = if (revision == 2) 5 else largoDeClave(dict)
        if (largoClave !in 5..16) throw PdfProtegidoException()

        val rellenada = (contrasena.toByteArray(Charsets.ISO_8859_1) + RELLENO).copyOfRange(0, 32)

        val md5 = MessageDigest.getInstance("MD5")
        md5.update(rellenada)
        md5.update(o, 0, minOf(32, o.size))
        // /P entra como entero de 32 bits con signo, en orden little-endian.
        md5.update(
            byteArrayOf(
                (p and 0xFF).toByte(),
                ((p shr 8) and 0xFF).toByte(),
                ((p shr 16) and 0xFF).toByte(),
                ((p ushr 24) and 0xFF).toByte(),
            )
        )
        md5.update(id)
        // Desde la revisión 4 se puede dejar los metadatos sin cifrar, y entonces
        // entran cuatro bytes en uno a la mezcla.
        if (revision >= 4 && Regex("""/EncryptMetadata\s+false""").containsMatchIn(dict)) {
            md5.update(byteArrayOf(-1, -1, -1, -1))
        }

        var clave = md5.digest()
        // A partir de la revisión 3 se reamasa 50 veces para encarecer la fuerza bruta.
        if (revision >= 3) {
            repeat(50) {
                clave = MessageDigest.getInstance("MD5").digest(clave.copyOfRange(0, largoClave))
            }
        }
        clave = clave.copyOfRange(0, largoClave)

        if (!validaRc4(clave, u, id, revision)) throw ContrasenaIncorrectaException()
        return clave
    }

    /**
     * Comprueba la contraseña contra `/U`, que es el relleno estándar cifrado.
     *
     * La revisión 2 lo cifra de una pasada; a partir de la 3 se cifra el resumen
     * del relleno y se repasa 19 veces más con la clave alterada, y solo los
     * primeros 16 bytes son comparables: los otros 16 son relleno arbitrario.
     */
    private fun validaRc4(clave: ByteArray, u: ByteArray, id: ByteArray, revision: Int): Boolean {
        if (revision == 2) {
            return u.size >= 32 && rc4(clave, RELLENO).contentEquals(u.copyOfRange(0, 32))
        }

        var valor = rc4(clave, MessageDigest.getInstance("MD5").digest(RELLENO + id))
        for (i in 1..19) {
            val alterada = ByteArray(clave.size) { (clave[it].toInt() xor i).toByte() }
            valor = rc4(alterada, valor)
        }
        return u.size >= 16 && valor.copyOfRange(0, 16).contentEquals(u.copyOfRange(0, 16))
    }

    /** RC4 a mano: son veinte líneas y evita depender de que el proveedor lo traiga. */
    private fun rc4(clave: ByteArray, datos: ByteArray): ByteArray {
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) {
            j = (j + s[i] + (clave[i % clave.size].toInt() and 0xFF)) and 0xFF
            val t = s[i]; s[i] = s[j]; s[j] = t
        }

        val salida = ByteArray(datos.size)
        var a = 0
        var b = 0
        for (k in datos.indices) {
            a = (a + 1) and 0xFF
            b = (b + s[a]) and 0xFF
            val t = s[a]; s[a] = s[b]; s[b] = t
            salida[k] = (datos[k].toInt() xor s[(s[a] + s[b]) and 0xFF]).toByte()
        }
        return salida
    }

    // --- Lectura del diccionario --------------------------------------------

    /**
     * El diccionario /Encrypt nunca va cifrado: se puede leer tal cual.
     *
     * Se sigue la referencia del tráiler (`/Encrypt 88 0 R`) para recortar el
     * objeto entero. Buscar una ventana alrededor de `/Filter /Standard` no
     * basta: cuando `/O` y `/U` vienen como cadenas literales —y no en hexa,
     * como hace Nu en la cuenta de ahorros— contienen bytes cualesquiera, `>>`
     * incluido, y la ventana recorta la clave por la mitad.
     */
    private fun diccionarioCifrado(texto: String): String? {
        val referencia = Regex("""/Encrypt\s+(\d+)\s+\d+\s+R""").find(texto)
        if (referencia != null) {
            val numero = referencia.groupValues[1]
            val objeto = Regex(
                """(?<![0-9])$numero\s+\d+\s+obj(.*?)endobj""",
                RegexOption.DOT_MATCHES_ALL,
            ).find(texto)
            if (objeto != null) return objeto.groupValues[1]
        }

        // Cifrados sin referencia indirecta: el diccionario va dentro del tráiler.
        val i = texto.indexOf("/Filter /Standard").takeIf { it >= 0 }
            ?: texto.indexOf("/Filter/Standard").takeIf { it >= 0 }
            ?: return null
        return texto.substring((i - 400).coerceAtLeast(0), (i + 900).coerceAtMost(texto.length))
    }

    /**
     * Primer elemento de `/ID`, que entra en la derivación de la clave RC4.
     *
     * Se busca desde el final —el tráiler vigente es el último cuando el archivo
     * trae actualizaciones incrementales— y se sigue hacia atrás mientras no
     * parezca un `/ID` de verdad: los datos binarios de un stream pueden contener
     * esos tres bytes por casualidad, y quedarse en el primero que aparece haría
     * fallar el descifrado con la contraseña correcta.
     */
    private fun primerId(texto: String): ByteArray? {
        var i = texto.lastIndexOf("/ID")
        while (i >= 0) {
            val j = texto.indexOf('[', i)
            if (j in i..(i + 8)) {
                octetosDesde(texto, j + 1)?.let { if (it.isNotEmpty()) return it }
            }
            i = texto.lastIndexOf("/ID", i - 1)
        }
        return null
    }

    /**
     * El largo de la clave RC4, en bytes.
     *
     * `/Length` aparece **dos veces** y con unidades distintas: la del
     * diccionario de cifrado va en bits (`/Length 128`) y la del filtro va en
     * bytes (`/CF << /StdCF << /CFM /V2 /Length 16 >> >>`). En el extracto de
     * tarjeta de Bancolombia el filtro va primero, así que quedarse con la
     * primera daba 16 bits → 2 bytes, se rechazaba el archivo por "protección no
     * soportada" y la app volvía a pedir la contraseña sin decir nada.
     *
     * Se normalizan todas a bytes —lo que pase de 40 son bits— y se toma la
     * mayor: las dos formas describen la misma clave, así que coinciden.
     */
    private fun largoDeClave(dict: String): Int =
        Regex("""\Q/Length\E\s*(\d+)""").findAll(dict)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .map { if (it > 40) it / 8 else it }
            .filter { it in 5..16 }
            .maxOrNull()
            ?: 5

    private fun entero(dict: String, campo: String): Int? =
        Regex("""\Q$campo\E\s*(-?\d+)""").find(dict)?.groupValues?.get(1)?.toIntOrNull()

    /** Lee una cadena de bytes, venga en hexa (`<AB…>`) o literal (`(…)`). */
    private fun octetos(dict: String, campo: String): ByteArray? {
        val i = dict.indexOf(campo).takeIf { it >= 0 } ?: return null
        return octetosDesde(dict, i + campo.length)
    }

    private fun octetosDesde(texto: String, desde: Int): ByteArray? {
        var i = desde
        while (i < texto.length && texto[i].isWhitespace()) i++
        if (i >= texto.length) return null

        return when (texto[i]) {
            '<' -> {
                val m = OCTETOS_HEX.find(texto, i) ?: return null
                if (m.range.first != i) return null
                val limpio = m.groupValues[1].filter { !it.isWhitespace() }
                if (limpio.length % 2 != 0) return null
                ByteArray(limpio.length / 2) {
                    limpio.substring(it * 2, it * 2 + 2).toInt(16).toByte()
                }
            }

            '(' -> literal(texto, i)
            else -> null
        }
    }

    /**
     * Recorta una cadena literal contando paréntesis y respetando los escapes.
     *
     * `/O` y `/U` son 32 bytes cualesquiera: con frecuencia traen paréntesis
     * sueltos, que el productor escapa. Cortar en el primer `)` partiría la clave.
     */
    private fun literal(texto: String, inicio: Int): ByteArray? {
        val salida = java.io.ByteArrayOutputStream()
        var profundidad = 0
        var i = inicio

        while (i < texto.length) {
            val c = texto[i]
            when {
                c == '\\' -> {
                    if (i + 1 >= texto.length) return null
                    if (texto[i + 1] in '0'..'7') {
                        var octal = 0
                        var digitos = 0
                        i++
                        while (i < texto.length && texto[i] in '0'..'7' && digitos < 3) {
                            octal = octal * 8 + (texto[i] - '0'); i++; digitos++
                        }
                        salida.write(octal and 0xFF)
                        continue
                    }
                    salida.write(escape(texto[i + 1]).code and 0xFF)
                    i += 2
                    continue
                }

                c == '(' -> {
                    profundidad++
                    if (profundidad > 1) salida.write(c.code)
                }

                c == ')' -> {
                    profundidad--
                    if (profundidad == 0) return salida.toByteArray()
                    salida.write(c.code)
                }

                else -> salida.write(c.code and 0xFF)
            }
            i++
        }
        return null
    }

    /** Los escapes de una cadena PDF. Cualquier otro carácter se copia tal cual. */
    internal fun escape(c: Char): Char = when (c) {
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'b' -> '\u0008'
        'f' -> '\u000C'
        else -> c
    }

    private fun indiceDe(datos: ByteArray, patron: ByteArray): Int {
        outer@ for (i in 0..datos.size - patron.size) {
            for (j in patron.indices) if (datos[i + j] != patron[j]) continue@outer
            return i
        }
        return -1
    }
}
