import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The client ID lives in local.properties (not checked in): spotify.clientId=...
val spotifyClientId: String = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
        .asText.orNull?.let { load(it.reader()) }
}.getProperty("spotify.clientId", "").trim()

/** Empty if the source was downloaded without its Git history. */
fun git(vararg args: String): String = providers.exec {
    commandLine("git", *args)
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim()

android {
    namespace = "onl.schick.dogear"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "onl.schick.dogear"
        minSdk = 33
        targetSdk = 37
        // Grows with every commit; Android rejects updates with a lower number.
        versionCode = git("rev-list", "--count", "HEAD").toIntOrNull() ?: 1
        // The tag, followed by commit count and hash if the build is not exactly the tagged commit.
        versionName = git("describe", "--tags", "--always", "--dirty").removePrefix("v").ifEmpty { "unknown" }

        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
    }

    buildTypes {
        release {
            // R8 limited to some packages broke Kotlin class access: IllegalAccessError at launch.
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    // Spotify publishes App Remote only as a file: https://github.com/spotify/android-sdk/releases
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation(libs.gson) // required by App Remote
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.media3.session)
    testImplementation(libs.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)
}