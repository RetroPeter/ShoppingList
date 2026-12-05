import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Static version file for local builds; -P flags from CI override it.
val versionFile = Properties().apply {
    file("version.properties").inputStream().use { load(it) }
}
val appVersionName = (findProperty("VERSION_NAME") as? String)
    ?: versionFile.getProperty("VERSION_NAME")
val appVersionCode = ((findProperty("VERSION_CODE") as? String)
    ?: versionFile.getProperty("VERSION_CODE")).toInt()

android {
    namespace = "com.retropeter.shoppinglist"
    // 37 is required by the pinned Compose 1.12.x / AndroidX versions.
    // targetSdk stays at 35 on purpose: raising it opts into new runtime
    // behavior, which is a separate decision.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.retropeter.shoppinglist"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    buildFeatures {
        compose = true
    }

    // Languages from the values-* folders (default locale in
    // res/resources.properties): Android 13+ then offers the app language
    // in the system settings, independent of the system language.
    androidResources {
        generateLocaleConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Google-encrypted dependency list in the APK signing block: some app stores
    // reject it (unreadable blob), and it serves only the Play Console.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        // The release build is minified: R8 shrinks and optimizes
        // it. Libraries bring their own keep rules (kotlinx.serialization,
        // OkHttp, Ktor); the app's own are in proguard-rules.pro.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Optional local test builds. CI builds unsigned and then signs
            // with the release key (ci/sign-apk.sh).
            if (providers.gradleProperty("signWithDebugKey").isPresent) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.ktor:ktor-client-core:3.5.2")
    // OkHttp, not CIO: OkHttp uses the platform TLS; CIO has its own TLS
    // stack without HTTP/2.
    implementation("io.ktor:ktor-client-okhttp:3.5.2")
    implementation("io.ktor:ktor-client-content-negotiation:3.5.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
    // Drag and drop in the item list (Apache-2.0).
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    // QR code for the share link (encoder only, no scanner).
    implementation("com.google.zxing:core:3.5.4")
    // EXIF orientation of picked and downloaded photos (the platform
    // android.media.ExifInterface has known bugs on older Android versions).
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("io.ktor:ktor-client-mock:3.5.2")
}
