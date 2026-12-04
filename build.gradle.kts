plugins {
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.kotlin.jvm") version "2.2.21"
}

group = "de.ftpstudio"
version = "26.12.024"

dependencies {
    // Android Studio is based on the IntelliJ Platform. Compile against its 2025.3 baseline.
    intellijPlatform {
        intellijIdea("2025.3.4")
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
    implementation("commons-net:commons-net:3.12.0")
    implementation("com.hierynomus:sshj:0.41.2")
}

kotlin {
    jvmToolchain(21)
    // Use JVM interface defaults instead of generating legacy delegation methods.
    compilerOptions { jvmDefault.set(org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY) }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "251"
            untilBuild = "263.*"
        }
    }
}
