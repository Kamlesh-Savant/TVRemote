package com.tvremote.app.remote

import android.os.Build
import com.tvremote.app.Bg
import com.tvremote.app.net.Framing
import com.tvremote.app.net.HandshakeFailedException
import com.tvremote.app.net.ProtoMessage
import com.tvremote.app.net.ProtoWriter
import com.tvremote.app.net.Tls
import java.io.BufferedInputStream
import java.io.IOException
import java.util.concurrent.Executors
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * The remote-control channel (port 6466). One reader thread answers the TV's
 * handshake and pings; one writer thread sends commands in order.
 * Listener callbacks arrive on the main thread and stop after [close].
 *
 * RemoteMessage fields used: 1 configure, 2 set_active, 3 error, 8 ping_request,
 * 9 ping_response, 10 key_inject, 20 ime_key_inject, 21 ime_batch_edit,
 * 22 ime_show_request, 40 remote_start, 50 set_volume_level, 90 app_link_launch.
 */
class RemoteClient(
    private val host: String,
    private val factory: SSLSocketFactory,
    private val listener: Listener,
) {
    interface Listener {
        fun onConnected()
        fun onDisconnected(needsPairing: Boolean, error: String?)
        fun onVolume(level: Int, max: Int, muted: Boolean) {}
    }

    private val writer = Executors.newSingleThreadExecutor()

    @Volatile private var socket: SSLSocket? = null
    @Volatile private var closed = false
    @Volatile private var ready = false
    @Volatile private var imeCounter = 0
    @Volatile private var fieldCounter = 0

    /** True once the TV has told us about an on-screen text field. */
    @Volatile var textFieldSeen = false
        private set

    val isReady: Boolean get() = ready && !closed

    fun connect() {
        Thread({ readLoop() }, "tv-remote-reader").start()
    }

    fun close() {
        closed = true
        ready = false
        writer.shutdownNow()
        Tls.closeInBackground(socket)
        socket = null
    }

    fun sendKey(keyCode: Int) = sendIfReady {
        message(10) {
            varint(1, keyCode)
            varint(2, DIRECTION_SHORT)
        }
    }

    /** Replaces the text of the focused text field on the TV. */
    fun sendText(text: String) = sendIfReady {
        val cursor = text.length - 1
        message(21) {
            varint(1, imeCounter)
            varint(2, fieldCounter)
            message(3) {
                varint(1, 1) // insert
                message(2) {
                    varint(1, cursor)
                    varint(2, cursor)
                    string(3, text)
                }
            }
        }
    }

    /** Opens an app on the TV by deep link, e.g. https://www.youtube.com or market://launch?id=pkg */
    fun launchApp(link: String) = sendIfReady {
        message(90) { string(1, link) }
    }

    private fun readLoop() {
        var error: String? = null
        var needsPairing = false
        try {
            val s = Tls.connect(factory, host, PORT, READ_TIMEOUT_MS)
            socket = s
            if (closed) {
                Tls.closeInBackground(s)
                return
            }
            val input = BufferedInputStream(s.inputStream)
            while (!closed) {
                val frame = Framing.read(input) ?: break
                handle(ProtoMessage(frame))
            }
            // The TV hung up before accepting us: it does not know this phone.
            needsPairing = !ready
            error = "TV ne connection band kar diya"
        } catch (e: HandshakeFailedException) {
            needsPairing = true
            error = e.message
        } catch (e: IOException) {
            error = e.message ?: e.javaClass.simpleName
        } catch (e: RuntimeException) {
            error = e.message ?: e.javaClass.simpleName
        }
        if (!closed) {
            val pair = needsPairing
            val err = error
            close()
            Bg.ui { listener.onDisconnected(pair, err) }
        }
    }

    private fun handle(msg: ProtoMessage) {
        when {
            msg.has(1) -> send { // TV asks who we are
                message(1) {
                    varint(1, FEATURES)
                    message(2) {
                        string(1, Build.MODEL ?: "Phone")
                        string(2, Build.MANUFACTURER ?: "Android")
                        varint(3, 1)
                        string(4, "1")
                        string(5, "atvremote")
                        string(6, "1.0.0")
                    }
                }
            }
            msg.has(2) -> {
                send { message(2) { varint(1, FEATURES) } }
                if (!ready) {
                    ready = true
                    post { listener.onConnected() }
                }
            }
            msg.has(8) -> {
                val value = msg.message(8)?.int(1) ?: 0
                send { message(9) { varint(1, value) } }
            }
            msg.has(21) -> msg.message(21)?.let {
                imeCounter = it.int(1)
                fieldCounter = it.int(2)
                textFieldSeen = true
            }
            msg.has(22) -> msg.message(22)?.message(2)?.let {
                fieldCounter = it.int(1)
                textFieldSeen = true
            }
            msg.has(50) -> msg.message(50)?.let {
                val max = it.int(6)
                val level = it.int(7)
                val muted = it.bool(8)
                post { listener.onVolume(level, max, muted) }
            }
        }
    }

    private fun post(block: () -> Unit) = Bg.ui { if (!closed) block() }

    private fun sendIfReady(block: ProtoWriter.() -> Unit) {
        if (isReady) send(block)
    }

    private fun send(block: ProtoWriter.() -> Unit) {
        val body = ProtoWriter().apply(block).toByteArray()
        try {
            writer.execute {
                val s = socket ?: return@execute
                try {
                    Framing.write(s.outputStream, body)
                } catch (e: IOException) {
                    // The reader thread notices the broken connection and reports it.
                    Tls.closeInBackground(s)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Already closed.
        }
    }

    companion object {
        const val PORT = 6466
        private const val READ_TIMEOUT_MS = 30000 // the TV pings every ~5 s
        private const val DIRECTION_SHORT = 3

        // Feature bits we support: ping, key, ime, power, volume, app link.
        private const val FEATURES = 622
    }
}
