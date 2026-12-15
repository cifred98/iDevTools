package dev.idev

import android.database.sqlite.SQLiteDatabase
import java.io.File

private val hashName = Regex("[0-9a-fA-F]{40}")

fun File.backupEntry(hash: String): File {
    require(hashName.matches(hash))
    return File(File(this, hash.take(2)), hash)
}

// Work only on the synthetic, app-private workspace. Never modify a picked backup.
fun filterWorkspace(dir: File, cancel: File) {
    SQLiteDatabase.openDatabase(File(dir, "Manifest.db").path, null, SQLiteDatabase.OPEN_READWRITE)
        .use { db ->
            db.execSQL("PRAGMA trusted_schema=OFF")
            db.execSQL("CREATE TEMP TABLE omitted (id TEXT PRIMARY KEY)")
            db.beginTransaction()
            try {
                db.compileStatement("INSERT OR IGNORE INTO omitted VALUES(?)").use { skip ->
                    db.rawQuery("SELECT fileID,domain,relativePath FROM Files WHERE flags=1", null)
                        .use { rows ->
                            while (rows.moveToNext()) {
                                if (cancel.exists()) error("Cancelled")
                                val hash = rows.getString(0)
                                val file = dir.backupEntry(hash)
                                val domain = rows.getString(1)
                                val path = rows.getString(2)
                                if (
                                    !file.isFile ||
                                        file.length() == 0L ||
                                        domain == "CameraRollDomain" ||
                                        domain == "MediaDomain" ||
                                        media(path) ||
                                        path.startsWith("Media/DCIM/")
                                ) {
                                    if (file.exists()) check(file.delete())
                                    skip.bindString(1, hash)
                                    skip.executeInsert()
                                }
                            }
                        }
                }
                db.execSQL("DELETE FROM Files WHERE fileID IN (SELECT id FROM omitted)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
}

data class BackupMeter(val done: Long, val estimate: Long, val fraction: Float?) {
    companion object {
        fun parse(text: String): BackupMeter? {
            val parts = text.split(" ").map { it.toLongOrNull() ?: return null }
            if (parts.size != 3 || parts[0] <= 0) return null
            val (received, total, percent) = parts
            val fraction =
                when {
                    percent > 0 -> percent / 10000f
                    total > received -> received.toFloat() / total
                    else -> null
                }
            return BackupMeter(
                received,
                total.takeIf { it > received } ?: 0L,
                fraction?.coerceAtMost(.99f),
            )
        }
    }
}

fun File.cachedDevice(): File? {
    if (!File(this, "ready").isFile) return null
    val device = File(this, "transfer").listFiles()?.singleOrNull { it.isDirectory } ?: return null
    return device.takeIf { File(it, "Manifest.db").isFile && File(it, "Manifest.plist").isFile }
}
