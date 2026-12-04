plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // Lets one test run the recommender against the real /data files if they exist.
    systemProperty("repoDataDir", rootProject.file("data").absolutePath)
    // Recognition tests: real screenshots + labels, and a cache for the downloaded hero icons.
    systemProperty("testDataDir", rootProject.file("test-data").absolutePath)
    systemProperty("iconCacheDir", layout.buildDirectory.dir("icon-cache").get().asFile.absolutePath)
    systemProperty("replayDir", (findProperty("replayDir") ?: "").toString())
    testLogging { showStandardStreams = true }
}
