package dev.idev.studio

internal enum class ReleaseStep(val title: String, val hint: String) {
    Install("4. Install or export", "Install on the paired iPhone or save the signed IPA."),
    Export("4. Export or connect an iPhone", "The package is signed. Export it now, or pair an iPhone to install it."),
    Sign("3. Sign your build", "Use an Apple development identity and a profile for this app. Only sign apps you own or are authorized to distribute."),
    Build("2. Build your project", "In Source, open or edit your files, then build. Editing source can invalidate an earlier build."),
    Setup("1. Set up the SDK", "Choose the SDK before building your project."),
    Working("Working…", "Wait for the current Studio task to finish."),
}

internal fun releaseStep(
    busy: Boolean,
    signed: Boolean,
    built: Boolean,
    paired: Boolean,
    sdkReady: Boolean,
): ReleaseStep = when {
    busy -> ReleaseStep.Working
    signed -> if (paired) ReleaseStep.Install else ReleaseStep.Export
    built -> ReleaseStep.Sign
    sdkReady -> ReleaseStep.Build
    else -> ReleaseStep.Setup
}
