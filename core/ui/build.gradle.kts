plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.myurar1a.moyorie.core.ui"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Shared settings/map UI components. Depends on core:model only
    // (plus Compose) so both feature:settings and feature:home can use
    // them without pulling in map/database code.
    api(project(":core:model"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    // Align transitive lifecycle/activity/core versions with the catalog
    // for the unit-test runtime classpath (Compose UI otherwise pulls
    // older lifecycle 2.9.x / savedstate 1.3.2 transitively).
    testImplementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.androidx.activity.compose)
    testImplementation(libs.androidx.core.ktx)
}
