plugins {
    id("imagekit.android-library")
    id("imagekit.publish")
}

android {
    namespace = "io.imagekit.videoanalytics.exoplayer2"
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
    }
}

val exoplayer2 = libs.versions.exoplayer2.get()
val exoplayer2Test = providers.gradleProperty("exoplayer2TestVersion").getOrElse(exoplayer2)

dependencies {
    api(project(":common"))
    compileOnly("${libs.exoplayer2.core.get().module}:$exoplayer2")

    testImplementation("${libs.exoplayer2.core.get().module}:$exoplayer2Test")
    testImplementation("${libs.exoplayer2.testutils.get().module}:$exoplayer2Test")
    testImplementation("${libs.exoplayer2.robolectricutils.get().module}:$exoplayer2Test")
    testImplementation(libs.robolectric)
    testImplementation(libs.junit)
}
