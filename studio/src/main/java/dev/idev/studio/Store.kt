package dev.idev.studio

import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.io.*
import java.util.zip.ZipFile
import kotlinx.coroutines.*
import org.json.JSONObject

data class StoreItem(val id: Long, val name: String, val bundle: String, val version: String, val free:Boolean=false)

class StoreSession(private val app: Studio) {
    private val dir = File(app.cacheDir, "store-transfer")
    val ipa = File(dir, "download.ipa")
    private val home = File(app.cacheDir, "store-runtime")
    @Volatile private var child: Process? = null
    private var input: BufferedReader? = null
    private var output: BufferedWriter? = null
    var account by mutableStateOf("")
    var authenticated by mutableStateOf(false)
    var needsCode by mutableStateOf(false)
    var results by mutableStateOf(emptyList<StoreItem>())
    var pending by mutableStateOf<StoreItem?>(null)
    var more by mutableIntStateOf(0)
    var working by mutableStateOf(false)

    init {
        dir.deleteRecursively()
    }

    private fun start() {
        dir.mkdirs()
        home.mkdirs()
        val prefs = app.getSharedPreferences("store-device", 0)
        val id =
            prefs.getString("id", null)
                ?: ("02:" +
                        java.security.SecureRandom().generateSeed(5).joinToString(":") {
                            "%02x".format(it)
                        })
                    .also { prefs.edit().putString("id", it).apply() }
        val libs = app.applicationInfo.nativeLibraryDir
        val process =
            ProcessBuilder("$libs/libipastore.so")
                .directory(dir)
                .redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
                .apply {
                    environment()
                        .putAll(
                            mapOf(
                                "HOME" to home.path,
                                "TMPDIR" to dir.path,
                                "LD_LIBRARY_PATH" to libs,
                                "STORE_ID" to id,
                            )
                        )
                }
                .start()
        child = process
        input = process.inputStream.bufferedReader()
        output = process.outputStream.bufferedWriter()
    }

    fun close() {
        child?.destroyForcibly()
        child = null
        account = ""
        authenticated = false
        needsCode = false
        more = 0
        results = emptyList()
        pending = null
        dir.deleteRecursively()
    }

    fun request(data: JSONObject): JSONObject {
        if (child?.isAlive != true) {
            if (authenticated) {
                close()
                error("Session ended. Sign in again.")
            }
            start()
        }
        val response =
            try {
                output!!.apply {
                    write(data.toString())
                    newLine()
                    flush()
                }
                JSONObject(input!!.readLine() ?: throw EOFException())
            } catch (e: Exception) {
                close()
                error("App Store session ended. Retry sign-in.")
            }
        when (response.getString("status")) {
            "ok" -> return response
            "code" -> {
                needsCode = true
                error("Enter the six-digit Apple verification code.")
            }
            "credentials" -> error("Apple rejected the sign-in. Check your account and password.")
            "terms" -> error("Review Apple's current terms in the App Store, then retry.")
            "subscription" -> error("This app requires a subscription.")
            "license" -> error("Get this app with your account on the App Store first.")
            "expired" -> {
                close()
                error("Session expired. Sign in again.")
            }
            "missing" -> error("App unavailable in this storefront.")
            else ->
                error(
                    "App Store request failed. Check connectivity, available storage and account access."
                )
        }
    }

    fun run(label: String, action: () -> String) {
        app.runJob(label) {
            working = true
            try {
                action()
            } finally {
                working = false
            }
        }
    }

    fun search(term: String, page: Int = 1) {
        run("Looking up apps…") {
            val response =
                request(JSONObject().put("op", "search").put("term", term).put("page", page))
            val list = response.optJSONArray("apps")
            results =
                (if (page == 1) emptyList() else results) +
                    List(list?.length() ?: 0) { i ->
                        val row = list!!.getJSONObject(i)
                        StoreItem(
                            row.getLong("trackId"),
                            row.optString("trackName"),
                            row.optString("bundleId"),
                            row.optString("version"),
                            row.optBoolean("explicitFree"),
                        )
                    }
            more = if (term.isEmpty() && results.size < response.optInt("total")) page + 1 else 0
            if (results.isEmpty()) "No matching apps" else "${results.size} apps"
        }
    }

    fun saveTo(uri: android.net.Uri) {
        check(ipa.isFile && pending != null) { "Download again to save this IPA." }
        (app.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open destination")).use {
            out ->
            ipa.inputStream().use { it.copyTo(out, 262144) }
        }
        pending = null
        ipa.delete()
    }

