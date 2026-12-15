package dev.idev

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class EditorTest {
    @Test
    fun propertyLists() = runBlocking {
        val xml =
            """<plist version="1.0"><dict><key>Name</key><string>Demo</string><key>N</key><integer>42</integer></dict></plist>"""
        val bin = plistConvert(xml.encodeToByteArray(), true)
        assertTrue(bin.decodeToString(0, 6) == "bplist")
        val edited = plistConvert(bin, false).decodeToString().replace("Demo", "Updated")
        assertTrue(
            plistConvert(plistConvert(edited.encodeToByteArray(), true), false)
                .decodeToString()
                .contains("Updated")
        )
        assertTrue(runCatching { plistConvert("invalid".encodeToByteArray(), true) }.isFailure)
    }

    @Test
    fun dataAndPaths() = runBlocking {
        val src =
            """<plist version="1.0"><dict><key>List</key><array><dict><key>Payload</key><data>SGVs
 bG8=</data><key>When</key><date>2025-01-02T03:04:05Z</date></dict><string/></array><key>Flag</key><false/></dict></plist>"""
        val fields = properties(src, true)
        assertEquals(4, fields.size)
        assertEquals("List › [0] › Payload", fields[0].key)
        assertEquals("Hello", decodeData(fields.first().value).decodeToString())
        val encoded = encodeData("Hello")
        assertTrue(fields[0].copy(kind = "string", value = encoded).encodedString())
        assertFalse(fields[0].copy(kind = "string", value = "ordinary").encodedString())
        assertEquals("Caffè", decodeData(encodeData("Caffè")).decodeToString())
        assertEquals("List › [1]", fields[2].key)
        assertTrue(fields[2].replace(src, "x").contains("<string>x</string>"))
        assertTrue(fields.first().replace(src, "WA==").contains("<data>WA==</data>"))
        assertTrue(runCatching { fields.first().replace(src, "!invalid") }.isFailure)
        val bin = plistConvert(src.encodeToByteArray(), true)
        assertEquals("Binary plist", dataType(bin))
        val xml = plistConvert(bin, false).decodeToString()
        val tmp =
            File.createTempFile(
                "plist-",
                ".xml",
                InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            )
        try {
            tmp.writeText(
                xml.replace(
                    Regex("<data>[\\s\\S]*?</data>"),
                    "<data>" + "YWFh".repeat(12000) + "</data>",
                )
            )
            val items = plistOutline(tmp)
            assertEquals(4, items.size)
            assertTrue(
                items
                    .single { it.type == "data" }
                    .preview
                    .contains(
                        "36.0"
                            .replace(
                                '.',
                                java.text.DecimalFormatSymbols.getInstance().decimalSeparator,
                            )
                    )
            )
        } finally {
            tmp.delete()
        }
        Unit
    }

    @Test
    fun blobAndSchema() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val tmp = File.createTempFile("blob-test", ".db", dir)
        try {
            SQLiteDatabase.openOrCreateDatabase(tmp, null).use {
                it.execSQL("CREATE TABLE sample (id INTEGER PRIMARY KEY, payload BLOB, label TEXT)")
                it.execSQL("INSERT INTO sample VALUES(42,zeroblob(6000000),'Test')")
            }
            DbCopy.readIndex(tmp).use { db ->
                val row = db.rows("sample", 0, "test", "label").single()
                assertEquals(42L, row.id)
                assertEquals(android.database.Cursor.FIELD_TYPE_BLOB, row.fields[1].kind)
                val (size, preview) = db.blobPreview("sample", 42, "payload")
                assertEquals(6000000L, size)
                assertEquals(65536, preview.size)
            }
        } finally {
            SQLiteDatabase.deleteDatabase(tmp)
        }
    }

    @Test
    fun workingCopy() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("mock", ".db", dir)
        try {
            SQLiteDatabase.openOrCreateDatabase(file, null).use {
                it.execSQL(
                    "CREATE TABLE Files(fileID TEXT,domain TEXT,relativePath TEXT,flags INTEGER)"
                )
                it.execSQL("INSERT INTO Files VALUES('hash','ExampleDomain','Notes/test.txt',1)")
            }
            val source = file.readBytes()
            DbCopy(dir, source).use { copy ->
                assertEquals("Files", copy.tables().first())
                assertEquals(4, copy.schema("Files").size)
                assertEquals(1, copy.findFiles("Notes", 0).size)
                val row = copy.rows("Files", 0).first()
                copy.update("Files", row.id, row.fields[2], "Edited.txt")
                DbCopy(dir, copy.snapshot()).use {
                    assertEquals("Edited.txt", it.findFiles("Edited", 0).first().path)
                }
            }
            assertArrayEquals(source, file.readBytes())
        } finally {
            SQLiteDatabase.deleteDatabase(file)
        }
    }
}
