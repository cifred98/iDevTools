package dev.idev

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*

/**
 * Explicit opt-in only. Keep the requested full cache on the Android test device. Never log file contents or
 * names.
 */
class FullLibraryTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val tools = inst.targetContext.applicationContext as Tools

    private fun note(msg: String) {
        inst.sendStatus(0, android.os.Bundle().apply { putString("stream", "\n$msg") })
    }

    @Test
    fun full() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("fullCache") == "yes")
        runBlocking {
            val state = withTimeout(50000) { tools.state.first { it.uid != null && !it.busy } }
            note("Connected via " + state.transport)
            withContext(Dispatchers.Main) { tools.command("backupProbe") }
            val result = withTimeout(40000) { tools.state.first { !it.busy } }.result
            check(result == "Unencrypted") { "Unable to confirm unencrypted backup" }
            check(tools.noBackupFilesDir.usableSpace > 3_000_000_000L)
            note("Backup service ready")
            withContext(Dispatchers.Main) { tools.collectBackup(false, true) }
            while (tools.state.value.task == "backup") {
                val s = tools.state.value
                note(
                    s.backupStatus +
                        " " +
                        (s.meter?.let { bytes(it.done) + " " + it.fraction }.orEmpty())
                )
                if (tools.noBackupFilesDir.usableSpace < 2_000_000_000L)
                    withContext(Dispatchers.Main) { tools.stop() }
                delay(5000)
            }
            val s = tools.state.value
            val dir = checkNotNull(s.workspace) { s.backupStatus }
            note("Cache complete")
            checkStatus(dir)
            inspect(dir)
        }
    }

    @Test
    fun cached() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("inspectCache") == "yes")
        val dir =
            tools.savedBackups
                .listFiles()
                .orEmpty()
                .mapNotNull { it.cachedDevice() }
                .maxByOrNull { File(it.parentFile!!.parentFile!!, "ready").lastModified() }!!
        runBlocking {
            checkStatus(dir)
            inspect(dir)
        }
    }

    private suspend fun checkStatus(dir: File) {
        val status = File(dir, "Status.plist")
        if (status.isFile) {
            val fields = properties(plistConvert(status.readBytes(), false).decodeToString(), true)
            note(
                "Finished=" +
                    fields.any { it.key == "SnapshotState" && it.value == "finished" } +
                    " full=" +
                    fields
                        .firstOrNull { it.key == "IsFullBackup" }
                        ?.value
                        ?.takeIf { it == "true" || it == "false" }
            )
        }
    }

    private suspend fun inspect(dir: File) {
        DbCopy.readIndex(File(dir, "Manifest.db")).use { index ->
            val domains = index.children(Folder())
            note("Domains=" + domains.size + " files=" + domains.sumOf { it.count })
            var present = 0
            var missing = 0
            var totalBytes = 0L
            var matched = 0
            var mismatch = 0
            var unknown = 0
            var zero = 0
            val differences = mutableMapOf<String, Int>()
            index.db
                .rawQuery("SELECT fileID,relativePath,domain FROM Files WHERE flags=1", null)
                .use { c ->
                    while (c.moveToNext()) {
                        val f = dir.backupEntry(c.getString(0))
                        if (f.isFile) {
                            present++
                            totalBytes += f.length()
                            val size =
                                runCatching {
                                        index.fileMetadata(c.getString(0)).optLong("Size", -1)
                                    }
                                    .getOrDefault(-1)
                            when {
                                size < 0 -> unknown++
                                size == f.length() -> matched++
                                size == 0L -> zero++
                                else -> {
                                    mismatch++
                                    val ext =
                                        c.getString(1)
                                            .substringAfterLast('.', "")
                                            .lowercase()
                                            .takeIf {
                                                it in
                                                    listOf(
                                                        "plist",
                                                        "db",
                                                        "sqlite",
                                                        "json",
                                                        "txt",
                                                        "xml",
                                                    )
                                            } ?: "other"
                                    val tag =
                                        ext +
                                            when {
                                                f.length() == 0L -> " empty"
                                                f.length() < size -> " smaller"
                                                else -> " larger"
                                            }
                                    differences[tag] = differences.getOrDefault(tag, 0) + 1
                                }
                            }
                        } else missing++
                    }
                }
            note(
                "Present=$present missing=$missing stored=$totalBytes matched=$matched unknown=$unknown zero=$zero mismatch=$mismatch"
            )
            val summary = inspectInventory(dir)
            check(summary == Inventory(present, missing, totalBytes, mismatch + zero, unknown))
            note(differences.toString())
            note(
                "Filtered queries=" +
                    FileGroup.entries.count { index.findFiles("", 0, it).isNotEmpty() }
            )
            val types = mutableMapOf<String, Int>()
            fun count(type: String) {
                types[type] = types.getOrDefault(type, 0) + 1
            }
            val xml = tools.scratch()
            try {
                for (ext in listOf("plist", "sqlite", "db", "json")) {
                    index.db
                        .rawQuery(
                            """SELECT fileID FROM Files WHERE flags=1 AND domain LIKE 'AppDomain-%'
                        AND (relativePath LIKE 'Library/Preferences/%' OR relativePath LIKE 'Library/Application Support/%')
                        AND relativePath LIKE ? AND lower(relativePath) NOT LIKE '%media%' AND lower(relativePath) NOT LIKE '%photo%'
                        AND lower(relativePath) NOT LIKE '%video%' AND lower(relativePath) NOT LIKE '%audio%'
                        AND lower(relativePath) NOT LIKE '%token%' AND lower(relativePath) NOT LIKE '%password%'
                        AND lower(relativePath) NOT LIKE '%account%' AND lower(relativePath) NOT LIKE '%credential%'
                        LIMIT 24""",
                            arrayOf("%.$ext"),
                        )
                        .use { rows ->
                            while (rows.moveToNext()) {
                                val f = dir.backupEntry(rows.getString(0))
                                if (!f.isFile || f.length() !in 1L..8_000_000L) continue
                                val meta =
                                    runCatching { index.fileMetadata(rows.getString(0)) }
                                        .getOrNull()
                                if (meta?.optLong("Size", -1) == f.length()) count("size matched")
                                if (meta?.has("LastModified") == true) count("date found")
                                var stage = "decode"
                                runCatching {
                                        when (ext) {
                                            "plist" -> {
                                                convertFile(f, xml, false)
                                                stage = "outline"
                                                val fields = plistOutline(xml)
                                                count("parsed plist")
                                                if (fields.any { it.type == "data" })
                                                    count("contains data")
                                                if (fields.any { it.path.contains(" › ") })
                                                    count("nested")
                                                if (fields.any { it.path.contains("\$archiver") })
                                                    count("archive")
                                                if (
                                                    fields.any {
                                                        it.preview.contains("Binary plist")
                                                    }
                                                )
                                                    count("embedded plist")
                                                if (fields.any { it.type == "date" }) count("date")
                                                if (xml.length() > 32768) count("multi page")
                                            }
                                            "json" -> {
                                                Link().call("validateJson", f.path)
                                                count("parsed JSON")
                                            }
                                            else ->
                                                DbCopy.readIndex(f).use { db ->
                                                    val tables = db.tables()
                                                    count("parsed SQLite")
                                                    if (db.quickCheck()) count("quick check passed")
                                                    if (tables.any { it.startsWith("Z_") })
                                                        count("Core Data")
                                                    if (
                                                        tables
                                                            .take(5)
                                                            .flatMap { db.schema(it) }
                                                            .any {
                                                                it.second.contains("BLOB", true)
                                                            }
                                                    )
                                                        count("BLOB columns")
                                                }
                                        }
                                    }
                                    .onFailure { e ->
                                        if (
                                            ext == "plist" &&
                                                runCatching { inspectArchive(f, 0).getInt("count") }
                                                    .isSuccess
                                        )
                                            count("keyed archive")
                                        else {
                                            val header =
                                                f.inputStream().use {
                                                    it.readNBytes(8).decodeToString()
                                                }
                                            val format =
                                                if (header.startsWith("bplist")) "binary"
                                                else if (header.startsWith("<?xml")) "XML"
                                                else "other"
                                            count(
                                                "unsupported $ext $format $stage " +
                                                    e.javaClass.simpleName
                                            )
                                        }
                                    }
                            }
                        }
                }
            } finally {
                xml.delete()
            }
            note(types.toString())
        }
    }
}
