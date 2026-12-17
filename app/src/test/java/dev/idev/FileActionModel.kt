package dev.idev

/** Exhaust all reachable directory snapshots, not just paths of some fixed length. */
object FileActionModel {
    private val dirs = listOf("/", "/nested")
    private val leaves = listOf("a", "B.txt", "é")
    private val invalid = listOf("", ".", "..", "a/b", "/b", "../a", "x\u0000y", "x\n", "a".repeat(256))
    private fun path(dir: String, leaf: String) = if (dir == "/") "/$leaf" else "$dir/$leaf"
    private val slots = dirs.flatMap { dir -> leaves.map { path(dir, it) } }.toSet()

    @JvmStatic
    fun main(args: Array<String>) {
        DocumentSearchModel.exhaustiveLiteralMatchesAndWrap()
        DocumentSearchModel.rejectsExcessiveGrowth()
        val seen = mutableSetOf<Set<String>>(emptySet())
        val queue = ArrayDeque<Set<String>>()
        queue.add(emptySet())
        var edges = 0

        fun reject(op: String, dir: String, src: String, name: String) {
            val result = runCatching { checkedFileAction(op, dir, src, name) }
            check(result.exceptionOrNull() is IllegalArgumentException) {
                "Unsafe or malformed request not rejected: $op $dir [$src] [$name]"
            }
        }

        for (dir in dirs) {
            for (name in invalid) {
                check(browserNameError(name, emptyList()) != null)
                for (op in listOf("create", "mkdir", "push", "rename")) {
                    reject(op, dir, if (op == "rename") "/old" else "", name)
                }
            }
            reject("unknown", dir, "", "a")
            reject("rename", "/e\u0301/sub", "/é", "moved")
            reject("rename", "/a/sub", "/a", "moved")
            reject("rename", dir, path(dir, "a"), "A")
            reject("create", dir, "/unexpected", "a")
            reject("delete", dir, "/", "")
            reject("delete", dir, if (dir == "/") "/nested/a" else "/a", "")
            reject("rename", dir, "/../a", "B.txt")
        }
        for (bad in listOf("relative", "/nested/..", "/a/./b", "/a//b")) {
            reject("create", bad, "", "a")
        }

        while (queue.isNotEmpty()) {
            val before = queue.removeFirst()
            fun step(op: String, dir: String, src: String, leaf: String) {
                val target = checkedFileAction(op, dir, src, leaf)
                val removing = op == "delete"
                check(target == if (removing) src else path(dir, leaf)) {
                    "$op in $dir with [$src] [$leaf] returned $target"
                }
                check(target in slots && (removing || target !in before))
                val after = if (removing) before - target else (before - src) + target
                val delta = when (op) {
                    "delete" -> -1
                    "rename" -> 0
                    else -> 1
                }
                check(after.size == before.size + delta)
                check((before - after) == if (src.isEmpty()) emptySet<String>() else setOf(src))
                check((after - before) == if (removing) emptySet<String>() else setOf(target))
                if (seen.add(after)) queue.add(after)
                edges++
            }

            for (dir in dirs) {
                val entries = leaves.filter { path(dir, it) in before }
                for (leaf in leaves) {
                    val occupied = leaf in entries
                    val alias = when (leaf) {
                        "a" -> "A"
                        "B.txt" -> "b.TXT"
                        else -> "e\u0301"
                    }
                    for (candidate in listOf(leaf, alias)) {
                        check((browserNameError(candidate, entries) != null) == occupied) {
                            "Collision decision for $candidate in $entries"
                        }
                    }
                    if (occupied) step("delete", dir, path(dir, leaf), "")
                    else {
                        for (op in listOf("create", "mkdir", "push")) step(op, dir, "", leaf)
                        for (src in before) step("rename", dir, src, leaf)
                    }
                }
            }
        }
        check(seen.size == 64 && edges == 1248)
        println("File actions: " + seen.size + " snapshots; $edges transitions verified")
    }
}
