package io.imagekit.videoanalytics.core

import kotlin.random.Random

private const val BASE36_DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"

/** `Math.random().toString(36).slice(2, 2 + count)`. */
internal fun randomBase36(count: Int): String =
    String(CharArray(count) { BASE36_DIGITS[Random.nextInt(36)] })

/** `Date.now()`. */
internal fun dateNowMs(): Long = System.currentTimeMillis()

fun randomId(): String = "${dateNowMs()}-${randomBase36(9)}"

fun createPlayerInstanceId(): String = randomId()

/** One per view. */
fun createPlaybackId(): String = randomId()

fun createEventId(): String = randomId()
