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

tasks.processResources {
    val pluginVersion = project.version.toString()
    val paperApi = libs.versions.paper.get()
    val paperApiVersion = checkNotNull(Regex("(\\d+\\.\\d+(?:\\.\\d+)?)\\.build\\.[1-9]\\d*-stable").matchEntire(paperApi)) {
        "Expected a pinned stable Paper API version, got $paperApi"
    }.groupValues[1]
    inputs.property("pluginVersion", pluginVersion)
    inputs.property("paperApiVersion", paperApiVersion)
    filesMatching("plugin.yml") {
        expand("pluginVersion" to pluginVersion, "paperApiVersion" to paperApiVersion)
    }
}

tasks.shadowJar {
    archiveFileName.set("ShareControl-Paper.jar")
    filesMatching("META-INF/*.kotlin_module") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
}

tasks.jar {
    enabled = false
}
