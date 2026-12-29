// Solo se usa con «./gradlew -p news test»: prueba el protocolo sin el SDK de Android.
// Desde la raíz, Gradle ignora este archivo.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.1.0"
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "news"
