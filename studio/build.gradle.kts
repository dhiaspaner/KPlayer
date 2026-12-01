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
            implementation(project(":audio"))
            implementation(project(":video"))
            implementation(project(":ui"))
            implementation(libs.filekit.dialogs.compose)
            implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.9.6")
            api(libs.compose.runtime)
            api(libs.compose.ui)
            implementation(libs.compose.resources)
            api(libs.compose.foundation)
            implementation(libs.compose.ui.tooling.preview)
        }
        androidMain.dependencies {
            implementation(libs.compose.ui.tooling)
            implementation(libs.androidx.activity.compose)
        }
        jvmMain.dependencies { implementation(compose.desktop.currentOs) }
        jvmTest.dependencies { implementation(libs.compose.ui.test.junit4) }
        commonTest.dependencies { implementation(libs.kotlin.test) }
    }
}
compose.desktop.application { mainClass = "designsystem.gallery.MainKt" }

compose.resources { packageOfResClass = "designsystem.gallery.resources" }

val studioJvm = kotlin.targets.getByName<org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget>("jvm").compilations.getByName("main")
tasks.register<JavaExec>("runStudio") {
    group = "application"
    description = "Open KPlayer Studio"
    classpath(studioJvm.output.allOutputs, studioJvm.runtimeDependencyFiles)
    mainClass.set("studio.MainKt")
}

tasks.named<Test>("jvmTest") {
    inputs.property("nativePlayback", providers.environmentVariable("STUDIO_NATIVE_TEST").orElse(""))
    inputs.property("networkPlayback", providers.environmentVariable("STUDIO_NETWORK_TEST").orElse(""))
}
