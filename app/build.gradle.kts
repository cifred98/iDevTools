plugins {
    id("com.android.application") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
}
val releaseNumber = providers.gradleProperty("releaseNumber").orElse("0").get().toInt()
require(releaseNumber in 0..999999)

val nightlyBuild = providers.gradleProperty("nightly").isPresent
val experimentalBuild = providers.gradleProperty("experimental").isPresent
require(!experimentalBuild || (!nightlyBuild && !providers.gradleProperty("studioPreview").isPresent)) {
    "Experimental builds cannot target Nightly or Studio Preview."
}
val buildVersion = providers.gradleProperty("buildVersion").orElse(
    if (experimentalBuild) "2.0.0-experimental.$releaseNumber" else "2.0.$releaseNumber"
)
android {
    namespace = "dev.idev"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.idevice.location"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        minSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        targetSdk = 37
        versionCode = 20000 + releaseNumber
        versionName = buildVersion.get()
        manifestPlaceholders["appLabel"] = if (nightlyBuild) "iDevTools Nightly" else "iDevTools"
    }
    buildTypes {
        release {
            if (nightlyBuild) applicationIdSuffix = ".nightly"
            if (experimentalBuild) {
                applicationIdSuffix = ".experimental"
                manifestPlaceholders["appLabel"] = "iDevTools Experimental"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        // Studio executes its ARM64 tools from the extracted native library directory.
        keepDebugSymbols += "**/*.so"
    }
    sourceSets["main"].jniLibs.srcDir(rootProject.file("build/studio/pack/lib"))
    sourceSets["main"].assets.srcDir(rootProject.file("build/studio/pack/assets"))
    buildFeatures { compose = true }
}
// Keep the development sandbox and its private caches separate from production upgrades.
val studioTests = providers.gradleProperty("studioTests").isPresent
androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) {
    it.applicationId.set(if (studioTests) "dev.idev.sandbox" else "dev.idev")
}

dependencies {
    implementation(project(":studio"))
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.material:material-icons-extended-android:1.7.8")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.02.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
}

// An optimized, non-debuggable preview that updates only the development install.
if (providers.gradleProperty("studioPreview").isPresent) {
    androidComponents.onVariants(androidComponents.selector().withBuildType("release")) {
        it.applicationId.set("dev.idev")
    }
}
