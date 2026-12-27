package dev.idev

import android.content.Context
import android.security.keystore.*
import android.util.Base64
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import org.json.JSONObject

fun ByteArray.b64() = Base64.encodeToString(this, Base64.NO_WRAP)

fun String.bytes64() = Base64.decode(this, Base64.DEFAULT)

class Vault(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("trust", 0)
    private val alias = "phone-key"
    private val key by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey(alias, null) as? SecretKey
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes("GCM")
                        .setEncryptionPaddings("NoPadding")
                        .build()
                )
                generateKey()
            }
    }

    fun devices() =
        prefs.all.keys
            .filter { it.startsWith("name.") }
            .associate { it.drop(5) to prefs.getString(it, "iPhone").orEmpty() }

    fun forget(uid: String) {
        prefs.edit().remove(uid).remove("name.$uid").apply()
    }

    fun name(uid: String, name: String) {
        prefs.edit().putString("name.$uid", name).apply()
    }

    fun save(uid: String, record: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(uid.toByteArray())
        val payload = cipher.iv + cipher.doFinal(record.bytes64())
        check(prefs.edit().putString(uid, payload.b64()).commit())
    }

    fun load(uid: String): String? {
        val payload = prefs.getString(uid, null)?.bytes64() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, payload, 0, 12))
        cipher.updateAAD(uid.toByteArray())
        return cipher.doFinal(payload, 12, payload.size - 12).b64()
    }
}

internal class LinkCallFailure(
    message: String,
    val retryableTransport: Boolean,
    val diagnostic: ConnectionDiagnostic? = null,
) : IllegalStateException(message)

private fun JSONObject.toConnectionDiagnostic(): ConnectionDiagnostic {
    fun field(key: String) = optString(key).takeIf { it.isNotBlank() && it != "null" }
    return ConnectionDiagnostic(
        stage = optString("stage", "request"), outcome = optString("outcome", "protocol-error"),
        endpoint = field("endpoint"), localEndpoint = field("localEndpoint"),
        heartbeat = optString("heartbeat", "not-checked"), elapsedMs = optLong("elapsedMs"),
    )
}

class Link(
    val mux: PortSource? = null, val address: String = "",
    val usbId: Int? = null, val usbSerial: String? = null,
) {
    companion object {
        init {
            System.loadLibrary("iphone")
        }
    }

    val id = UUID.randomUUID().toString()
    var uid = ""
    private var record = ""
    @Volatile var lastConnectionDiagnostic: ConnectionDiagnostic? = null
        private set
    @Volatile var lastDeveloperDiagnostic: ConnectionDiagnostic? = null
        private set

    external fun nextFrame(owner: String): ByteArray?

    private external fun execute(input: String): String

    fun open(port: Int) = runCatching { mux?.open(port) ?: -1 }.getOrDefault(-1)

    suspend fun call(cmd: String, arg: String = "", data: String = ""): Any =
        withContext(Dispatchers.IO) {
            val req =
                JSONObject()
                    .put("cmd", cmd)
                    .put("arg", arg)
                    .put("data", data)
                    .put("uid", uid)
                    .put("id", id)
                    .put("address", address)
                    .put("record", record)
            val res = JSONObject(execute(req.toString()))
            val diagnostic = res.optJSONObject("diagnostic")?.toConnectionDiagnostic()
            if (cmd in setOf("info", "trustedInfo", "identify")) lastConnectionDiagnostic = diagnostic
            if (cmd == "services") lastDeveloperDiagnostic = diagnostic
            if (res.has("error")) {
                // Connection and setup errors are classified without showing arbitrary
                // device-provided protocol messages (which may contain private data).
                val message = if (cmd in setOf("info", "trustedInfo", "identify", "services", "wireless"))
                    diagnostic?.brief ?: "Connection or service setup failed"
                else res.getString("error").take(260)
                throw LinkCallFailure(message, res.optBoolean("retryableTransport"), diagnostic)
            }
            res.get("result")
        }

    suspend fun identify() {
        uid = (call("identify") as JSONObject).getString("uid")
        check(uid.isNotBlank())
    }

    suspend fun authenticate(vault: Vault): JSONObject {
        record =
            withContext(Dispatchers.IO) { vault.load(uid) }
                ?: run {
                    check(mux != null) { "Pair over USB first" }
                    android.util.Log.i("iDevTools", "Requesting trust")
                    val newRecord = (call("pair") as JSONObject).getString("record")
                    android.util.Log.i("iDevTools", "Pair confirmed")
                    withContext(Dispatchers.IO) { vault.save(uid, newRecord) }
                    newRecord
                }
        return call("info") as JSONObject
    }

    /** The retry path never calls pair or changes the existing trust record. */
    suspend fun authenticateExisting(vault: Vault, expectedUid: String): JSONObject {
        check(mux != null && address.isEmpty()) { "Automatic reconnect requires the same USB device." }
        uid = expectedUid
        record = withContext(Dispatchers.IO) { vault.load(expectedUid) }
            ?: error("No saved pairing. Connect over USB.")
        // Native lockdown compares UniqueDeviceID against expectedUid and starts a paired session.
        return call("trustedInfo") as JSONObject
    }

    fun close() {
        mux?.close()
        record = ""
    }
}

suspend fun prepareImage(ctx: Context, progress: (String) -> Unit): String =
    withContext(Dispatchers.IO) {
        val dir = File(ctx.filesDir, "developer").apply { mkdirs() }
        val base =
            "https://raw.githubusercontent.com/doronz88/DeveloperDiskImage/main/PersonalizedImages/Xcode_iOS_DDI_Cryptex"
        for (name in
            listOf(
                "Image.dmg",
                "Image.dmg.trustcache",
                "Image.dmg.cryptex_info",
                "Image.dmg.root_hash",
                "BuildManifest.plist",
            )) {
            val file = File(dir, name)
            if (file.length() > 0) continue
            progress("Downloading $name")
            val tmp = File(dir, "$name.part")
            val conn =
                URL("$base/$name").openConnection().apply {
                    connectTimeout = 15000
                    readTimeout = 45000
                }
            val count =
                conn.getInputStream().use { src -> tmp.outputStream().use { src.copyTo(it) } }
            check(
                count > 0 &&
                    (conn.contentLengthLong < 0 || conn.contentLengthLong == count) &&
                    tmp.renameTo(file)
            ) {
                "Incomplete download. Retry online."
            }
        }
        dir.absolutePath
    }
