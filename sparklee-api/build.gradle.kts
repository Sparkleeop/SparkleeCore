plugins {
    `java-library`
}

dependencies {
    // Provided by the server at runtime; compile against Paper 26.1+.
    compileOnly("io.papermc.paper:paper-api:${providers.gradleProperty("paperApiVersion").get()}")
}
