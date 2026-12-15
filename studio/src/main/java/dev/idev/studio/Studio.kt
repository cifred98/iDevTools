package dev.idev.studio

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.compose.runtime.*
import java.io.*
import java.util.zip.*
import kotlinx.coroutines.*

interface StudioHost {
    val studio: Studio
    val studioDevice: kotlinx.coroutines.flow.Flow<String?>
}

class Studio(context: Context) : ContextWrapper(context.applicationContext) {
    val store by lazy { StoreSession(this) }
    val accounts by lazy { AppleAccounts(this) }
    val provision by lazy { Provision(this) }
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val sdk
        get() = File(filesDir, "sdk")

    val output
        get() = File(filesDir, if (github) "exports/github" else "exports")

    val signed
        get() = File(output, "Pocket.ipa")

    val unsigned
        get() = File(output, "Pocket-unsigned.ipa")

    private val local by lazy { getSharedPreferences("project", MODE_PRIVATE) }
    private val remote by lazy { getSharedPreferences("github", MODE_PRIVATE) }
    private val prefs
        get() = if (github) remote else local

    var github by mutableStateOf(false)
        private set

    var repo by mutableStateOf("")
        private set

    var paths by mutableStateOf(listOf("Hello.swift"))
        private set

    var path by mutableStateOf("Hello.swift")
        private set

    val title
        get() =
            if (github)
                repo
                    .substringAfter('/')
                    .removePrefix("swiftui-")
                    .replaceFirstChar { it.uppercase() }
                    .take(30)
            else "Pocket"

    val revision
        get() = remote.getString("revision", "")!!

    private fun keyFor(name: String) =
        if (!github && name == "Hello.swift") "source" else "source/$name"

    private val sourceKey
        get() = keyFor(path)

    private fun sourceText(name: String) =
        prefs.getString(keyFor(name), null)
            ?: if (!github && name == "Hello.swift")
                assets.open("Hello.swift").bufferedReader().use { it.readText() }
            else error("Missing source file $name")

    var additions by mutableStateOf(setOf<String>())
        private set

    private val resourcesDir
        get() = File(filesDir, if (github) "imports/remote" else "imports/local")

    private fun resource(name: String) =
        File(resourcesDir, prefs.getString("resource/$name", null) ?: error("Missing $name"))

    fun addFiles(folder: String, files: List<Uri>) {
        require(files.isNotEmpty())
        val prefix = folder.trim().trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val used = (paths + additions).map { it.lowercase() }.toMutableSet()
        val sources = paths.toMutableList()
        val added = additions.toMutableSet()
        val staged = mutableListOf<File>()
        val editor = prefs.edit()
        try {
            for (uri in files) {
                val column = android.provider.OpenableColumns.DISPLAY_NAME
                val name =
                    contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: error("The selected file has no name")
                val dest = prefix + name
                validateProjectPath(dest, name)
                val lower = dest.lowercase()
                require(
                    used.none {
                        it == lower || it.startsWith("$lower/") || lower.startsWith("$it/")
                    }
                ) {
                    "$dest already exists or conflicts with another file"
                }
                used += lower
                read(uri).use { input ->
                    if (name.isCode()) {
                        require(sources.size < 128) {
                            "A project can contain up to 128 source files"
                        }
                        require(
                            name.codeExtension() != "swift" ||
                                sources.none { it.substringAfterLast('/').equals(name, true) }
                        ) {
                            "Swift filenames must be unique"
                        }
                        val bytes = input.readNBytes(2000001)
                        require(bytes.size <= 2000000 && 0.toByte() !in bytes) {
                            "Choose a source text file up to 2 MB"
                        }
                        editor.putString(
                            keyFor(dest),
                            bytes.decodeToString(throwOnInvalidSequence = true),
                        )
                        sources += dest
                    } else {
                        resourcesDir.mkdirs()
                        val file = File.createTempFile("asset", ".data", resourcesDir)
                        staged += file
                        file.outputStream().use { input.copyTo(it, 262144) }
                        editor.putString("resource/$dest", file.name)
                    }
                }
                added += dest
            }
            val first = sources.getOrNull(paths.size)
            if (first != null) editor.putString("active", first)
            check(
                editor
                    .putString("paths", sources.joinToString("\n"))
                    .putStringSet("added", added)
                    .commit()
            )
        } catch (e: Exception) {
            staged.forEach { it.delete() }
            throw e
        }
        invalidateBuild()
        switchProject(github)
    }

