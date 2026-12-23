plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "com.bscott.glasstv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bscott.glasstv"
        minSdk = 25          // Fire OS 6 (Fire TV Stick 4K) is Android 7.1 / API 25
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "2.1.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        // TMDB key comes from the TMDB_API_KEY GitHub secret (empty locally / in tests).
        val tmdbKey = (System.getenv("TMDB_API_KEY") ?: "").replace("\"", "").trim()
        buildConfigField("String", "TMDB_KEY", "\"$tmdbKey\"")
        // Wyzie Subs key from the WYZIE_API_KEY GitHub secret (Settings can override it on the TV).
        val wyzieKey = (System.getenv("WYZIE_API_KEY") ?: "").replace("\"", "").trim()
        buildConfigField("String", "WYZIE_KEY", "\"$wyzieKey\"")
        // In-app updates come from this repo's "latest" release.
        buildConfigField("String", "UPDATE_REPO", "\"${System.getenv("GITHUB_REPOSITORY") ?: "brandonscott1/iptv-player"}\"")
    }

    // Fixed sideload key so each new APK installs over the previous one.
    // Not a secret: it only signs this personal sideloaded app.
    signingConfigs {
        create("sideload") {
            storeFile = file("glasstv-sideload.keystore")
            storePassword = "android"
            keyAlias = "glasstv"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("sideload")
        }
        release {
            // Optimised build: R8 shrinks/optimises the code and the app isn't debuggable,
            // which makes Compose several times faster on a Fire Stick than the debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("sideload")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.ui.ExperimentalComposeUiApi",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.media3.common.util.UnstableApi",
        )
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
                it.testLogging {
                    events("failed", "skipped")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    showStandardStreams = false
                }
            }
        }
    }
    lint {
        abortOnError = false
        // Media3's UnstableApi is opted in project-wide (compiler flag); produceState assigns via `value =`.
        disable += setOf("UnsafeOptInUsageError", "ProduceStateDoesNotAssignValue")
        textReport = true
        xmlReport = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Installs the libraries' ahead-of-time compile profiles on sideloaded installs too.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("io.coil-kt:coil-compose:2.7.0")

    testImplementation("junit:junit:4.13.2")

    // Screenshot tests (Robolectric renders the real Compose UI on the JVM)
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.36.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.36.0")
    testImplementation("io.coil-kt:coil-test:2.7.0")
}
