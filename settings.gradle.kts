pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}

rootProject.name = "SparkleeCore"

include("sparklee-api", "sparklee-core", "extensions:probe")
project(":extensions:probe").projectDir = file("extensions/probe")
