package dev.idev

import java.text.Normalizer

fun validFileName(name: String): Boolean = browserNameError(name, emptyList()) == null

/** Reject traversal, ambiguous components, accidental recursive moves and root mutations. */
fun checkedFileAction(action: String, dir: String, source: String, name: String): String {
    fun nfc(path: String) = Normalizer.normalize(path, Normalizer.Form.NFC)
    fun validPath(path: String) =
        path.startsWith('/') && path.drop(1).split('/').all(::validFileName)
    require(dir == "/" || validPath(dir)) { "Invalid destination folder." }
    val prefix = dir.trimEnd('/') + "/"
    when (action) {
        "delete" -> {
            require(name.isEmpty() && validPath(source) &&
                source.substringBeforeLast('/') == dir.trimEnd('/')) { "Select an item in this folder." }
            return source
        }
        "rename" -> {
            require(validPath(source) && !nfc(prefix).startsWith(nfc("$source/"), ignoreCase = true)) {
                "Choose a destination outside the item being moved."
            }
            require(!nfc(source).equals(nfc(prefix + name), ignoreCase = true)) { "Choose a different name." }
        }
        "mkdir", "create", "push" -> require(source.isEmpty()) { "Unexpected source." }
        else -> throw IllegalArgumentException("Invalid file action.")
    }
    require(validFileName(name)) { "Choose a valid file name." }
    return prefix + name
}