    fun removeAddition(name: String) {
        require(name in additions)
        val file = if (name in paths) null else resource(name)
        val remaining = paths - name
        val editor =
            prefs
                .edit()
                .remove(keyFor(name))
                .remove("resource/$name")
                .putString("paths", remaining.joinToString("\n"))
                .putStringSet("added", additions - name)
        if (path == name) editor.putString("active", remaining.first())
        check(editor.commit())
        file?.delete()
        invalidateBuild()
        switchProject(github)
    }

    fun importProject(project: SwiftProject) {
        val id = if (repo == project.repo) remote.getString("id", null) else null
        val editor =
            remote
                .edit()
                .clear()
                .putString("repo", project.repo)
                .putString("revision", project.revision)
                .putString("license", project.license)
                .putStringSet("icons", project.icons.keys.toSet())
                .putString(
                    "id",
                    id ?: "dev.idev.app" + java.util.UUID.randomUUID().toString().take(12),
                )
                .putString("paths", project.sources.keys.joinToString("\n"))
        for ((name, bytes) in project.icons) editor.putString(
            "icon/$name",
            android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
        )
        for ((name, text) in project.sources) editor.putString("source/$name", text)
        File(filesDir, "exports/github").deleteRecursively()
        check(editor.commit()) { "Could not save project" }
        File(filesDir, "imports/remote").deleteRecursively()
        switchProject(true)
    }

    fun selectFile(name: String) {
        require(name in paths)
        path = name
        source = sourceText(name)
        prefs.edit().putString("active", name).apply()
    }

    var frameworkNames by mutableStateOf("")
        private set

    fun updateFrameworks(value: String) {
        frameworkNames = value
        prefs.edit().putString("frameworks", value).apply()
        invalidateBuild()
    }

    var sdkVersion by mutableStateOf("")
    var ready by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var status by mutableStateOf("")
    var error by mutableStateOf(false)
    var log by mutableStateOf("")
    var source by mutableStateOf("")
    var bundle by mutableStateOf("")
    var artifact by mutableStateOf<File?>(null)
    var identity by mutableStateOf<Uri?>(null)
    var profile by mutableStateOf<Uri?>(null)

    init {
        File(cacheDir, "signing").deleteRecursively()
        if (!sdk.exists()) File(filesDir, "previous").renameTo(sdk)
        ready = File(sdk, "ready").isFile
        if (ready) sdkVersion = File(sdk, "ready").readText()
        switchProject(local.getBoolean("github", false))
    }

    fun switchProject(useGitHub: Boolean) {
        repo = remote.getString("repo", "")!!
        github = useGitHub && repo.isNotEmpty()
        local.edit().putBoolean("github", github).apply()
        frameworkNames = prefs.getString("frameworks", "")!!
        paths = prefs.getString("paths", "Hello.swift")!!.split('\n')
        path = prefs.getString("active", paths.first())!!
        status = ""
        log = ""
        error = false
        additions = prefs.getStringSet("added", emptySet()).orEmpty().toSet()
        source = sourceText(path)
        bundle = prefs.getString("id", "dev.idev.Pocket")!!
        artifact = listOf(signed, unsigned).firstOrNull { it.isFile }
    }

    fun edit(text: String, id: String) {
        source = text
        bundle = id
        prefs.edit().putString(sourceKey, text).putString("id", id).apply()
        invalidateBuild()
    }

    private fun invalidateBuild() {
        if (artifact != null) {
            signed.delete()
            unsigned.delete()
            artifact = null
        }
        status = ""
        log = ""
        error = false
    }

