plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val appVersionName = "3.0.7"
val appVersionCode = 42

android {
    namespace = "com.nexa.tube"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.nexa.tube"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        create("release") {
            // CI provides a keystore through environment variables; local builds
            // fall back to the debug key so `assembleRelease` always works.
            val ks = System.getenv("NEXATUBE_KEYSTORE")
            if (ks != null && file(ks).exists()) {
                storeFile = file(ks)
                storePassword = System.getenv("NEXATUBE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("NEXATUBE_KEY_ALIAS")
                keyPassword = System.getenv("NEXATUBE_KEY_PASSWORD")
            } else {
                val dbg = signingConfigs.getByName("debug")
                storeFile = dbg.storeFile
                storePassword = dbg.storePassword
                keyAlias = dbg.keyAlias
                keyPassword = dbg.keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/*.kotlin_module") } }
    androidResources { generateLocaleConfig = false }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    // Liquid Glass background blur (Apache-2.0)
    implementation("dev.chrisbanes.haze:haze-android:1.0.2")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // installs the bundled baseline profile (src/main/baseline-prof.txt) so startup / scrolling are AOT-compiled
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 1.0.7 Google sign-in: consistent browser identity (client hints) + no embedded-app X-Requested-With header
    implementation("androidx.webkit:webkit:1.12.1")
    // LAME MP3 encoder (pure-Java port, LGPL 2.1) for "download as MP3".
    implementation("de.sciss:jump3r:1.0.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // 1.0.6 icon check (OfflineTest): pure-Java WebP reader for javax.imageio (tests only, not in the APK)
    testImplementation("com.twelvemonkeys.imageio:imageio-webp:3.12.0")
}
