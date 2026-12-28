import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinTopLevelExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

internal fun Project.catalogVersion(name: String): String =
    extensions.getByType<VersionCatalogsExtension>().named("libs").findVersion(name).get().requiredVersion

/** Compiled by the newest Kotlin, readable by apps on [kotlinCompat] and running on Java 8 bytecode. */
internal fun Project.configureKotlinCompat() {
    val compat = KotlinVersion.fromVersion(catalogVersion("kotlinCompat"))
    (extensions.getByName("kotlin") as KotlinTopLevelExtension).coreLibrariesVersion = catalogVersion("kotlinStdlib")
    tasks.withType<KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_1_8)
            apiVersion.set(compat)
            languageVersion.set(compat)
            // 1.9 is deprecated for new code, but it is what lets apps on Kotlin 1.9+ compile against us.
            freeCompilerArgs.add("-Xsuppress-version-warnings")
            optIn.add("io.imagekit.videoanalytics.InternalImageKitApi")
        }
    }
}
