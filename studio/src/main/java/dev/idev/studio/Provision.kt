package dev.idev.studio

import android.security.keystore.*
import android.util.Base64
import androidx.compose.runtime.*
import java.io.*
import java.security.KeyStore
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import org.json.*

// The subprocess only sees decrypted values over private pipes. Only local
// signing material and Anisette state survive the process, never the Apple password.
class AccountVault(app: Studio, private val alias: String = "studio-keys") {
    private val cache =
        app.getSharedPreferences(if (alias == "studio-keys") "developer-keys" else alias, 0)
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
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
    }

    fun store(id: String, value: String): Boolean {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        c.updateAAD(id.toByteArray())
        return cache
            .edit()
            .putString(
                id,
                Base64.encodeToString(c.iv + c.doFinal(value.toByteArray()), Base64.NO_WRAP),
            )
            .commit()
    }

    fun read(id: String): String? {
        val data = Base64.decode(cache.getString(id, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        c.updateAAD(id.toByteArray())
        return c.doFinal(data, 12, data.size - 12).decodeToString()
    }

    fun delete(id: String) = cache.edit().remove(id).commit()

    fun clear() = cache.edit().clear().commit()
}

class Question(
    val event: JSONObject,
    val answer: CompletableDeferred<String> = CompletableDeferred(),
)

class Provision(private val app: Studio) {
    var question by mutableStateOf<Question?>(null)
    var signingEmail by mutableStateOf("")
    var active by mutableStateOf(false)
    private val vault = AccountVault(app)
    @Volatile private var child: Process? = null

    private var revision by mutableIntStateOf(0)

    private fun cacheKey(bundle: String) =
        "automatic:" +
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(bundle.toByteArray())
                .joinToString("") { "%02x".format(it) }

    fun forget() {
        check(vault.clear())
        revision++
    }

    data class Saved(
        val team: String,
        val until: java.time.Instant,
        val devices: Set<String>,
        val email: String = "",
    ) {
        fun usable(device: String?) =
            until.isAfter(java.time.Instant.now()) &&
                (device.isNullOrEmpty() || devices.any { it.equals(device, true) })
    }

    private fun metadata(data: JSONObject): Saved {
        val xml =
            Base64.decode(data.getString("profile"), Base64.DEFAULT).toString(Charsets.ISO_8859_1)
        val expiry =
            Regex("""<key>ExpirationDate</key>\s*<date>([^<]+)</date>""")
                .find(xml)
                ?.groupValues
                ?.get(1) ?: error("Missing profile expiration date")
        val section =
            Regex("""<key>ProvisionedDevices</key>\s*<array>([\s\S]*?)</array>""")
                .find(xml)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        val devices =
            Regex("""<string>([^<]+)</string>""").findAll(section).map { it.groupValues[1] }.toSet()
        check(devices.isNotEmpty()) { "Apple returned a profile with no registered devices." }
        return Saved(
            data.getString("team"),
            java.time.Instant.parse(expiry),
            devices,
            data.optString("appleEmail"),
        )
    }

    @Composable
    fun saved(): Saved? {
        var saved by remember(app.bundle, revision) { mutableStateOf<Saved?>(null) }
        LaunchedEffect(app.bundle, revision) {
            val key = cacheKey(app.bundle)
            saved =
                withContext(Dispatchers.IO) {
                    runCatching { vault.read(key)?.let { metadata(JSONObject(it)) } }.getOrNull()
                }
        }
        return saved
    }

    fun useSaved(device: String?): String {
        val value = vault.read(cacheKey(app.bundle)) ?: error("Sign in again to get a new profile.")
        return applyIdentity(JSONObject(value), device, false)
    }

    fun applyIdentity(data: JSONObject, device: String?, save: Boolean): String {
        val info = metadata(data)
        check(info.usable(device)) {
            "The profile expired or does not include this iPhone. Refresh with Apple."
        }
        val bytes = Base64.decode(data.getString("p12"), Base64.DEFAULT)
        try {
            if (app.unsigned.isFile) {
                app.status = "Signing with your development identity…"
                app.sign(
                    bytes.inputStream(),
                    Base64.decode(data.getString("profile"), Base64.DEFAULT).inputStream(),
                    data.getString("passphrase"),
                )
            }
            if (save) {
                check(vault.store(cacheKey(app.bundle), data.toString())) {
                    "Could not save the signing identity."
                }
                revision++
            }
        } finally {
            bytes.fill(0)
        }
        return if (app.unsigned.isFile) "Signed · Ready for installation"
        else "Signing ready · Build your project in Source"
    }

    fun cancel() {
        child?.destroyForcibly()
        question?.answer?.complete("null")
    }

    suspend fun sign(email: String, password: String, device: String): String {
        val passphrase = UUID.randomUUID().toString()
        val p =
            ProcessBuilder(app.applicationInfo.nativeLibraryDir + "/libprovision.so")
                .directory(app.cacheDir)
                .redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
                .start()
        child = p
        active = true
        var stage = "Signing in to Apple"
        app.log = ""
        val sender = p.outputStream.bufferedWriter()
        fun reply(line: String) {
            sender.write(line)
            sender.newLine()
            sender.flush()
        }
        try {
            reply(
                JSONObject()
                    .put("email", email)
                    .put("password", password)
                    .put("device", device)
                    .put("bundle", app.bundle)
                    .put("passphrase", passphrase)
                    .toString()
            )
            val incoming = p.inputStream.bufferedReader()
            while (true) {
                val line = incoming.readLine() ?: error("Stopped during: $stage")
                val msg = JSONObject(line)
                val id = msg.optString("key")
                when (msg.getString("event")) {
                    "stage" -> {
                        stage = msg.getString("text")
                        app.status = stage + "…"
                    }
                    "store" -> reply(vault.store(id, msg.getString("value")).toString())
                    "read" -> reply(vault.read(id)?.let { JSONObject.quote(it) } ?: "null")
                    "delete" -> reply(vault.delete(id).toString())
                    "verify",
                    "team" -> {
                        val prompt = Question(msg)
                        question = prompt
                        val response = withTimeoutOrNull(300000) { prompt.answer.await() }
                        question = null
                        if (response == null || response == "null") error("Sign-in cancelled")
                        reply(response)
                    }
                    "failure" -> {
                        val why =
                            when {
                                "certificate" in stage ->
                                    "Check your certificate limit. No certificates were revoked."
                                "bundle" in stage -> "Try a unique bundle ID and check team limits."
                                "teams" in stage ->
                                    "Check Apple developer enrollment and pending agreements."
                                "Signing in" in stage ->
                                    "Check your Apple Account, verification code and network."
                                else -> "Check your Apple Developer account and connection."
                            }
                        val code = if (msg.isNull("code")) "" else " (Apple ${msg.optLong("code")})"
                        error("$stage failed$code. $why")
                    }
                    "noDevices" ->
                        error(
                            "No devices are registered for this team. Connect a paired iPhone and retry signing to register it."
                        )
                    "identity" ->
                        return applyIdentity(
                            msg.put("passphrase", passphrase).put("appleEmail", email),
                            device,
                            true,
                        )
                    else -> error("Unexpected provisioning response")
                }
            }
        } finally {
            question = null
            active = false
            child = null
            p.destroyForcibly()
            runCatching { sender.close() }
        }
    }
}
