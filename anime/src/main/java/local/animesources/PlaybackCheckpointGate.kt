package local.animesources

/** Compare local player samples, not the synchronized record which another device may advance. */
internal class PlaybackCheckpointGate {
    private data class Sample(val position: Long, val duration: Long, val ended: Boolean)
    private var last: Sample? = null

    fun changed(position: Long, duration: Long, ended: Boolean): Boolean {
        if (position !in 1..MAX_VIDEO_MS || duration !in 1..MAX_VIDEO_MS) return false
        val sample = Sample(position, duration, ended)
        // Decoder/audio clocks can settle a few milliseconds after pause. Such drift is
        // not a new viewing action and must not overwrite progress from another device.
        if (last?.let { it.ended == ended && kotlin.math.abs(it.position - position) < 1000 } == true) return false
        last = sample
        return true
    }
}
