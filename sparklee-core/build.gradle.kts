plugins {
    `java-library`
}

val paperApiVersion = providers.gradleProperty("paperApiVersion").get()

dependencies {
    implementation(project(":sparklee-api"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    // Tests need YamlConfiguration (and the scheduler return types in test
    // doubles) at runtime; the server still provides Paper API in production.
    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
}

// One jar for Paper and Folia: ship the sparklee-api classes inside the core
// jar. Extension jars do NOT bundle the API - their classloader parents to
// the copy loaded from this jar, so extension and core share one API.
tasks.jar {
    archiveFileName.set("SparkleeCore-${project.version}.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(
        project(":sparklee-api")
            .extensions
            .getByType<org.gradle.api.tasks.SourceSetContainer>()["main"]
            .output
    )
}

// plugin.yml version comes from gradle.properties, never hand-edited twice.
tasks.processResources {
    filesMatching("plugin.yml") {
        expand("version" to project.version.toString())
    }
}
