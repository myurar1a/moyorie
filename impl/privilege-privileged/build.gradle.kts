plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

android {
    namespace = "io.github.myurar1a.moyorie.impl.privilege.privileged"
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
    api(project(":core:privilege"))
    // libsu / Shizuku are added in Phase 5 together with the code using
    // them; unused dependencies would still ship classes and manifest
    // components (e.g. ShizukuProvider) in privileged variants.
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
}
