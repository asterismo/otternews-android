import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // OpenPGP para abrir y escribir lo mismo que «gpg --symmetric», sin GnuPG ni otra app.
    implementation("org.bouncycastle:bcpg-jdk18on:1.81")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // Sin esto Gradle daría por buena una corrida anterior aunque cambie el servidor.
    inputs.property("nntpd", providers.environmentVariable("NNTPD_PORT").orElse(""))
    inputs.property("respaldo", providers.environmentVariable("RESPALDO").orElse(""))
}
