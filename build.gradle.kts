plugins {
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlinMultiplatform) apply  false
    alias(libs.plugins.vanniktech.mavenPublish) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.dokka)
}

// Aggregates the per-module API docs published below into one site.
// `./gradlew :dokkaGenerate` outputs the combined HTML to build/dokka/html.
dokka {
    moduleName.set("kplayer")
}

dependencies {
    dokka(dependencyNotation = project(path = ":core"))
    dokka(dependencyNotation = project(path = ":session"))
    dokka(dependencyNotation = project(path = ":audio"))
    dokka(dependencyNotation = project(path = ":video"))
    dokka(dependencyNotation = project(path = ":state-machine"))
    dokka(dependencyNotation = project(path = ":ui"))
}
