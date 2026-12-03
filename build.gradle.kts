plugins {
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.kotlin.jvm") version "2.2.21"
}

group = "de.ftpstudio"
version = "0.3.17"

dependencies {
    // Android Studio is based on the IntelliJ Platform. Compile against its 2025.3 baseline.
    intellijPlatform { intellijIdea("2025.3.4") }
    implementation("commons-net:commons-net:3.12.0")
    implementation("com.hierynomus:sshj:0.41.2")
}

kotlin { jvmToolchain(21) }

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "251"
            untilBuild = "263.*"
        }
    }
}
