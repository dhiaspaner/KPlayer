import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    jvm()

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        // outputModuleName decides the emitted script name, which index.html loads.
        // moduleName is an error as of Kotlin 2.2 and gone in 2.3.
        outputModuleName.set("sample")
        browser {
            commonWebpackConfig {
                outputFileName = "sample.js"
            }
        }
        binaries.executable()
    }

    listOf(
        iosX64(),
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {

            baseName = "SampleApp"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(dependencyNotation = project(path = ":studio"))
            implementation(dependencyNotation = project(path = ":core"))
            implementation(dependencyNotation = project(path = ":video"))
            implementation(dependencyNotation = project(path = ":session"))
            implementation(dependencyNotation = project(path = ":ui"))

            implementation(dependencyNotation = libs.compose.runtime)
            implementation(dependencyNotation = libs.compose.ui)
            implementation(dependencyNotation = libs.compose.foundation)
            implementation(dependencyNotation = libs.compose.material3)

            // Local-file picking on all five targets. Sample-only: the library
            // takes a MediaSource and never opens a dialog itself.
            implementation(dependencyNotation = libs.filekit.dialogs.compose)

//            implementation(libs.kmpnotifier.local)

        }

        androidMain.dependencies {
            implementation(dependencyNotation = libs.androidx.activity.compose)
        }

        jvmMain.dependencies {
            // The Skia/AWT desktop runtime. Not in the version catalog because the
            // artifact is OS-specific and the Compose plugin resolves it for the host.
            implementation(dependencyNotation = compose.desktop.currentOs)
        }
    }
}

android {
    namespace = "com.dhiachemingui.kplayer.sample"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.dhiachemingui.kplayer.sample"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.compileSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }


    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    dependencies {
        testImplementation(dependencyNotation = libs.junit)
        testImplementation(dependencyNotation = libs.robolectric)
    }
}

compose.desktop {
    application {
        mainClass = "com.dhiachemingui.kplayer.sample.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "KPlayer Studio"
            linux { packageName = "kplayer-studio" }
            packageVersion = "1.0.0"
        }
    }
}
