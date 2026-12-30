package local.animesources

/** Resolve once against the selected stream's duration, not a different edition's saved duration. */
internal class PlaybackResumeGate(savedPosition: Long) {
    val savedPosition = savedPosition.coerceIn(0, MAX_VIDEO_MS)
    var pending = true
        private set

    fun resolve(duration: Long): Long? {
        if (!pending || duration !in 1..MAX_VIDEO_MS) return null
        pending = false
        return savedPosition.takeIf { it < duration } ?: 0L
    }
}
