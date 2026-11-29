dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

rootProject.name = "ShareControl"
include(":core", ":paper")
project(":paper").projectDir = file("platforms/paper")
