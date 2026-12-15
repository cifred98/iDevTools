package dev.idev.studio

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.*
import org.junit.Test

class BuildTest {
    @Test
    fun pipeline() =
        runBlocking(Dispatchers.IO) {
            val app =
                (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                        as StudioHost)
                    .studio
            check(app.packageName.endsWith(".sandbox"))
            fun file(s: String) = File(app.filesDir, s)
            file("archive.xip").inputStream().use { app.extract(it) }
            app.compile()
            file("test.p12").inputStream().use { key ->
                file("test.mobileprovision").inputStream().use { profile ->
                    app.sign(key, profile, "studio-test")
                }
            }
            ZipFile(app.signed).use { check(it.getEntry("Payload/Pocket.app/Pocket").size > 0) }
        }
}

class QuickTest {
    @Test
    fun feed() = runBlocking {
        val version = checkRelease()
        check(version.download.startsWith("https://download.developer.apple.com/"))
        check(version.checksum.length == 40)
    }

    @Test
    fun vaultAndTLS() {
        val app =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        val vault = AccountVault(app)
        val id = "test-" + java.util.UUID.randomUUID()
        check(vault.store(id, "temporary") && vault.read(id) == "temporary" && vault.delete(id))
        check(vault.read(id) == null)
        val proc =
            ProcessBuilder(app.applicationInfo.nativeLibraryDir + "/libprovision.so", "--check")
                .start()
        check(proc.inputStream.bufferedReader().readLine() == "ready" && proc.waitFor() == 0)
    }
}

class AutomaticSigningTest {
    @Test
    fun signingWithoutFilePicker() {
        val app =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        check(app.packageName.endsWith(".sandbox"))
        fun encode(name: String) =
            android.util.Base64.encodeToString(
                File(app.filesDir, name).readBytes(),
                android.util.Base64.NO_WRAP,
            )
        val data =
            org.json
                .JSONObject()
                .put("team", "TESTONLY01")
                .put("passphrase", "studio-test")
                .put("p12", encode("test.p12"))
                .put("profile", encode("test.mobileprovision"))
        app.provision.forget()
        app.output.mkdirs()
        app.unsigned.delete()
        app.signed.delete()
        try {
            val expired =
                org.json
                    .JSONObject(data.toString())
                    .put(
                        "profile",
                        android.util.Base64.encodeToString(
                            "<key>ExpirationDate</key><date>2001-01-01T00:00:00Z</date><key>ProvisionedDevices</key><array><string>LOCALTEST</string></array>"
                                .toByteArray(),
                            android.util.Base64.NO_WRAP,
                        ),
                    )
            check(runCatching { app.provision.applyIdentity(expired, null, true) }.isFailure)
            check(app.provision.applyIdentity(data, null, true).contains("ready"))
            check(!app.signed.exists())
            File(app.filesDir, "Pocket-unsigned.ipa").copyTo(app.unsigned)
            val fresh = Provision(app)
            check(runCatching { fresh.useSaved("OTHER") }.isFailure)
            check(!app.signed.exists())
            fresh.useSaved("LOCALTEST")
            ZipFile(app.signed).use {
                check(it.getEntry("Payload/Pocket.app/_CodeSignature/CodeResources") != null)
            }
            app.signed.delete()
            fresh.useSaved(null)
            check(app.signed.isFile)
            fresh.forget()
            check(runCatching { fresh.useSaved(null) }.isFailure)
        } finally {
            app.provision.forget()
        }
    }
}

class LocalBuildTest {
    @Test
    fun compileSample() {
        val app =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        check(app.packageName.endsWith(".sandbox"))
        app.compile()
    }
}

