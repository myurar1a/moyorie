plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "io.github.myurar1a.moyorie.impl.updater.github"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:updater"))
    // OkHttp / serialization are added in Phase 5 together with the
    // updater implementation that uses them.
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
