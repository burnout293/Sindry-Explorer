import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The signing key never lives in the repository. Locally it is described by
// keystore.properties (ignored by git); on GitHub Actions, by secrets.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}

fun signing(name: String, env: String): String? =
    keystoreProperties.getProperty(name) ?: System.getenv(env)?.takeIf { it.isNotBlank() }

android {
    namespace = "io.github.burnout293.explorer"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.burnout293.explorer"
        minSdk = 26
        targetSdk = 36
        versionCode = 9
        versionName = "1.4.0"
    }

    signingConfigs {
        val store = signing("storeFile", "KEYSTORE_FILE")
        if (store != null) {
            create("release") {
                storeFile = rootProject.file(store)
                storePassword = signing("storePassword", "KEYSTORE_PASSWORD")
                keyAlias = signing("keyAlias", "KEY_ALIAS")
                keyPassword = signing("keyPassword", "KEY_PASSWORD") ?: storePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // What each version brings, also shown by the page of the updates.
    sourceSets.getByName("main").assets.srcDir(rootProject.file("nouveautes"))

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        localeFilters += listOf("fr")
    }

    packaging {
        resources.excludes += listOf("META-INF/{AL2.0,LGPL2.1,DEPENDENCIES,LICENSE*,NOTICE*,INDEX.LIST}", "META-INF/versions/**")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.junrar)
    implementation(libs.zip4j)
    implementation(libs.smbj)
    implementation(libs.dcerpc)
    implementation(libs.jsch)
    implementation(libs.commons.net)
    implementation(libs.okhttp)
    implementation(libs.zxing)
    runtimeOnly(libs.slf4j.nop)
    implementation(libs.media3.exoplayer)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}

// The tests handle names with accents, whatever the language of the machine.
tasks.withType<Test>().configureEach { environment("LC_ALL", "C.UTF-8") }
