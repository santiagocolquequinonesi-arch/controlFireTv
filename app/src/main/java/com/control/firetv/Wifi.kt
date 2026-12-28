package com.control.firetv

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties as K
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

/* Protocolo Android TV Remote v2 (el que usa la app Google TV). */

private fun varint(n: Int): ByteArray {
    val o = ByteArrayOutputStream()
    var x = n
    while (x >= 128) { o.write((x and 127) or 128); x = x ushr 7 }
    o.write(x)
    return o.toByteArray()
}
private fun num(campo: Int, v: Int) = varint(campo shl 3) + varint(v)
private fun bloque(campo: Int, v: ByteArray) = varint((campo shl 3) or 2) + varint(v.size) + v
private fun texto(campo: Int, v: String) = bloque(campo, v.toByteArray())

private fun leerVarint(i: InputStream): Long {
    var r = 0L
    var s = 0
    while (true) {
        val b = i.read()
        if (b < 0) throw EOFException("La TV cerró la conexión")
        r = r or ((b and 127).toLong() shl s)
        if (b < 128) return r
        s += 7
    }
}

private fun campos(datos: ByteArray): Map<Int, Any> {
    val i = datos.inputStream()
    val m = HashMap<Int, Any>()
    while (i.available() > 0) {
        val t = leerVarint(i).toInt()
        when (t and 7) {
            0 -> m[t ushr 3] = leerVarint(i)
            2 -> m[t ushr 3] = ByteArray(leerVarint(i).toInt()).also { i.read(it) }
            1 -> i.skip(8)
            5 -> i.skip(4)
        }
    }
    return m
}

private class Canal(ip: String, puerto: Int) {
    private val socket: SSLSocket
    val certTv: X509Certificate
    val certPropio: X509Certificate

    init {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias("atv")) {
            val g = KeyPairGenerator.getInstance(K.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            g.initialize(KeyGenParameterSpec.Builder("atv",
                K.PURPOSE_SIGN or K.PURPOSE_VERIFY or K.PURPOSE_DECRYPT)
                .setKeySize(2048)
                .setCertificateSubject(X500Principal("CN=atvremote"))
                .setDigests(K.DIGEST_NONE, K.DIGEST_SHA256, K.DIGEST_SHA384, K.DIGEST_SHA512)
                .setSignaturePaddings(K.SIGNATURE_PADDING_RSA_PKCS1, K.SIGNATURE_PADDING_RSA_PSS)
                .setEncryptionPaddings(K.ENCRYPTION_PADDING_NONE, K.ENCRYPTION_PADDING_RSA_PKCS1)
                .build())
            g.generateKeyPair()
        }
        certPropio = ks.getCertificate("atv") as X509Certificate
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, null)
        // La TV usa un certificado propio: se comprueba con el código al emparejar.
        val confiar = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
            override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, arrayOf<TrustManager>(confiar), null)
        val plano = Socket()
        plano.connect(InetSocketAddress(ip, puerto), 5000)
        socket = ctx.socketFactory.createSocket(plano, ip, puerto, true) as SSLSocket
        socket.soTimeout = 20000
        socket.startHandshake()
        certTv = socket.session.peerCertificates[0] as X509Certificate
    }

    @Synchronized fun enviar(m: ByteArray) {
        socket.outputStream.write(varint(m.size) + m)
        socket.outputStream.flush()
    }

    fun recibir(): Map<Int, Any> {
        val datos = ByteArray(leerVarint(socket.inputStream).toInt())
        var n = 0
        while (n < datos.size) {
            val r = socket.inputStream.read(datos, n, datos.size - n)
            if (r < 0) throw EOFException("La TV cerró la conexión")
            n += r
        }
        return campos(datos)
    }

    fun cerrar() = socket.close()
}

fun huella(c: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString("") { "%02x".format(it) }

class Emparejamiento(ip: String) {
    private val canal = Canal(ip, 6467)

    private fun pedir(campo: Int, cuerpo: ByteArray, respuesta: Int) {
        canal.enviar(num(1, 2) + num(2, 200) + bloque(campo, cuerpo))
        val r = canal.recibir()
        check(r[2] == 200L && r.containsKey(respuesta)) { "La TV rechazó el emparejamiento" }
    }

    /** Al terminar, la TV muestra el código. */
    fun iniciar() {
        val hex = num(1, 3) + num(2, 6)
        pedir(10, texto(1, "atvremote") + texto(2, "Control TV"), 11)
        pedir(20, bloque(1, hex) + num(3, 1), 20)
        pedir(30, bloque(1, hex) + num(2, 1), 31)
    }

    /** Devuelve la huella del certificado de la TV. */
    fun terminar(codigo: String): String {
        require(codigo.matches(Regex("[0-9a-fA-F]{6}"))) { "El código tiene 6 caracteres (0-9, A-F)" }
        val h = MessageDigest.getInstance("SHA-256")
        fun agregar(n: BigInteger) {
            val b = n.toByteArray()
            h.update(if (b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b)
        }
        for (c in listOf(canal.certPropio, canal.certTv)) {
            val k = c.publicKey as RSAPublicKey
            agregar(k.modulus)
            agregar(k.publicExponent)
        }
        h.update(byteArrayOf(codigo.substring(2, 4).toInt(16).toByte(), codigo.substring(4).toInt(16).toByte()))
        val secreto = h.digest()
        check((secreto[0].toInt() and 255) == codigo.substring(0, 2).toInt(16)) { "Código incorrecto" }
        pedir(40, bloque(1, secreto), 41)
        canal.cerrar()
        return huella(canal.certTv)
    }
}

class ControlWifi(ip: String, esperada: String, alCerrar: (ControlWifi, String) -> Unit) {
    private val canal = Canal(ip, 6466)

    init {
        check(huella(canal.certTv) == esperada) { "La TV cambió: empareja de nuevo" }
        var listo = false
        var funciones = 1 or 2 or 32 or 64
        fun atender() {
            val m = canal.recibir()
            (m[1] as? ByteArray)?.let {
                funciones = funciones and ((campos(it)[1] as? Long)?.toInt() ?: 0)
                val info = num(3, 1) + texto(4, "1") + texto(5, "atvremote") + texto(6, "1.0.0")
                canal.enviar(bloque(1, num(1, funciones) + bloque(2, info)))
            }
            if (m.containsKey(2)) { canal.enviar(bloque(2, num(1, funciones))); listo = true }
            (m[8] as? ByteArray)?.let {
                canal.enviar(bloque(9, num(1, (campos(it)[1] as? Long)?.toInt() ?: 0)))
            }
        }
        while (!listo) atender()
        Thread {
            try { while (true) atender() } catch (e: Exception) { canal.cerrar(); alCerrar(this, e.message ?: e.javaClass.simpleName) }
        }.start()
    }

    fun tecla(codigo: Int) = canal.enviar(bloque(10, num(1, codigo) + num(2, 3)))
    fun cerrar() = canal.cerrar()
}
