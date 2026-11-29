plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

kotlin {
    jvmToolchain(25)
}

dependencies {
    implementation(project(":core"))
    compileOnly(libs.paper.api)
}

val paperApi = libs.versions.paper.get()
val paperApiVersion = checkNotNull(Regex("(\\d+\\.\\d+(?:\\.\\d+)?)\\.build\\.[1-9]\\d*-stable").matchEntire(paperApi)) {
    "Expected a pinned stable Paper API version, got $paperApi"
}.groupValues[1]

tasks.processResources {
    val pluginVersion = project.version.toString()
    inputs.property("pluginVersion", pluginVersion)
    inputs.property("paperApiVersion", paperApiVersion)
    filesMatching("plugin.yml") {
        expand("pluginVersion" to pluginVersion, "paperApiVersion" to paperApiVersion)
    }
}

tasks.shadowJar {
    archiveFileName.set("ShareControl-Paper${paperApiVersion}.jar")
    filesMatching("META-INF/*.kotlin_module") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
}

tasks.jar {
    enabled = false
}

tasks.register<Exec>("verifyDevOnPaper") {
    group = "verification"
    description = "Loads the development JAR on each supported Paper version and checks startup and shutdown."
    val developmentVersion = project.version.toString()
    val pluginJar = tasks.shadowJar.flatMap { it.archiveFile }
    inputs.file(pluginJar)
    workingDir(rootProject.projectDir)
    commandLine("node", "scripts/release/check-paper.mjs", pluginJar.get().asFile, developmentVersion)
    doFirst {
        check(developmentVersion.endsWith("-dev")) { "Expected a development version, got $developmentVersion" }
    }
}
