package com.tvremote.app.net

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The phone's identity towards the TV: an RSA key + self-signed certificate,
 * created once and kept in the app's private storage. The TV remembers this
 * certificate after pairing, so it must never change.
 */
object CertManager {

    class Identity(val key: PrivateKey, val cert: X509Certificate) {
        val publicKey: RSAPublicKey get() = cert.publicKey as RSAPublicKey
    }

    private const val KEY_FILE = "client_key.der"
    private const val CERT_FILE = "client_cert.der"

    @Volatile
    private var cached: Identity? = null

    /** May take a few seconds on the first call (RSA key generation): call off the main thread. */
    @Synchronized
    fun get(context: Context): Identity {
        cached?.let { return it }
        val dir = context.applicationContext.filesDir
        val keyFile = File(dir, KEY_FILE)
        val certFile = File(dir, CERT_FILE)
        val identity = load(keyFile, certFile) ?: create().also { save(it, keyFile, certFile) }
        cached = identity
        return identity
    }

    private fun load(keyFile: File, certFile: File): Identity? {
        if (!keyFile.exists() || !certFile.exists()) return null
        return try {
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
            Identity(key, cert)
        } catch (e: Exception) {
            null
        }
    }

    private fun save(id: Identity, keyFile: File, certFile: File) {
        writeAtomic(keyFile, id.key.encoded)
        writeAtomic(certFile, id.cert.encoded)
    }

    private fun writeAtomic(file: File, data: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(file)) {
            file.writeBytes(data)
            tmp.delete()
        }
    }

    private fun create(): Identity {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val kp = kpg.generateKeyPair()
        val der = SelfSignedCert.build(kp, "atvremote")
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        return Identity(kp.private, cert)
    }
}

/** Builds a minimal X.509 v3 self-signed certificate in DER, without extra libraries. */
internal object SelfSignedCert {
    private const val DAY = 24L * 60 * 60 * 1000

    // 1.2.840.113549.1.1.11 sha256WithRSAEncryption
    private val OID_SHA256_RSA = byteArrayOf(
        0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B
    )

    // 2.5.4.3 commonName
    private val OID_CN = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    fun build(kp: KeyPair, commonName: String): ByteArray {
        val algId = seq(OID_SHA256_RSA, byteArrayOf(0x05, 0x00))
        val name = seq(derSet(seq(OID_CN, tlv(0x0C, commonName.toByteArray(Charsets.UTF_8)))))
        val now = System.currentTimeMillis()
        val validity = seq(utcTime(now - DAY), utcTime(now + 20 * 365 * DAY))
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)

        val tbs = seq(
            tlv(0xA0, integer(BigInteger.valueOf(2))), // version v3
            integer(serial),
            algId,
            name,       // issuer
            validity,
            name,       // subject
            kp.public.encoded // SubjectPublicKeyInfo, already DER
        )
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(kp.private)
            update(tbs)
            sign()
        }
        return seq(tbs, algId, tlv(0x03, byteArrayOf(0) + sig))
    }

    private fun utcTime(ms: Long): ByteArray {
        val f = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return tlv(0x17, f.format(Date(ms)).toByteArray(Charsets.US_ASCII))
    }

    private fun integer(v: BigInteger) = tlv(0x02, v.toByteArray())
    private fun seq(vararg parts: ByteArray) = tlv(0x30, *parts)
    private fun derSet(vararg parts: ByteArray) = tlv(0x31, *parts)

    private fun tlv(tag: Int, vararg parts: ByteArray): ByteArray {
        val len = parts.sumOf { it.size }
        val out = ByteArrayOutputStream(len + 6)
        out.write(tag)
        when {
            len < 0x80 -> out.write(len)
            len < 0x100 -> { out.write(0x81); out.write(len) }
            len < 0x10000 -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            else -> { out.write(0x83); out.write(len shr 16); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}
