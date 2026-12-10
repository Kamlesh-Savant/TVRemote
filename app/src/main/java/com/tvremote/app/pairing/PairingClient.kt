package com.tvremote.app.pairing

import com.tvremote.app.net.Framing
import com.tvremote.app.net.ProtoMessage
import com.tvremote.app.net.ProtoWriter
import com.tvremote.app.net.Tls
import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pairing with an Android TV (port 6467). After [start] the TV shows a
 * 6-character hex code; the user types it and [finish] proves to the TV that
 * this phone saw it. Blocking: call both methods off the main thread.
 *
 * PairingMessage fields: 1 protocol_version, 2 status, 10 pairing_request,
 * 20 pairing_option, 30 pairing_configuration, 40 pairing_secret.
 */
class PairingClient(
    private val host: String,
    private val factory: SSLSocketFactory,
    private val clientKey: RSAPublicKey,
) : Closeable {

    enum class Result { OK, WRONG_CODE, FAILED }

    @Volatile
    private var socket: SSLSocket? = null
    private var serverKey: RSAPublicKey? = null

    fun start(clientName: String) {
        val s = Tls.connect(factory, host, PORT, READ_TIMEOUT_MS)
        socket = s
        serverKey = (s.session.peerCertificates[0] as X509Certificate).publicKey as RSAPublicKey

        // 1. Who we are
        exchange {
            message(10) {
                string(1, "atvremote")  // service_name
                string(2, clientName)   // client_name, shown on the TV
            }
        }
        // 2. We can type a 6-symbol hex code (encoding type 3 = HEX, role 1 = INPUT)
        exchange {
            message(20) {
                message(1) { varint(1, ENCODING_HEX); varint(2, CODE_LENGTH) }
                varint(3, ROLE_INPUT)
            }
        }
        // 3. Use that: the TV now shows the code on screen
        exchange {
            message(30) {
                message(1) { varint(1, ENCODING_HEX); varint(2, CODE_LENGTH) }
                varint(2, ROLE_INPUT)
            }
        }
    }

    /** WRONG_CODE means nothing was sent to the TV, so the user can simply try again. */
    fun finish(code: String): Result {
        val c = code.trim().uppercase()
        if (!c.matches(Regex("[0-9A-F]{6}"))) return Result.WRONG_CODE
        val server = serverKey ?: return Result.FAILED

        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(unsigned(clientKey.modulus))
        digest.update(unsigned(clientKey.publicExponent))
        digest.update(unsigned(server.modulus))
        digest.update(unsigned(server.publicExponent))
        digest.update(hex(c.substring(2)))
        val secret = digest.digest()

        // The first byte of the code is a checksum of the rest.
        if ((secret[0].toInt() and 0xFF) != c.substring(0, 2).toInt(16)) return Result.WRONG_CODE

        return try {
            val reply = exchange { message(40) { bytes(1, secret) } }
            if (reply != null) Result.OK else Result.FAILED
        } catch (e: IOException) {
            Result.FAILED
        }
    }

    override fun close() {
        Tls.closeInBackground(socket)
        socket = null
    }

    /** Sends one message and reads the reply; returns null if the TV answered with an error status. */
    private fun exchange(block: ProtoWriter.() -> Unit): ProtoMessage? {
        val s = socket ?: throw IOException("Not connected")
        val body = ProtoWriter().varint(1, PROTOCOL_VERSION).varint(2, STATUS_OK).apply(block).toByteArray()
        Framing.write(s.outputStream, body)
        val reply = Framing.read(s.inputStream) ?: throw IOException("TV closed the connection")
        val msg = ProtoMessage(reply)
        if (msg.int(2) != STATUS_OK) {
            if (msg.int(2) == STATUS_BAD_SECRET) return null
            throw IOException("TV refused pairing (status ${msg.int(2)})")
        }
        return msg
    }

    private fun unsigned(v: BigInteger): ByteArray {
        val b = v.toByteArray()
        return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
    }

    private fun hex(s: String): ByteArray = ByteArray(s.length / 2) { i ->
        s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }

    companion object {
        const val PORT = 6467
        private const val READ_TIMEOUT_MS = 15000
        private const val PROTOCOL_VERSION = 2
        private const val STATUS_OK = 200
        private const val STATUS_BAD_SECRET = 402
        private const val ENCODING_HEX = 3
        private const val CODE_LENGTH = 6
        private const val ROLE_INPUT = 1
    }
}
