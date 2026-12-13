plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "id.vamos.agent"
    compileSdk = 34

    defaultConfig {
        applicationId = "id.vamos.agent"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "0.4.5"
        // arm64 only: Tor + IPtProxy Go runtimes per ABI would double the
        // APK past 60 MB; arm64 covers phones from ~2019 onward.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    // Multi-profile WebView isolation (ProfileStore / MULTI_PROFILE, since 1.9.0).
    implementation("androidx.webkit:webkit:1.12.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Embedded Tor (Guardian Project, BSD-3): Vamos VPN tunnel.
    // TorService broadcasts status via LocalBroadcastManager; excluding it
    // crashed the app with NoClassDefFoundError the moment VPN was tapped.
    implementation("info.guardianproject:tor-android:0.4.8.22")
    implementation("androidx.localbroadcastmanager:localbroadcastmanager:1.1.0")
    implementation("info.guardianproject:jtorctl:0.4.5.7")
    // Pluggable transports (obfs4/snowflake bridges) for networks that
    // block direct Tor bootstrap, e.g. Indonesian mobile ISPs.
    implementation("com.netzarchitekten:IPtProxy:4.2.2")

    testImplementation("junit:junit:4.13.2")
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:2.0.20")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.0.20")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.0.20")
    }
}