class RepositoryTest {
    @Test
    fun calculator() {
        val app =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        check(app.packageName.endsWith(".sandbox"))
        val project = fetchProject(app.cacheDir, calculatorRepo, calculatorCommit, "Calculator")
        check(project.sources.size == 12 && "MIT License" in project.license)
        check(project.icons.size == 5)
        app.switchProject(false)
        val local = app.source
        app.importProject(project)
        check(app.path.endsWith("CalculatorApp.swift"))
        val other = app.paths.last()
        app.selectFile(other)
        val original = app.source
        app.edit(original + "\n", app.bundle)
        app.switchProject(false)
        check(app.source == local)
        app.switchProject(true)
        check(app.path == other && app.source == original + "\n")
        fun fixture(name: String, contents: String): android.net.Uri {
            val file = File(app.output, name)
            file.parentFile!!.mkdirs()
            file.writeText(contents)
            return androidx.core.content.FileProvider.getUriForFile(
                app,
                "${app.packageName}.internal.studio.ipa",
                file,
            )
        }
        val helper = fixture("Extra.swift", "enum Extra { static let number = 42 }")
        val json = fixture("example.json", "{\"number\":42}")
        check(runCatching { app.addFiles("../bad", listOf(json)) }.isFailure)
        check(runCatching { app.addFiles("", listOf(fixture("Info.plist", "reserved"))) }.isFailure)
        app.edit(original + "\nprivate let sampleNumber = Extra.number\n", "dev.idev.Pocket")
        app.addFiles("Data/Examples", listOf(helper, json))
        check(app.path == "Data/Examples/Extra.swift")
        check(runCatching { app.addFiles("Data/Examples", listOf(json)) }.isFailure)
        app.switchProject(false)
        app.addFiles("Helpers", listOf(helper))
        check(app.source.startsWith("enum Extra"))
        app.removeAddition("Helpers/Extra.swift")
        check(app.source == local)
        app.switchProject(true)
        check(app.additions.size == 2)
        try {
            app.compile()
            File(app.filesDir, "test.p12").inputStream().use { key ->
                File(app.filesDir, "test.mobileprovision").inputStream().use { profile ->
                    app.sign(key, profile, "studio-test")
                }
            }
            for (signed in listOf(false, true)) {
                val exported = File.createTempFile("export", ".ipa", app.cacheDir)
                try {
                    exported.outputStream().use { app.exportIpa(signed, it) }
                    val originalFile = if (signed) app.signed else app.unsigned
                    check(exported.readBytes().contentEquals(originalFile.readBytes()))
                    ZipFile(exported).use { zip ->
                        val root = "Payload/Pocket.app/"
                        val asset = zip.getEntry(root + "Data/Examples/example.json")
                        check(
                            zip.getInputStream(asset).bufferedReader().use { it.readText() } ==
                                "{\"number\":42}"
                        )
                        check(zip.getEntry(root + "Data/Examples/Extra.swift") == null)
                        check((zip.getEntry(root + "embedded.mobileprovision") != null) == signed)
                        check(
                            (zip.getEntry(root + "_CodeSignature/CodeResources") != null) == signed
                        )
                    }
                } finally {
                    exported.delete()
                }
            }
            val uri =
                androidx.core.content.FileProvider.getUriForFile(
                    app,
                    "${app.packageName}.internal.studio.ipa",
                    app.signed,
                )
            app.contentResolver.openInputStream(uri)!!.use {
                check(it.readBytes().contentEquals(app.signed.readBytes()))
            }
            ZipFile(app.signed).use {
                check(it.getEntry("Payload/Pocket.app/LICENSE").size > 0)
                check(it.getEntry("Payload/Pocket.app/AppIconBlue60x60@2x.png").size > 0)
                check(it.getEntry("Payload/Pocket.app/AppIcon60x60@3x.png").size > 0)
            }
        } finally {
            File(app.filesDir, "test.log").writeText(app.log)
        }
    }
}

class ImportValidationTest {
    @Test
    fun rejectsForeignHostsAndAmbiguousApps() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        for (address in
            listOf("https://example.org/a/b", "owner/..", "https://github.com/x/y/tree/main")) {
            check(
                runCatching { fetchProject(cache, address, "", "") }.exceptionOrNull()
                    is IllegalArgumentException
            )
        }
        val tmp = File.createTempFile("sources", ".zip", cache)
        try {
            java.util.zip.ZipOutputStream(tmp.outputStream()).use { zip ->
                for (file in listOf("One/App.swift", "Two/App.swift", "One/Tests/Mock.swift")) {
                    zip.putNextEntry(java.util.zip.ZipEntry("root/$file"))
                    zip.write("@main struct App {}".toByteArray())
                    zip.closeEntry()
                }
            }
            check(runCatching { readProject(tmp, "owner/repo", "main", "") }.isFailure)
            val one = readProject(tmp, "owner/repo", "main", "One/")
            check(one.sources.keys.single() == "One/App.swift")
        } finally {
            tmp.delete()
        }
    }
}

