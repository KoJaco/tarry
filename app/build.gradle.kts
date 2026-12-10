import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "me.tarry.app"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "me.tarry.app"
        minSdk = 29
        targetSdk = 37
        // Bump both for every Play upload (docs/release.md). The release workflow checks the tag is v<versionName>.
        versionCode = 2
        versionName = "1.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing comes only from CI secrets (AGENTS rule 10): the release workflow writes the upload key to a temp
    // file and sets these environment variables. Locally they are unset, so release builds stay unsigned.
    val uploadStoreFile = System.getenv("TARRY_UPLOAD_STORE_FILE")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (uploadStoreFile != null) {
            create("upload") {
                storeFile = file(uploadStoreFile)
                storePassword = System.getenv("TARRY_UPLOAD_STORE_PASSWORD")
                keyAlias = System.getenv("TARRY_UPLOAD_KEY_ALIAS")
                keyPassword = System.getenv("TARRY_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (uploadStoreFile != null) signingConfig = signingConfigs.getByName("upload")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Opt-in local replay of real traces: -Ptarry.replay=<dir of CSVs>
            providers.gradleProperty("tarry.replay").orNull?.let { dir -> it.systemProperty("tarry.replay", dir) }
            // Opt-in demo backup for marketing screenshots: -Ptarry.demo=today (or an ISO date). Writes app/build/demo/tarry-demo.json
            providers.gradleProperty("tarry.demo").orNull?.let { day -> it.systemProperty("tarry.demo", day) }
            it.testLogging.showStandardStreams = providers.gradleProperty("tarry.replay").isPresent || providers.gradleProperty("tarry.demo").isPresent
            // A hung test fails the build instead of stalling it for hours (a missing timeout once did).
            it.timeout.set(Duration.ofMinutes(10))
            // Robolectric reaches into JDK internals; required on JDK 17+ (we run JDK 25).
            it.jvmArgs(
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.util=ALL-UNNAMED",
                "--add-opens=java.base/java.nio=ALL-UNNAMED",
                "--enable-native-access=ALL-UNNAMED",
            )
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(project(":core-data"))
    implementation(project(":segmentation"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.location)
    implementation(libs.play.billing.ktx)
    implementation(libs.maplibre.android.sdk)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.truth)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.room.runtime)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}