    fun runJob(label: String, action: suspend () -> String) {
        if (busy) return
        busy = true
        status = label
        error = false
        log = ""
        worker.launch {
            try {
                status = withContext(Dispatchers.IO) { action() }
            } catch (e: Exception) {
                error = true
                status = e.message ?: "Operation failed"
            } finally {
                busy = false
            }
        }
    }

    fun read(uri: Uri) = contentResolver.openInputStream(uri) ?: error("Cannot open selected file")

    fun exportIpa(signedCopy: Boolean, out: OutputStream) {
        val file = if (signedCopy) signed else unsigned
        check(file.isFile) { "Build this IPA before exporting it." }
        file.inputStream().use { it.copyTo(out, 262144) }
    }

    fun save(uri: Uri, write: (OutputStream) -> Unit) {
        runJob("Exporting…") {
            (contentResolver.openOutputStream(uri, "wt") ?: error("Cannot create document")).use(
                write
            )
            "Saved to Files"
        }
    }

    private fun tool(dir: File, name: String, vararg args: String): ProcessBuilder {
        val libs = applicationInfo.nativeLibraryDir
        val b =
            ProcessBuilder(listOf("$libs/lib$name.so") + args)
                .directory(dir)
                .redirectErrorStream(true)
        b.environment().apply {
            put("LD_LIBRARY_PATH", libs)
            put("HOME", dir.path)
            put("TMPDIR", dir.path)
            if (name == "swift-frontend" || name == "lld" || name == "clang")
                put("LD_PRELOAD", "libxml2_16.so libz_1.so libzstd_1.so")
        }
        return b
    }

