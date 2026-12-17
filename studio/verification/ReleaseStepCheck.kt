package dev.idev.studio

fun main() {
    val steps = enumValues<ReleaseStep>()
    for (mask in 0..31) {
        fun flag(bit: Int) = mask and (1 shl bit) != 0
        val expected = when (mask) {
            in 16..31 -> ReleaseStep.Working
            10, 11, 14, 15 -> ReleaseStep.Install
            8, 9, 12, 13 -> ReleaseStep.Export
            4, 5, 6, 7 -> ReleaseStep.Sign
            1, 3 -> ReleaseStep.Build
            else -> ReleaseStep.Setup
        }
        check(releaseStep(flag(4), flag(3), flag(2), flag(1), flag(0)) == expected) { "mask=$mask" }
    }
    check(steps.all { it.title.isNotBlank() && it.hint.isNotBlank() })
    println("Verified all 32 release guide inputs.")
}