    fun download(item: StoreItem) {
        run("Preparing download…") {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            try {
                runBlocking {
                    val progress =
                        launch(Dispatchers.IO) {
                            while (isActive) {
                                delay(1000)
                                val size = dir.listFiles()?.maxOfOrNull { it.length() } ?: 0L
                                if (size > 0)
                                    app.status = "Downloading ${item.name} · ${size/1048576} MiB"
                            }
                        }
                    try {
                        request(JSONObject().put("op", "download").put("id", item.id))
                    } finally {
                        progress.cancel()
                    }
                }
                ZipFile(ipa).use { zip ->
                    check(
                        zip.entries().asSequence().any {
                            it.name.matches(Regex("Payload/[^/]+[.]app/Info[.]plist"))
                        }
                    ) {
                        "Invalid iPhone package"
                    }
                }
                pending = item
                "Download complete · Choose Save IPA"
            } finally {
                if (pending == null) dir.listFiles()?.forEach { it.deleteRecursively() }
            }
        }
    }
}

@Composable
fun Editor.StorePanel(s: Studio) {
    val store = s.store
    val form = remember { AppleLogin(s.accounts, store.account) }
    var code by remember { mutableStateOf("") }
    var term by remember { mutableStateOf("") }
    val enabled = !s.busy
    val save =
        rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
            if (uri != null && store.pending != null)
                s.runJob("Saving IPA…") {
                    store.saveTo(uri)
                    "IPA saved to Files"
                }
        }
    DisposableEffect(Unit) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Download encrypted IPAs", style = MaterialTheme.typography.headlineSmall)
        if (store.working) TextButton({ store.close() }) { Text("Cancel and end session") }
        if (!store.authenticated) {
            Text(
                "Sign in with the Apple Account that owns your apps. Downloads keep Apple’s protection. This session is separate from signing. First sign-in may require a large runtime download."
            )
            if (store.needsCode) {
                Text("Verifying ${store.account}")
                val reenter = remember(store.account) { form.selected == null && form.password.isEmpty() }
                if (reenter) OutlinedTextField(
                    form.password,
                    { form.password = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = enabled,
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                )
            } else AccountFields(s, form, enabled)
            if (store.needsCode)
                OutlinedTextField(
                    code,
                    { code = it.filter(Char::isDigit).take(6) },
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                    singleLine = true,
                    label = { Text("Verification code") },
                )
            Button(
                {
                    val user = form.user
                    val savePassword = form.save
                    val verification = code
                    code = ""
                    store.run("Signing in as $user…") {
                        if (!store.needsCode) store.close()
                        check(!store.needsCode || store.account == user) {
                            "Start over to switch accounts."
                        }
                        store.account = user
                        val secret = form.secret()
                        store.request(
                            JSONObject()
                                .put("op", "login")
                                .put("email", user)
                                .put("password", secret)
                                .put("code", verification)
                        )
                        store.authenticated = true
                        store.needsCode = false
                        form.complete(user, secret, savePassword)
                        "Signed in to App Store"
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = enabled && form.ready && (!store.needsCode || code.length == 6),
            ) {
                Text(
                    if (store.needsCode) "Verify"
                    else if (form.selected != null) "Sign in with saved account" else "Sign in"
                )
            }
            if (store.needsCode)
                TextButton(
                    {
                        store.close()
                        code = ""
                        form.choose(null)
                        s.status = ""
                    },
                    enabled = enabled,
                ) {
                    Text("Start over")
                }
        } else {
            Text("Signed in as ${store.account}", style = MaterialTheme.typography.titleMedium)
            if (store.pending == null)
                TextButton(
                    {
                        store.close()
                        form.choose(null)
                        term = ""
                        s.status = ""
                    },
                    enabled = enabled,
                ) {
                    Text("Switch account")
                }
            TextButton(
                {
                    store.close()
                    s.status = ""
                },
                enabled = enabled,
            ) {
                Text("End App Store session")
            }
            Text(
                "Downloads retain Apple’s protection and account information. Keep these files private."
            )
            val item = store.pending
            if (item != null) {
                Text(item.name, style = MaterialTheme.typography.titleLarge)
                Button(
                    { save.launch("${item.bundle}-${item.version}.ipa") },
                    Modifier.fillMaxWidth(),
                    enabled = enabled,
                ) {
                    Text("Save IPA to Files")
                }
                TextButton(
                    {
                        store.ipa.delete()
                        store.pending = null
                        s.status = ""
                    },
                    enabled = enabled,
                ) {
                    Text("Discard download")
                }
            } else {
                OutlinedTextField(
                    term,
                    { term = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("App name") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ store.search(term.trim()) }, enabled = enabled && term.isNotBlank()) {
                        Text("Search")
                    }
                    OutlinedButton({ store.search("") }, enabled = enabled) { Text("My apps") }
                }
                Text("Downloading a free app adds it to this Apple Account if needed. Paid apps require an existing license.", style=MaterialTheme.typography.bodySmall)
                for (result in store.results) {
                    HorizontalDivider()
                    Text(result.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${result.bundle}  ·  ${result.version}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton({ store.download(result) }, enabled = enabled) {
                        Text(if(result.free) "Get free IPA" else "Download IPA")
                    }
                }
                if (store.more > 0)
                    TextButton({ store.search("", store.more) }, enabled = enabled) {
                        Text("Load more apps")
                    }
            }
        }
    }
}
