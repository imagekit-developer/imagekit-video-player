package io.imagekit.videoanalytics.core

/** Analytics ingest endpoint. */
const val ANALYTICS_INGEST_URL = "https://edge.vexio.io/b"

const val ANALYTICS_FLUSH_INTERVAL_MS = 5000.0

const val ANALYTICS_MAX_BATCH_SIZE = 50

const val ANALYTICS_TIMEUPDATE_THROTTLE_MS = 2000.0

/** Stalls shorter than this (e.g. the blip right after a seek) are not rebuffers. */
const val ANALYTICS_MIN_REBUFFER_MS = 250.0

/** How often the playhead is read while playing, besides native `timeupdate`s. */
const val ANALYTICS_PLAYHEAD_TICK_MS = 100.0

/** Longest gap between native `timeupdate`s while playing (HTML spec: 15–250 ms); caps the time estimated at a seek. */
const val ANALYTICS_MAX_TIMEUPDATE_GAP_MS = 250.0

/** Conservative ceiling on final GET URL bytes. */
const val ANALYTICS_URL_SAFE_LIMIT_BYTES = 4000

/**
 * Raw-JSON byte threshold that triggers a `size_limit` flush before another event is enqueued.
 * Sized so that after gzip + base64url expansion the final URL stays under [ANALYTICS_URL_SAFE_LIMIT_BYTES].
 */
const val ANALYTICS_RAW_JSON_FLUSH_THRESHOLD = 6000

/**
 * Session inactivity timeout. After this much wall-clock time without a meaningful
 * user signal (play / seeking / load_start), the next user action rotates session_id
 * and starts a new view marked `is_resumed_playback = true`. 60 min is the common industry default.
 */
const val ANALYTICS_SESSION_INACTIVITY_TIMEOUT_MS = 60.0 * 60 * 1000

/** Hard maximum session age. Even with continuous activity the session rotates after 24 h. */
const val ANALYTICS_SESSION_MAX_AGE_MS = 24.0 * 60 * 60 * 1000

/**
 * Minimum interval between storage activity touches. Bounds storage-write churn while
 * playing; expiry is checked at every meaningful signal so the actual rotation happens
 * close to (but never before) the inactivity window.
 */
const val ANALYTICS_SESSION_ACTIVITY_THROTTLE_MS = 10.0 * 60 * 1000