class IntegratedStudioTest {
    @Test
    fun editorIsInternalAndSharesApplication() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName == "dev.idev.sandbox")
        val intent =
            android.content
                .Intent(context, Editor::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        check(!context.packageManager.getActivityInfo(intent.component!!, 0).exported)
        val activity = instrumentation.startActivitySync(intent)
        try {
            check(activity.application === context.applicationContext)
            val studio = (activity.application as StudioHost).studio
            check(studio.ready)
            for (name in listOf("swift-frontend", "unpack", "provision", "lld", "zsign")) {
                check(File(context.applicationInfo.nativeLibraryDir, "lib$name.so").canExecute())
            }
            instrumentation.waitForIdleSync()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}

class LanguageTest {
    @Test
    fun buildLanguages() {
        val app =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        check(app.packageName == "dev.idev.sandbox")
        val sources =
            linkedMapOf(
                "include/Count.h" to "int countItems(void);",
                "lib/Count.c" to "#include \"Count.h\"\nint countItems(void) { return 5; }",
            )
        fun build(name: String) {
            app.importProject(SwiftProject("test/$name", "local", sources, "", emptyMap()))
            app.updateFrameworks("CoreGraphics")
            try {
                app.compile()
                ZipFile(app.unsigned).use {
                    check(it.getEntry("Payload/Pocket.app/Pocket").size > 0)
                }
            } finally {
                File(app.filesDir, "lang.log").writeText("$name\n" + app.log)
            }
        }
        sources["main.c"] = "#include \"Count.h\"\nint main(void){return countItems();}"
        build("C")
        sources.remove("main.c")
        sources["BridgingHeader.h"] =
            "#import <Foundation/Foundation.h>\n#import \"Count.h\"\nNSString *caption(void);"
        sources["Caption.m"] =
            "#import \"BridgingHeader.h\"\n#import <CoreLocation/CoreLocation.h>\nNSString *caption(void){return [NSString stringWithFormat:@\"%d %d\",countItems(),CLLocationCoordinate2DIsValid(CLLocationCoordinate2DMake(0,0))];}"
        sources["main.m"] =
            "#import \"BridgingHeader.h\"\nint main(void){ @autoreleasepool { NSLog(@\"%@\",caption()); } return 0; }"
        build("ObjC")
        sources.remove("main.m")
        sources["Example.swift"] =
            "import SwiftUI\n@main struct Example: App { var body: some Scene { WindowGroup { Text(caption() ?? \"Test\") } } }"
        build("Mixed")
    }
}

class StoreTest {
    @Test
    fun appleConfiguration() {
        val s =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        check(s.packageName.endsWith(".sandbox"))
        try {
            check(
                s.store.request(org.json.JSONObject().put("op", "check")).getString("status") ==
                    "ok"
            )
            val target = File(s.output, "save-test.ipa")
            target.parentFile!!.mkdirs()
            val uri =
                androidx.core.content.FileProvider.getUriForFile(
                    s,
                    "${s.packageName}.internal.studio.ipa",
                    target,
                )
            java.util.zip.ZipOutputStream(s.store.ipa.outputStream()).use {
                it.putNextEntry(java.util.zip.ZipEntry("Payload/Test.app/Info.plist"))
                it.write("Test".toByteArray())
                it.closeEntry()
            }
            val expected = s.store.ipa.readBytes()
            s.store.pending = StoreItem(1, "Test", "sample.test", "1")
            s.store.saveTo(uri)
            check(
                target.readBytes().contentEquals(expected) &&
                    !s.store.ipa.exists() &&
                    s.store.pending == null
            )
            target.delete()
        } finally {
            s.store.close()
        }
    }
}

class AccountsTest {
    @Test
    fun sharedVault() {
        val s =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                    as StudioHost)
                .studio
        check(s.packageName == "dev.idev.sandbox")
        val first = "one@example.invalid"
        val second = "two@example.invalid"
        val secret = java.util.UUID.randomUUID().toString()
        val store = AppleLogin(s.accounts)
        store.complete(first, secret, false)
        check(s.accounts.names.isEmpty())
        store.complete(first, secret, true)
        val signing = AppleLogin(AppleAccounts(s))
        check(signing.user == first && signing.secret() == secret)
        signing.choose(null)
        check(!signing.ready && signing.password.isEmpty())
        signing.complete(second, "other", true)
        val disk = s.getSharedPreferences("apple-accounts", 0).all.toString()
        check(first !in disk && second !in disk && secret !in disk)
        s.provision.forget()
        val saved = AppleAccounts(s)
        check(AppleLogin(saved).selected == null)
        val selected = AppleLogin(saved, first)
        check(selected.secret() == secret)
        selected.choose(second)
        check(selected.secret() == "other")
        saved.forget(first)
        check(AppleAccounts(s).names == listOf(second))
        saved.forget(second)
        check(AppleAccounts(s).names.isEmpty())
    }
}
