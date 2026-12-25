import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "dev.phoneagent.app"
    compileSdk { version = release(36) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "dev.phoneagent.app"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // A text that exists in one language only is a bug here.
        error += listOf("MissingTranslation", "ExtraTranslation")
        disable += "UseKtx"
    }
    // Lets plain unit tests pass over android.util.Log.
    testOptions { unitTests.isReturnDefaultValues = true }
    // The language can be changed in the app, so every install needs all of them.
    bundle { language { enableSplit = false } }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":ui"))
    implementation(libs.androidx.activity.compose)

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
    testImplementation(libs.coroutines.test)
}
