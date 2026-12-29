import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

// Read Google Maps API key for play flavor only; never fail foss builds when absent.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use(::load)
    }
}
val playMapsApiKey: String = localProperties.getProperty("MAPS_API_KEY")
    ?: System.getenv("MAPS_API_KEY")
    ?: ""

val baseApplicationId = "io.github.myurar1a.moyorie"
val disabledFlavorKeys = setOf(
    "playStandardDirect",
    "playPrivilegedStore",
    "fossPrivilegedStore",
)
val variantApplicationIds = mapOf(
    "playStandardStore" to baseApplicationId,
    "fossStandardStore" to "$baseApplicationId.foss",
    "fossStandardDirect" to "$baseApplicationId.foss.direct",
    "playPrivilegedDirect" to "$baseApplicationId.privileged",
    "fossPrivilegedDirect" to "$baseApplicationId.foss.privileged",
)

android {
    namespace = baseApplicationId
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = baseApplicationId
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-alpha"
    }

    flavorDimensions += listOf("distribution", "privilege", "updater")

    productFlavors {
        create("play") {
            dimension = "distribution"
            manifestPlaceholders["MAPS_API_KEY"] = playMapsApiKey
        }
        create("foss") {
            dimension = "distribution"
        }
        create("standard") {
            dimension = "privilege"
        }
        create("privileged") {
            dimension = "privilege"
        }
        create("store") {
            dimension = "updater"
        }
        create("direct") {
            dimension = "updater"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            // Required for 16KB memory page-size alignment (MapLibre Native 11.13.x+).
            useLegacyPackaging = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    beforeVariants { builder ->
        val flavors = builder.productFlavors.toMap()
        val key = buildString {
            append(flavors["distribution"].orEmpty())
            append(flavors["privilege"].orEmpty().replaceFirstChar(Char::uppercase))
            append(flavors["updater"].orEmpty().replaceFirstChar(Char::uppercase))
        }
        if (key in disabledFlavorKeys) {
            builder.enable = false
        }
    }

    onVariants { variant ->
        val flavors = variant.productFlavors.toMap()
        val key = buildString {
            append(flavors["distribution"].orEmpty())
            append(flavors["privilege"].orEmpty().replaceFirstChar(Char::uppercase))
            append(flavors["updater"].orEmpty().replaceFirstChar(Char::uppercase))
        }
        variantApplicationIds[key]?.let { appId ->
            variant.applicationId.set(appId)
        }
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:database"))
    implementation(project(":core:network"))
    implementation(project(":core:engine"))
    implementation(project(":core:location"))
    implementation(project(":core:map"))
    implementation(project(":core:privilege"))
    implementation(project(":core:updater"))

    implementation(project(":feature:tracking"))
    implementation(project(":feature:home"))
    implementation(project(":feature:records"))
    implementation(project(":feature:settings"))

    // Physically isolated flavor implementations (zero if-branch mixing).
    "playImplementation"(project(":impl:location-play"))
    "playImplementation"(project(":impl:map-play"))
    "privilegedImplementation"(project(":impl:privilege-privileged"))
    "directImplementation"(project(":impl:updater-github"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
