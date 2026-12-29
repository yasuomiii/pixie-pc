import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.compose") version "2.3.21"
    kotlin("plugin.serialization") version "2.3.21"
    id("com.google.devtools.ksp") version "2.3.15"
    id("org.jetbrains.compose") version "1.12.2"
}

val build = System.getenv("GITHUB_RUN_NUMBER") ?: "0"
val appVersion = "1.0.$build"

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            listOf(
                "androidx.compose.animation.ExperimentalSharedTransitionApi", "androidx.compose.foundation.ExperimentalFoundationApi",
                "androidx.compose.material3.ExperimentalMaterial3Api", "androidx.compose.foundation.layout.ExperimentalLayoutApi",
                "androidx.compose.animation.ExperimentalAnimationApi", "androidx.compose.ui.ExperimentalComposeUiApi", "androidx.compose.ui.text.ExperimentalTextApi",
            ).map { "-opt-in=$it" },
        )
    }
    sourceSets["main"].kotlin.srcDir("src/main/compat")
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.12.0-alpha03")
    implementation("org.jetbrains.androidx.navigation:navigation-compose:2.10.0-rc01")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.room:room-runtime:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.sqlite:sqlite-bundled:2.6.2")
    implementation("dev.chrisbanes.haze:haze:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("org.apache.pdfbox:pdfbox:2.0.34")
    implementation("net.java.dev.jna:jna-platform:5.17.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    environment("PIXIE_DATEN", layout.buildDirectory.dir("testdaten").get().asFile.path)
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; events("failed") }
}

compose.desktop {
    application {
        mainClass = "app.pixie.pc.MainKt"
        jvmArgs("-Xmx1500m", "-Dfile.encoding=UTF-8", "-Dpixie.version=$appVersion")
        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = "Pixie"
            packageVersion = appVersion
            description = "Pixie, dein eigener KI-Agent"
            vendor = "Pixie"
            includeAllModules = true
            // Der Rechenteil für KI-Modelle ohne Internet, siehe native/bauen-windows.ps1
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources-pc"))
            windows {
                iconFile.set(project.file("src/main/icons/pixie.ico"))
                perUserInstall = true
                shortcut = true
                menu = true
                menuGroup = "Pixie"
                // Diese Kennung nie ändern: Daran erkennt Windows, dass es ein Update ist.
                upgradeUuid = "7d0c3f0e-6b7a-4c55-9a51-3f3f0c1f5a27"
            }
        }
    }
}
