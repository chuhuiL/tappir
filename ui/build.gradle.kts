import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
}

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    android {
        namespace = "app.tappir.ui"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 30
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        // Compose resources reach the APK only with this switch on.
        androidResources { enable = true }
    }

    // The framework that the Xcode project embeds. It contains :core as well.
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "TappirShared"
            isStatic = true
            export(project(":core"))
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.resources)
            // Blur and bent light behind the glass, Apache-2.0.
            implementation(libs.haze)
            implementation(libs.haze.glass)
            // The back key and the back swipe, on both phones.
            implementation("org.jetbrains.compose.ui:ui-backhandler:${libs.versions.compose.multiplatform.get()}")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
        }
        jvmMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.coroutines.swing)
        }
    }
}

compose.desktop {
    application { mainClass = "app.tappir.ui.DesktopKt" }
}

compose.resources { packageOfResClass = "app.tappir.ui.resources" }

// The picture tests take most of the time, and there are four classes of them.
tasks.withType<Test>().configureEach { maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4) }

// GitHub gives each of them a computer of its own: -Ptappir.pictures=Large draws only LargePicturesTest, and
// -Ptappir.withoutPictures=Large runs everything else. So a new class is never forgotten, it runs with the rest.
fun classes(name: String) = providers.gradleProperty(name).orNull.orEmpty().split(",").filter { it.isNotBlank() }.map { "*.${it}PicturesTest" }
val only = classes("tappir.pictures")
val without = classes("tappir.withoutPictures")
tasks.withType<Test>().configureEach {
    only.forEach { filter.includeTestsMatching(it) }
    without.forEach { filter.excludeTestsMatching(it) }
}
