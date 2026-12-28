plugins {
    id("com.vanniktech.maven.publish")
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = false)
    // Maven Central needs signed artifacts; without a key, publishToMavenLocal still works for local checks.
    if (providers.gradleProperty("signingInMemoryKey").isPresent) {
        signAllPublications()
    }

    coordinates(property("GROUP").toString(), "video-analytics-${project.name}", property("VERSION_NAME").toString())

    pom {
        name.set("ImageKit Video Analytics (${project.name})")
        description.set("Playback analytics for ExoPlayer, reported to your ImageKit dashboard.")
        url.set("https://github.com/imagekit-developer/imagekit-video-player/tree/main/packages/video-analytics-android")
        licenses {
            license {
                name.set("Apache-2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0")
            }
        }
        developers {
            developer {
                name.set("Image Kit")
                email.set("developer@imagekit.io")
            }
        }
        scm {
            connection.set("scm:git:git://github.com/imagekit-developer/imagekit-video-player.git")
            developerConnection.set("scm:git:ssh://git@github.com/imagekit-developer/imagekit-video-player.git")
            url.set("https://github.com/imagekit-developer/imagekit-video-player")
        }
    }
}
