package com.tvremote.app.net

import android.annotation.SuppressLint
import android.content.Context
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** TCP connected, but the TLS handshake failed: usually the TV does not know our certificate. */
class HandshakeFailedException(cause: Throwable) : IOException(cause.message, cause)

object Tls {
    private const val ALIAS = "client"
    private const val CONNECT_TIMEOUT_MS = 6000

    @Volatile
    private var cached: SSLSocketFactory? = null

    /** Loads (or creates) the client certificate: call off the main thread. */
    @Synchronized
    fun factory(context: Context): SSLSocketFactory {
        cached?.let { return it }
        val id = CertManager.get(context)

        // Always offer our certificate, whatever CA list the TV asks for.
        val keyManager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
            override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
            override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(id.cert)
            override fun getPrivateKey(alias: String?): PrivateKey = id.key
        }

        val ctx = SSLContext.getInstance("TLS")
        ctx.init(arrayOf(keyManager), arrayOf(AcceptTvCertificate), SecureRandom())
        return ctx.socketFactory.also { cached = it }
    }

    /** Opens a TLS connection. Throws [HandshakeFailedException] if TCP worked but TLS did not. */
    fun connect(factory: SSLSocketFactory, host: String, port: Int, readTimeoutMs: Int): SSLSocket {
        val socket = factory.createSocket() as SSLSocket
        try {
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            socket.tcpNoDelay = true
            socket.soTimeout = readTimeoutMs
        } catch (e: IOException) {
            closeQuietly(socket)
            throw e
        }
        try {
            socket.startHandshake()
        } catch (e: IOException) {
            closeQuietly(socket)
            throw HandshakeFailedException(e)
        }
        return socket
    }

    /** Closes on a background thread: closing a TLS socket sends data, which Android forbids on the main thread. */
    fun closeInBackground(socket: Socket?) {
        if (socket == null) return
        Thread({ closeQuietly(socket) }, "tls-close").start()
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    /**
     * Android TVs use a self-signed certificate, so there is no CA to check it against.
     * The connection only ever goes to a TV on the local WiFi.
     */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object AcceptTvCertificate : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }
}