    private fun deleteTree(dir: File) {
        if (!dir.exists()) return
        java.nio.file.Files.walk(dir.toPath()).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach {
                java.nio.file.Files.deleteIfExists(it)
            }
        }
    }

    private fun copyAssets(name: String, dir: File) {
        dir.mkdirs()
        for (f in assets.list(name).orEmpty()) {
            val child = "$name/$f"
            if (!assets.list(child).isNullOrEmpty()) copyAssets(child, File(dir, f))
            else
                assets.open(child).use { src -> File(dir, f).outputStream().use { src.copyTo(it) } }
        }
    }

    suspend fun extract(input: InputStream, release: Release? = null) = coroutineScope {
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        val verified = java.security.DigestInputStream(input, digest)
        val next = File(filesDir, "staging")
        val previous = File(filesDir, "previous")
        deleteTree(next)
        check(next.mkdirs())
        try {
            val process = tool(next, "unpack").start()
            try {
                val feed =
                    async(Dispatchers.IO) {
                        runCatching { process.outputStream.use { verified.copyTo(it, 262144) } }
                    }
                var detail = ""
                process.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        val mb = line.toLongOrNull()
                        if (mb != null) status = "Reading Xcode · $mb MiB unpacked"
                        else detail = line.take(240)
                    }
                }
                val result = process.waitFor()
                val sent = feed.await()
                check(result == 0) {
                    detail.ifEmpty { "Could not extract SDK. Check archive and storage." }
                }
                sent.getOrThrow()
            } finally {
                process.destroy()
            }
            for (name in listOf("shims", "apinotes")) copyAssets(
                name,
                File(next, "lib/swift/$name"),
            )
            val settings =
                org.json.JSONObject(File(next, "iPhoneOS.sdk/SDKSettings.json").readText())
            val version = settings.getString("Version")
            require(version.matches(Regex("[0-9]+([.][0-9]+){1,2}"))) { "Invalid iOS SDK version" }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val target =
                release?.takeIf { it.sdk == version && it.checksum.length == 40 } ?: testedRelease
            if (target.sdk == version && target.checksum.length == 40) {
                check(hash.equals(target.checksum, true)) {
                    "Xcode checksum mismatch. Download the stable release from Apple."
                }
            }
            val interfaceFile =
                File(
                    next,
                    "iPhoneOS.sdk/usr/lib/swift/Swift.swiftmodule/arm64e-apple-ios.swiftinterface",
                )
            require(
                interfaceFile.isFile &&
                    interfaceFile.bufferedReader().use { reader ->
                        reader.lineSequence().take(4).any { it.contains("Swift version 6.4") }
                    }
            ) {
                "Incompatible Swift SDK. Use Xcode 27.3 with Swift 6.4."
            }
            File(next, "ready").writeText(version)
            deleteTree(previous)
            if (sdk.exists()) check(sdk.renameTo(previous))
            if (!next.renameTo(sdk)) {
                previous.renameTo(sdk)
                error("Could not activate SDK")
            }
            sdkVersion = version
            ready = true
            deleteTree(previous)
            File(cacheDir, "modules").deleteRecursively()
            "iOS $version SDK ready"
        } finally {
            deleteTree(next)
        }
    }

    private fun execute(builder: ProcessBuilder, message: String, password: String? = null) {
        val p = builder.start()
        try {
            p.outputStream.bufferedWriter().use { if (password != null) it.write(password + "\n") }
            val text = StringBuilder()
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (text.length > 96000) text.delete(0, 32000)
                    text.appendLine(line.take(1500))
                }
            }
            val result = p.waitFor()
            log =
                text.toString().replace(Regex("\u001B\\[[0-9;]*m"), "").replace(filesDir.path, "~")
            check(result == 0) {
                log.lineSequence()
                    .firstOrNull { "error:" in it || ">>>" in it && "can't" in it.lowercase() }
                    ?.take(230) ?: message
            }
        } finally {
            p.destroy()
        }
    }

    fun compile() {
        check(ready) { "Import Xcode first" }
        check(bundle.length <= 155 && bundle.matches(Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+"))) {
            "Enter a bundle ID such as com.example.Pocket"
        }
        signed.delete()
        unsigned.delete()
        artifact = null
        val dir =
            File(cacheDir, "project").apply {
                deleteRecursively()
                mkdirs()
            }
        val sys = File(sdk, "iPhoneOS.sdk").path
        val resources = File(sdk, "lib/swift").path
        // Xcode 27 also declares an @State macro whose host plugin only runs on macOS.
        // Select the SDK's iOS 17-compatible property wrapper in build copies only.
        val state =
            Regex(
                """(?m)^([ \t]*)@State(?=[ \t]+(?:(?:private|fileprivate|internal|public|package|static)[ \t]+)*var\b)"""
            )
        val native =
            NativeSources(
                dir,
                paths.filter { it.codeExtension() != "swift" }.associateWith(::sourceText),
                sys,
                frameworkNames,
            )
        val nativeMain = native.units.any { it.hasEntry(sourceText(it)) }
        val swift =
            paths.filter {
                it.codeExtension() == "swift" &&
                    !(nativeMain &&
                        !github &&
                        it == "Hello.swift" &&
                        sourceText(it) ==
                            assets.open("Hello.swift").bufferedReader().use { r -> r.readText() })
            }
        val objects = mutableListOf<String>()
        for ((index, path) in native.units.withIndex()) {
            status = "Compiling $path"
            val obj = "Unit$index.o"
            execute(
                tool(dir, "clang", *native.flags(path, sys, resources).toTypedArray(), "-o", obj),
                "Could not compile $path",
            )
            objects += obj
        }
        var useWrapper = false
        val names =
            swift
                .mapIndexed { i, path ->
                    val name =
                        path.substringAfterLast('/').takeIf {
                            it.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,100}[.]swift"))
                        } ?: "Source$i.swift"
                    require(!File(dir, name).exists()) { "Duplicate Swift filename $name" }
                    val text = sourceText(path)
                    File(dir, name)
                        .writeText(
                            state.replace(text) {
                                useWrapper = true
                                it.groupValues[1] + "@_StudioState"
                            }
                        )
                    name
                }
                .toMutableList()
        if (useWrapper) {
            val shim = "_StudioState.swift"
            File(dir, shim)
                .writeText(
                    "import SwiftUI\npublic typealias _StudioState<Value> = SwiftUI.State<Value>\n"
                )
            names += shim
        }
        val extras = mutableListOf<String>()
        val license = prefs.getString("license", "")!!
        if (license.isNotEmpty()) {
            File(dir, "LICENSE").writeText(license)
            extras += "LICENSE"
        }
        val iconInfo = mutableMapOf<String, String>()
        for (icon in prefs.getStringSet("icons", emptySet()).orEmpty()) {
            val encoded = prefs.getString("icon/$icon", null) ?: continue
            val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
            val bounds =
                android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth == 1024 && bounds.outHeight == 1024) {
                val bitmap =
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                for (scale in 2..3) {
                    val name = "${icon}60x60@${scale}x.png"
                    File(dir, name).outputStream().use {
                        android.graphics.Bitmap.createScaledBitmap(
                                bitmap,
                                60 * scale,
                                60 * scale,
                                true,
                            )
                            .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    extras += name
                }
                bitmap.recycle()
                iconInfo[icon] =
                    "<dict><key>CFBundleIconFiles</key><array><string>${icon}60x60</string></array></dict>"
            }
        }
        val icons =
            iconInfo
                .remove("AppIcon")
                ?.let { primary ->
                    val alternatives =
                        iconInfo.entries.joinToString("") { "<key>${it.key}</key>${it.value}" }
                    "<key>CFBundleIcons</key><dict><key>CFBundlePrimaryIcon</key>$primary" +
                        "<key>CFBundleAlternateIcons</key><dict>$alternatives</dict></dict>"
                }
                .orEmpty()
        File(dir, "Info.plist")
            .writeText(
                assets
                    .open("Info.plist")
                    .bufferedReader()
                    .use { it.readText() }
                    .replace("dev.idev.Pocket", bundle)
                    .replace("CFBundleName</key><string>Pocket", "CFBundleName</key><string>$title")
                    .replace("</dict></plist>", "$icons</dict></plist>")
            )
        if (names.isNotEmpty()) {
            val bridgeFlags =
                native.bridge
                    ?.let {
                        listOf("-import-objc-header", it.path) +
                            native.search.flatMap { folder -> listOf("-Xcc", "-I$folder") }
                    }
                    .orEmpty()
            status = "Compiling SwiftUI · first build takes several minutes"
            execute(
                tool(
                    dir,
                    "swift-frontend",
                    "-frontend",
                    "-c",
                    "-target",
                    "arm64-apple-ios17.0",
                    "-sdk",
                    sys,
                    "-I",
                    "$sys/usr/lib/swift/shims",
                    "-resource-dir",
                    resources,
                    "-module-cache-path",
                    File(cacheDir, "modules").path,
                    "-enable-objc-interop",
                    "-module-name",
                    "Pocket",
                    "-parse-as-library",
                    "-whole-module-optimization",
                    "-in-process-plugin-server-path",
                    applicationInfo.nativeLibraryDir + "/libSwiftInProcPluginServer.so",
                    "-load-plugin-library",
                    applicationInfo.nativeLibraryDir + "/libObservationMacros.so",
                    *bridgeFlags.toTypedArray(),
                    *names.toTypedArray(),
                    "-o",
                    "Pocket.o",
                ),
                "Compilation failed",
            )
            objects += "Pocket.o"
        }
        status = "Linking for iPhone…"
        execute(
            tool(
                dir,
                "lld",
                "-flavor",
                "darwin",
                "-arch",
                "arm64",
                "-platform_version",
                "ios",
                "17.0",
                sdkVersion,
                "-syslibroot",
                sys,
                "-L$sys/usr/lib/swift",
                "-lSystem",
                "-lobjc",
                *(if (names.isEmpty()) emptyArray<String>()
                else arrayOf("-lswiftCore", "-framework", "SwiftUI")),
                *native.frameworks.flatMap { listOf("-framework", it) }.toTypedArray(),
                *objects.toTypedArray(),
                "$resources/clang/lib/darwin/libclang_rt.ios.a",
                "-o",
                "Pocket",
            ),
            "Link failed",
        )
        output.mkdirs()
        val tmp = File(dir, "unsigned.ipa")
        ZipOutputStream(tmp.outputStream()).use { zip ->
            val generated = listOf("Pocket", "Info.plist") + extras
            for (name in additions - paths.toSet()) {
                require(generated.none { it.equals(name.substringBefore('/'), true) }) {
                    "Reserved bundle path $name"
                }
                zip.putNextEntry(ZipEntry("Payload/Pocket.app/$name"))
                resource(name).inputStream().use { it.copyTo(zip, 262144) }
                zip.closeEntry()
            }
            for (n in generated) {
                zip.putNextEntry(ZipEntry("Payload/Pocket.app/$n"))
                File(dir, n).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        executable(tmp)
        check(tmp.renameTo(unsigned))
        artifact = unsigned
    }

    fun sign(key: InputStream, provision: InputStream, password: String) {
        require(!password.contains('\n') && !password.contains('\r'))
        val dir =
            File(cacheDir, "signing").apply {
                deleteRecursively()
                mkdirs()
            }
        try {
            signed.delete()
            artifact = unsigned
            val p12 = File(dir, "key.p12")
            val profileFile = File(dir, "profile.mobileprovision")
            p12.outputStream().use { key.copyTo(it) }
            profileFile.outputStream().use { provision.copyTo(it) }
            val xml = profileFile.readText(Charsets.ISO_8859_1)
            val id =
                Regex("""<key>application-identifier</key>\s*<string>([^<]+)</string>""")
                    .find(xml)
                    ?.groupValues
                    ?.get(1)
                    ?.substringAfter('.') ?: error("Missing profile application identifier")
            require(bundle == id) {
                "Profile requires the explicit bundle ID $id. Change the project or use a matching profile."
            }
            Regex("""<key>ExpirationDate</key>\s*<date>([^<]+)</date>""").find(xml)?.let {
                require(
                    java.time.Instant.parse(it.groupValues[1]).isAfter(java.time.Instant.now())
                ) {
                    "Profile has expired"
                }
            }
            val tmp = File(dir, "signed.ipa")
            execute(
                tool(
                    dir,
                    "zsign",
                    "-t",
                    dir.path,
                    "-k",
                    p12.path,
                    "-p",
                    "stdin",
                    "-m",
                    profileFile.path,
                    "-o",
                    tmp.path,
                    unsigned.path,
                ),
                "Signing failed. Check identity and profile.",
                password,
            )
            ZipFile(tmp).use {
                check(
                    it.getEntry("Payload/Pocket.app/embedded.mobileprovision") != null &&
                        it.getEntry("Payload/Pocket.app/_CodeSignature/CodeResources") != null
                )
            }
            executable(tmp)
            check(tmp.renameTo(signed))
            artifact = signed
        } finally {
            dir.deleteRecursively()
        }
    }

    // Both ZipOutputStream and zsign's minizip omit the Unix executable bit.
    private fun executable(ipa: File) =
        RandomAccessFile(ipa, "rw").use { f ->
            fun int() = Integer.reverseBytes(f.readInt())
            fun short() = java.lang.Short.reverseBytes(f.readShort()).toInt() and 65535
            f.seek(f.length() - 22)
            check(int() == 0x06054b50)
            f.seek(f.length() - 12)
            val count = short()
            int()
            var pos = int().toLong()
            repeat(count) {
                f.seek(pos)
                check(int() == 0x02014b50)
                f.seek(pos + 28)
                val len = short()
                val more = short() + short()
                f.seek(pos + 46)
                val path = ByteArray(len).also { f.readFully(it) }.decodeToString()
                if (path == "Payload/Pocket.app/Pocket") {
                    f.seek(pos + 5)
                    f.writeByte(3)
                    f.seek(pos + 38)
                    f.writeInt(Integer.reverseBytes(0x81ed0000.toInt()))
                    return@use
                }
                pos += 46 + len + more
            }
            error("Missing executable")
        }
}
