package local.animesources

internal val playbackProviders = listOf("AnimeLIB", "Kodik", "CVH")

/** Old/shared selections may contain a removed provider; it must not affect current choices. */
internal fun supportedPlayerChoices(values: Iterable<String>): Set<String> = values.mapNotNull { value ->
    playbackProviders.firstOrNull { it.equals(value, ignoreCase = true) }
}.toSet()

/** Empty provider denotes a directly published video file. */
internal fun supportedPlaybackProvider(value: String): Boolean = value.isEmpty() || value in playbackProviders
