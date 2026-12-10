package com.example.p2p

import android.util.Base64
import com.example.crypto.CryptoManager
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs

data class PairingPayload(
    val pairCode: String,
    val deviceId: String,
    val username: String,
    val publicKeyBase64: String,
    val hostAddress: String,
    val port: Int,
    val timestamp: Long,
    val signature: String
)

/**
 * Encodes and verifies cryptographically signed PairingPayloads into:
 * 1) 5-digit pairing codes (with deterministic or rotatable generation)
 * 2) Base64Url QR URIs ("ourcall://pair?d=...") for instant mutual pairing
 */
object PairingCodec {

    const val PAIR_URI_PREFIX = "ourcall://pair?d="

    fun generateFiveDigitCode(seed: String = "${System.nanoTime()}"): String {
        val num = abs(seed.hashCode()) % 90000 + 10000
        return num.toString()
    }

    fun getLocalIpv4Address(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank()) return ip
                    }
                }
            }
            "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun encodeSignedPairUri(
        pairCode: String,
        deviceId: String,
        username: String,
        publicKeyBase64: String,
        privateKeyBase64: String,
        hostAddress: String,
        port: Int
    ): String {
        val ts = System.currentTimeMillis()
        val canonical = "$pairCode|$deviceId|$username|$hostAddress|$port|$ts"
        val sig = CryptoManager.signPayload(privateKeyBase64, canonical)
        val json = JSONObject().apply {
            put("c", pairCode)
            put("d", deviceId)
            put("u", username)
            put("k", publicKeyBase64)
            put("h", hostAddress)
            put("p", port)
            put("t", ts)
            put("s", sig)
        }.toString()
        val encoded = Base64.encodeToString(
            json.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$PAIR_URI_PREFIX$encoded"
    }

    fun decodeAndVerifyPairUri(raw: String): PairingPayload? {
        return try {
            val trimmed = raw.trim()
            if (!trimmed.startsWith(PAIR_URI_PREFIX)) return null
            val encoded = trimmed.removePrefix(PAIR_URI_PREFIX)
            val jsonStr = String(
                Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP),
                Charsets.UTF_8
            )
            val obj = JSONObject(jsonStr)
            val pairCode = obj.getString("c")
            val deviceId = obj.getString("d")
            val username = obj.getString("u")
            val publicKey = obj.getString("k")
            val host = obj.getString("h")
            val port = obj.getInt("p")
            val ts = obj.getLong("t")
            val sig = obj.getString("s")

            val canonical = "$pairCode|$deviceId|$username|$host|$port|$ts"
            if (!CryptoManager.verifySignature(publicKey, canonical, sig)) return null

            PairingPayload(
                pairCode = pairCode,
                deviceId = deviceId,
                username = username,
                publicKeyBase64 = publicKey,
                hostAddress = host,
                port = port,
                timestamp = ts,
                signature = sig
            )
        } catch (_: Exception) {
            null
        }
    }
}
