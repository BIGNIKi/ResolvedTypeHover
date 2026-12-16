import java.util.Properties

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.bigniki"
version = "0.1.0-beta"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

val localSettings = Properties()
val localFile = file("local.properties")
if (localFile.exists()) {
    localFile.inputStream().use { localSettings.load(it) }
}

val ideaHome = providers.gradleProperty("ideaHome").orNull ?: localSettings.getProperty("ideaHome")

dependencies {
    intellijPlatform {
        if (ideaHome == null) {
            intellijIdea("2026.3.1")
        } else {
            local(ideaHome)
        }
        bundledPlugin("com.intellij.java")
    }
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "263.8311.190"
            untilBuild = "263.*"
        }
    }
}

val hoverTestJar by tasks.registering(Jar::class) {
    archiveClassifier = "hover-test"
    from(sourceSets.main.get().output)
    from(sourceSets.test.get().output.classesDirs)
    filesMatching("META-INF/plugin.xml") {
        filter { line: String ->
            line.replace(
                "</idea-plugin>",
                """
                <extensions defaultExtensionNs="com.intellij">
                    <appStarter id="hoverTest" implementation="io.github.bigniki.hover.HoverTest" internal="true"/>
                </extensions>
                </idea-plugin>
                """.trimIndent()
            )
        }
    }
}

val testJdk = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath }
val hoverTest by intellijPlatformTesting.runIde.registering {
    prepareSandboxTask {
        pluginJar = hoverTestJar.flatMap { it.archiveFile }
    }
    task {
        group = "verification"
        description = "Check Java hover return types inside an isolated headless IDE."
        args("hoverTest")
        systemProperty("java.awt.headless", "true")
        systemProperty("idea.is.headless", "true")
        systemProperty("idea.suppress.statistics.report", "true")
        systemProperty("hover.test.jdk", testJdk.get().asFile.absolutePath)
    }
}

tasks.test {
    // HoverTest starts an IDE through ApplicationStarter and is not a JUnit class.
    exclude("io/github/bigniki/hover/HoverTest*.class")
    dependsOn(hoverTest)
}
