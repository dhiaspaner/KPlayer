import com.android.build.api.dsl.androidLibrary
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.vanniktech.mavenPublish)
    alias(libs.plugins.dokka)
}

group = "com.dhiachemingui.kplayer"
version = "0.0.0"

// Picked up automatically by mavenPublishing's default javadocJar detection
// (MavenPublishBaseExtension.defaultJavaDocOption) since this module never
// calls configure() itself.
dokka {
    moduleName.set("kplayer-audio")
}

kotlin {
    jvm()
    androidLibrary {
        namespace = "com.dhiachemingui.kplayer.audio"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        withJava()
        withHostTestBuilder {}.configure {}
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }

        compilations.configureEach {
            compilerOptions.configure {
                jvmTarget.set(JvmTarget.JVM_11)
            }
        }
    }

    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    iosX64()
    iosArm64()
    iosSimulatorArm64()

    targets.withType<KotlinNativeTarget>().configureEach {
        // KVO on AVPlayer's `rate` / `status` / `playbackLikelyToKeepUp` needs the
        // NSKeyValueObserving category, which isn't in the default Foundation bindings.
        compilations["main"].cinterops {
            create("audiokvo") {
                defFile(
                    file = project.file(
                        "src/nativeInterop/cinterop/nskeyvalueobserving.def"
                    )
                )
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            // api, not implementation: MediaPlayer, MediaSource and PlaybackState
            // appear in this module's public signatures (AudioPlayer(),
            // AbstractAudioPlayer), so consumers need them on the compile classpath.
            api(dependencyNotation = project(path = ":core"))

            // api as well, and for the same reason: AudioPlayer() takes an
            // InterruptionConfig and an AudioSessionMode and returns the
            // KMediaManager that owns them. :session api-exposes :core, so this
            // line alone would suffice — both are named because both are used
            // directly, and a reader should not have to know which module holds
            // which type.
            api(dependencyNotation = project(path = ":session"))

            implementation(dependencyNotation = project(path = ":state-machine"))

            // api: AudioPlayer exposes StateFlow / SharedFlow in its public signature.
            api(dependencyNotation = libs.kotlin.coroutines.core)
        }

        androidMain.dependencies {
            implementation(dependencyNotation = libs.media3.exoplayer)
        }

        getByName("androidDeviceTest").dependencies {
            implementation(dependencyNotation = "androidx.test:runner:1.7.0")
            implementation(dependencyNotation = "androidx.test.ext:junit:1.3.0")
        }

        jvmMain.dependencies {
            implementation(dependencyNotation = libs.gstreamer)
        }

        commonTest.dependencies {
            implementation(dependencyNotation = libs.kotlin.test)
            implementation(dependencyNotation = libs.kotlin.coroutines.test)
        }
    }
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()
    coordinates(groupId = group.toString(), artifactId = "audio", version = version.toString())

    pom {
        name = "kplayer-audio"
        description = "Audio playback backends — ExoPlayer on Android, AVPlayer on iOS."
        inceptionYear = "2024"
        url = "https://github.com/dhiaspaner/kplayer"

        licenses {
            license {
                name = "The Apache License, Version 2.0"
                url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                distribution = "https://www.apache.org/licenses/LICENSE-2.0.txt"
            }
        }

        developers {
            developer {
                id = "dhiaspaner"
                name = "Dhia Chemingui"
                url = "https://github.com/dhiaspaner"
                email = "dhia.cheminguid@gmail.com"
            }
        }

        scm {
            url = "https://github.com/dhiaspaner/kplayer"
            connection = "scm:git:git://github.com/dhiaspaner/kplayer.git"
            developerConnection = "scm:git:ssh://git@github.com/dhiaspaner/kplayer.git"
        }
    }
}