plugins {
    `java-library`
}

dependencies {
    // Compile against the API and Paper; bundle neither. The core's
    // classloader parents this jar and provides both at runtime.
    compileOnly(project(":sparklee-api"))
    compileOnly("io.papermc.paper:paper-api:${providers.gradleProperty("paperApiVersion").get()}")
}
