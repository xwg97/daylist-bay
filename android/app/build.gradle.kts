plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.daylist.bay"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.daylist.bay"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "2.2.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    val releaseStorePath = System.getenv("DAYLIST_KEYSTORE_FILE")
    val hasReleaseKeystore = !releaseStorePath.isNullOrBlank() && file(releaseStorePath).exists()

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = System.getenv("DAYLIST_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("DAYLIST_KEY_ALIAS") ?: "daylist"
                keyPassword = System.getenv("DAYLIST_KEY_PASSWORD") ?: (System.getenv("DAYLIST_KEYSTORE_PASSWORD") ?: "")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".v2dev"
            versionNameSuffix = "-v2dev"
            resValue("string", "app_name", "日笺 v2")
            resValue("string", "widget_name", "日笺 v2 · 待办清单")
        }
        release {
            resValue("string", "app_name", "日笺")
            resValue("string", "widget_name", "日笺 · 待办清单")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        create("coexist") {
            initWith(getByName("release"))
            applicationIdSuffix = ".v2dev"
            versionNameSuffix = "-v2dev"
            resValue("string", "app_name", "日笺 v2")
            resValue("string", "widget_name", "日笺 v2 · 待办清单")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all {
            System.getProperty("daylist.sync.url")?.let { url ->
                it.systemProperty("daylist.sync.url", url)
            }
            System.getProperty("daylist.pair.qr.file")?.let { f ->
                it.systemProperty("daylist.pair.qr.file", f)
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Jetpack Glance for resizable OriginOS 7 home screen widget
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")

    // Room local-first database
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // WorkManager background sync
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // DataStore preferences
    implementation("androidx.datastore:datastore-preferences:1.1.2")

    // OkHttp for E2EE Relay (REST + WebSocket) and WebDAV
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Open-source ZXing QR scanner (zero Google Play Services dependency)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Unit & cross-platform interop tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
