plugins {
    base
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.shadow) apply false
}

allprojects {
    group = "ru.h1karo.sharecontrol"
    version = "0.0.0-dev"
}
