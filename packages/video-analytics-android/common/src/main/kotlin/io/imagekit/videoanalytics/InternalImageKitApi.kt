package io.imagekit.videoanalytics

/**
 * Shared between the ImageKit analytics modules; not part of the public API and may change in any release.
 * Public only because Kotlin `internal` does not reach across modules.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Internal ImageKit analytics API; it may change in any release.",
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.TYPEALIAS,
)
annotation class InternalImageKitApi
