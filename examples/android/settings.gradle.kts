pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "VideoAnalyticsDemo"
include(":app")

// Builds the SDK from this working copy instead of Maven.
includeBuild("../../packages/video-analytics-android") {
    dependencySubstitution {
        substitute(module("io.imagekit:video-analytics-exoplayer2")).using(project(":exoplayer2"))
    }
}
