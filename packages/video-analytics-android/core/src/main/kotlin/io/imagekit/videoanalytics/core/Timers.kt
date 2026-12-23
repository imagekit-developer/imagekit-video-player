package io.imagekit.videoanalytics.core

/** Runs `fn` every `everyMs` until the returned function is called. */
fun scheduleRepeating(clock: AnalyticsClock, fn: () -> Unit, everyMs: Double): () -> Unit {
    val loop = RepeatingLoop(clock, fn, everyMs)
    loop.next()
    return { loop.cancelNext() }
}

private class RepeatingLoop(
    private val clock: AnalyticsClock,
    private val fn: () -> Unit,
    private val everyMs: Double,
) {
    var cancelNext: () -> Unit = {}

    fun next() {
        cancelNext = clock.schedule({
            // Scheduled first so `fn` can stop the loop.
            next()
            fn()
        }, everyMs)
    }
}
