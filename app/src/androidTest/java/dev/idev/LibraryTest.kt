package dev.idev

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*

class LibraryTest {
    val tools =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Tools

    @Test
    fun typedFields() {
        val xml =
            """<dict><key>Flag</key><true/><key>Text</key><string>A &amp; B</string><key>N</key><integer>9</integer></dict>"""
        val fields = properties(xml, true)
        assertEquals(3, fields.size)
        assertTrue(fields[0].replace(xml, "false").contains("<false/>"))
        assertEquals("A & B", fields[1].value)
        assertTrue(fields[1].replace(xml, "a<b").contains("a&lt;b"))
        assertTrue(runCatching { fields[2].replace(xml, "x") }.isFailure)
        val doc = """{"large":99999999999999999999999,"nested":{"test":false}}"""
        val json = properties(doc, false)
        assertEquals(2, json.size)
        assertEquals(doc.replace("false", "true"), json.last().replace(doc, "true"))
    }

    @Test
    fun folderGrouping() {
        val tmp = tools.scratch()
        try {
            val app = "AppDomain-org.example.App"
            SQLiteDatabase.openOrCreateDatabase(tmp, null).use { db ->
                db.execSQL(
                    "CREATE TABLE Files(fileID TEXT,domain TEXT,relativePath TEXT,flags INTEGER)"
                )
                listOf(
                        "Documents/a.json",
                        "Documents/b.json",
                        "Documents/Folder/a.plist",
                        "Documents2/a.json",
                        "Library/x.txt",
                    )
                    .forEachIndexed { i, p ->
                        db.execSQL(
                            "INSERT INTO Files VALUES(?,?,?,1)",
                            arrayOf(i.toString(), app, p),
                        )
                    }
                db.execSQL("INSERT INTO Files VALUES('h','HomeDomain','Documents/c.json',1)")
            }
            DbCopy(tools.cacheDir, tmp).use { index ->
                assertEquals(2, index.children(Folder()).size)
                assertEquals(4, index.findFiles("", 0, FileGroup.Documents).size)
                assertEquals(1, index.findFiles("x", 0, FileGroup.Text).size)
                assertEquals(0, index.findFiles("%", 0).size)
                val root = Folder(app)
                val first = index.children(root).first()
                assertEquals("Documents", first.folder.path)
                assertEquals(3, first.count)
                val next = index.children(first.folder)
                assertEquals(3, next.size)
                assertEquals("Documents/Folder", next.first().folder.path)
                assertEquals(first.folder, next.first().folder.parent)
                assertEquals("2", index.children(next.first().folder).single().file?.hash)
                assertEquals("org.example.App", app.appId())
                assertNull("AppDomainGroup-group.example".appId())
                assertEquals(4, index.rows("Files", 0, ".json", "relativePath", true).size)
                assertEquals(
                    "Documents2/a.json",
                    index.rows("Files", 0, ".json", "relativePath", true).first().fields[2].value,
                )
            }
        } finally {
            SQLiteDatabase.deleteDatabase(tmp)
        }
    }

    @Test
    fun jsonPrecision() = runBlocking {
        val doc = tools.scratch()
        try {
            doc.writeText(indentJson("""{"id":12345678901234567890123,"a":[{},true],"b":"a  b"}"""))
            assertTrue(doc.readText().contains("12345678901234567890123"))
            assertTrue(doc.readText().contains("a  b"))
            Link().call("validateJson", doc.path)
            doc.writeText("{invalid}")
            assertTrue(runCatching { Link().call("validateJson", doc.path) }.isFailure)
        } finally {
            doc.delete()
        }
    }
}
