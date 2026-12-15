plugins {
    id("com.android.library") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
}
android {
    namespace = "dev.idev.studio"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = 34
    }
    buildFeatures { compose = true }
}
tasks.named("preBuild") {
    doFirst {
        check(rootProject.file("build/studio/pack/lib/arm64-v8a/libswift-frontend.so").exists()) {
            "Run bash studio/prepare.sh before building iDevTools"
        }
    }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core:1.18.0")
}
