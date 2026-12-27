package dev.idev

enum class Choice {
    CONNECT,
    ASK,
    IGNORE,
}

fun choose(active: String?, candidate: String, usb: Boolean, explicit: Boolean): Choice =
    when {
        active == candidate -> Choice.CONNECT
        active == null && (usb || explicit) -> Choice.CONNECT
        usb || explicit -> Choice.ASK
        else -> Choice.IGNORE
    }

/** Repeat an immutable route in both directions. Indices advance only after an
 * acknowledged update; a reconnect replays the last acknowledged point without
 * consuming a step or changing direction. Journey can be a lazy list. */
class Route(val points: List<String>) {
    init {
        require(points.isNotEmpty())
    }

    var next = 0
        private set

    var returning = false
        private set

    var stopped = false
        private set

    private var lastConfirmed = -1
    private var replay = false

    /** Seconds elapsed in the current leg, not the lifetime of the loop. */
    val legElapsed: Int
        get() = if (lastConfirmed < 0) 0 else if (returning) points.lastIndex - lastConfirmed else lastConfirmed

    fun current() = if (stopped) null else points.getOrNull(if (replay) lastConfirmed else next)

    fun accepted() {
        if (stopped) return
        if (replay) {
            replay = false
            return
        }
        lastConfirmed = next
        if (points.size == 1) return
        when (next) {
            points.lastIndex -> returning = true
            0 -> returning = false
        }
        next += if (returning) -1 else 1
    }

    fun reconnect() {
        if (!stopped && lastConfirmed >= 0) replay = true
    }

    fun stop() {
        stopped = true
    }
}

// USB HID keyboard page, US layout. Reject unsupported text before sending any key.
fun keyStrokes(text: String): List<List<Int>> {
    require(text.length in 1..100)
    val plain = "1234567890-= [];',./"
    val shifted = "!@#\$%^&*()_+ {}:\"<>?"
    val codes = (30..39).toList() + listOf(45, 46, 44, 47, 48, 51, 52, 54, 55, 56)
    return text.map { ch ->
        when (ch) {
            in 'a'..'z' -> listOf(ch - 'a' + 4, 0)
            in 'A'..'Z' -> listOf(ch - 'A' + 4, 1)
            in plain -> listOf(codes[plain.indexOf(ch)], 0)
            in shifted -> listOf(codes[shifted.indexOf(ch)], 1)
            else -> throw IllegalArgumentException("Unsupported keyboard character")
        }
    }
}

enum class Phase {
    DOWN,
    MOVE,
    UP,
}

data class Pointer(val session: String, val x: Int, val y: Int, val phase: Phase)

class TouchQueue {
    private val pending = ArrayDeque<Pointer>()
    private var active: String? = null

    fun offer(p: Pointer) {
        if (p.phase == Phase.DOWN) {
            if (active != null || pending.size >= 8) return
            active = p.session
        } else if (active != p.session) return
        if (p.phase == Phase.MOVE && pending.lastOrNull()?.phase == Phase.MOVE) pending.removeLast()
        if (p.phase == Phase.UP) active = null
        pending.addLast(p)
    }

    fun clear() {
        pending.clear()
        active = null
    }

    fun next() = pending.removeFirstOrNull()
}

fun validDeviceIp(value: String): Boolean {
    val parts = value.split('.')
    return parts.size == 4 && parts.all {
        it.length in 1..3 && it.all { c -> c in '0'..'9' } &&
            (it.length == 1 || it.first() != '0') && it.toInt() <= 255
    } && parts.first().toInt() in 1..223 && parts.first() != "127"
}

fun networkOptions(custom: String?, nearby: Collection<String>) =
    (listOfNotNull(custom) + nearby).distinct()
