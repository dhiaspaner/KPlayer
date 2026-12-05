import com.android.build.api.dsl.androidLibrary

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvm()
    androidLibrary {
        namespace = "studio.designsystem"
        androidResources.enable = true
        withDeviceTestBuilder {}.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
    iosX64()
    iosArm64()
    iosSimulatorArm64()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }

    sourceSets {
        commonMain.dependencies {
            implementation(dependencyNotation = project(path = ":audio"))
            implementation(dependencyNotation = project(path = ":video"))
            implementation(dependencyNotation = project(path = ":ui"))
            implementation(dependencyNotation = libs.filekit.dialogs.compose)
            implementation(dependencyNotation = "org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.9.6")
            api(dependencyNotation = libs.compose.runtime)
            api(dependencyNotation = libs.compose.ui)
            implementation(dependencyNotation = libs.compose.resources)
            api(dependencyNotation = libs.compose.foundation)
            implementation(dependencyNotation = libs.compose.ui.tooling.preview)
        }
        getByName("androidDeviceTest").dependencies {
            implementation(dependencyNotation = "androidx.test:runner:1.7.0")
            implementation(dependencyNotation = "androidx.test.ext:junit:1.3.0")
        }
        androidMain.dependencies {
            implementation(dependencyNotation = libs.compose.ui.tooling)
            implementation(dependencyNotation = libs.androidx.activity.compose)
        }
        jvmMain.dependencies { implementation(dependencyNotation = compose.desktop.currentOs) }
        jvmTest.dependencies {
            implementation(dependencyNotation = libs.compose.ui.test.junit4)
            implementation(dependencyNotation = libs.kotlin.coroutines.test)
        }
        commonTest.dependencies { implementation(dependencyNotation = libs.kotlin.test) }
    }
}
compose.desktop.application { mainClass = "studio.MainKt" }

compose.resources { packageOfResClass = "designsystem.gallery.resources" }

val studioJvm = kotlin.targets.getByName<org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget>(name = "jvm").compilations.getByName("main")
tasks.register<JavaExec>(name = "runStudio") {
    group = "application"
    description = "Open KPlayer Studio"
    classpath(studioJvm.output.allOutputs, studioJvm.runtimeDependencyFiles)
    mainClass.set("studio.MainKt")
}

tasks.named<Test>(name = "jvmTest") {
    inputs.property("nativePlayback", providers.environmentVariable("STUDIO_NATIVE_TEST").orElse(""))
    inputs.property("networkPlayback", providers.environmentVariable("STUDIO_NETWORK_TEST").orElse(""))
}
