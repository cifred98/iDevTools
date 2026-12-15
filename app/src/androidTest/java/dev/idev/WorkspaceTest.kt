package dev.idev

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*
import org.junit.Assert.*

class WorkspaceTest {
    val tools =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools

    @Test
    fun largePlist() = runBlocking {
        val xml = tools.scratch()
        val binary = tools.scratch()
        val restored = tools.scratch()
        try {
            val body = "A".repeat(1500000)
            xml.writeText("""<plist version="1.0"><string>$body</string></plist>""")
            convertFile(xml, binary, true)
            convertFile(binary, restored, false)
            assertTrue(restored.readText().contains(body))
        } finally {
            xml.delete()
            binary.delete()
            restored.delete()
        }
    }

    @Test
    fun live() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("liveFiltered") == "yes")
        runBlocking {
            withTimeout(45000) { tools.state.first { it.transport == "Wi-Fi" } }
            withContext(Dispatchers.Main) { tools.collectBackup(true) }
            try {
                val s = withTimeout(3600000) { tools.state.first { it.task != "backup" } }
                val dir = checkNotNull(s.workspace) { s.backupStatus }
                val count =
                    SQLiteDatabase.openDatabase(
                            File(dir, "Manifest.db").path,
                            null,
                            SQLiteDatabase.OPEN_READONLY,
                        )
                        .use { db ->
                            db.rawQuery("SELECT count(*) FROM Files WHERE flags=1", null).use {
                                it.moveToFirst()
                                it.getLong(0)
                            }
                        }
                android.util.Log.i("WorkspaceCheck", "Indexed $count files")
                check(count > 0)
            } finally {
                withContext(Dispatchers.Main) {
                    if (tools.state.value.task == "backup") tools.stop()
                }
                withTimeout(60000) { tools.state.first { it.task != "backup" } }
                val root = tools.state.value.workspace?.parentFile?.parentFile
                withContext(Dispatchers.Main) { tools.clearWorkspace() }
                withTimeout(120000) { while (root?.exists() == true) delay(250) }
                android.util.Log.i("WorkspaceCheck", "Workspace cleared")
            }
        }
    }

    @Test
    fun meter() {
        assertNull(BackupMeter.parse("0 0 0"))
        assertNull(BackupMeter.parse("partial"))
        assertNull(BackupMeter.parse("120 0 0")!!.fraction)
        assertEquals(.25f, BackupMeter.parse("120 480 0")!!.fraction)
        assertEquals(.61f, BackupMeter.parse("120 480 6100")!!.fraction)
        assertEquals(.99f, BackupMeter.parse("480 480 10000")!!.fraction)
    }

    @Test
    fun cacheRequiresCompletedIndex() {
        val root = File(tools.cacheDir, "fake-" + java.util.UUID.randomUUID())
        try {
            val dir = File(root, "transfer/fake-device").apply { mkdirs() }
            val index = File(dir, "Manifest.db")
            SQLiteDatabase.openOrCreateDatabase(index, null).use { db ->
                db.execSQL(
                    "CREATE TABLE Files(fileID TEXT,domain TEXT,relativePath TEXT,flags INTEGER)"
                )
                db.execSQL("INSERT INTO Files VALUES('hash','AppDomain-x','Documents/item.txt',1)")
            }
            File(dir, "Manifest.plist").createNewFile()
            assertNull(root.cachedDevice())
            val marker = File(root, "ready")
            marker.createNewFile()
            assertEquals(dir, root.cachedDevice())
            val before = index.readBytes()
            DbCopy.readIndex(index).use {
                assertTrue(it.db.isReadOnly)
                assertEquals(1, it.children(Folder()).size)
            }
            assertArrayEquals(before, index.readBytes())
            marker.delete()
            assertNull(root.cachedDevice())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun pages() {
        val source = tools.scratch()
        val out = tools.scratch()
        try {
            source.outputStream().use { stream ->
                stream.write(("x".repeat(32767) + "€").encodeToByteArray())
                repeat(320) { stream.write(ByteArray(32768) { 65 }) }
            }
            val pages = Pages(source)
            assertTrue(pages.read(0).endsWith("€"))
            pages.change("first")
            pages.read(1)
            pages.read(2)
            pages.change("third")
            pages.write(out)
            assertEquals(5L + 319 * 32768 + 5, out.length())
            assertEquals("third", pages.read(2))
        } finally {
            source.delete()
            out.delete()
        }
    }

    @Test
    fun filteredIndex() {
        val dir = File(tools.cacheDir, "fixture-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        try {
            val index = File(dir, "Manifest.db")
            SQLiteDatabase.openOrCreateDatabase(index, null).use { db ->
                db.execSQL(
                    "CREATE TABLE Files(fileID TEXT,domain TEXT,relativePath TEXT,flags INTEGER)"
                )
                listOf("notes.txt", "video.mov", "media", "blank.png").forEachIndexed { i, name ->
                    val hash = i.toString().repeat(40)
                    val f = dir.backupEntry(hash)
                    f.parentFile!!.mkdirs()
                    f.writeText("test")
                    db.execSQL(
                        "INSERT INTO Files VALUES(?,?,?,1)",
                        arrayOf(hash, if (i == 2) "CameraRollDomain" else "AppDomain", name),
                    )
                }
            }
            filterWorkspace(dir, File(dir, "cancel"))
            DbCopy(dir, index).use { assertEquals("notes.txt", it.findFiles("", 0).single().path) }
        } finally {
            dir.deleteRecursively()
        }
    }
}
