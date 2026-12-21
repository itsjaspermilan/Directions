import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.directions"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.directions"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
        // The TomTom key lives in the git-ignored local.properties (or the TOMTOM_KEY env var), never in source.
        val tomtomKey = rootProject.file("local.properties").takeIf { it.exists() }?.readLines()
            ?.firstOrNull { it.startsWith("tomtom.key=") }?.substringAfter("=")?.trim() ?: System.getenv("TOMTOM_KEY") ?: ""
        buildConfigField("String", "TOMTOM_KEY", "\"$tomtomKey\"")
    }

    signingConfigs {
        // Shared local key (outside the repo) so debug and release builds update each other in place.
        val props = Properties()
        val propsFile = File(System.getProperty("user.home"), "Developer/tools/signing.properties")
        if (propsFile.exists()) propsFile.inputStream().use { props.load(it) }
        if (props.isNotEmpty()) create("local") {
            storeFile = file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            signingConfigs.findByName("local")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("local") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/io.netty.versions.properties")
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")

    implementation("androidx.car.app:app:1.7.0")
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    val brouter = "v1.7.9"
    implementation("com.github.abrensch.brouter:brouter-core:$brouter")
    implementation("com.github.abrensch.brouter:brouter-mapaccess:$brouter")
    implementation("com.github.abrensch.brouter:brouter-expressions:$brouter")
    implementation("com.github.abrensch.brouter:brouter-codec:$brouter")
    implementation("com.github.abrensch.brouter:brouter-util:$brouter")
}
