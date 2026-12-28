plugins {
    id("imagekit.kotlin-library")
    id("imagekit.publish")
}

dependencies {
    testImplementation(libs.junit)
}

tasks.test {
    // The fixtures are shared with the TS and Swift cores and read in place.
    systemProperty("fixturesDir", rootDir.resolve("../video-analytics-core/test/fixtures").absolutePath)
    systemProperty("coreSourcesDir", projectDir.resolve("src/main/kotlin").absolutePath)
}
