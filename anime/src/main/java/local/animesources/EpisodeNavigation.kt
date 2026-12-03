package local.animesources

internal fun jumpEpisode(text: String, numbers: List<Int>): Int? =
    text.trim().toIntOrNull()?.takeIf { it in 1..10000 && it in numbers }

internal fun episodePageStart(numbers: List<Int>, selected: Int, size: Int = 16): Int {
    require(size in 1..64)
    if (numbers.isEmpty()) return 0
    val index = numbers.indexOfFirst { it >= selected }.takeIf { it >= 0 } ?: numbers.lastIndex
    return index / size * size
}
