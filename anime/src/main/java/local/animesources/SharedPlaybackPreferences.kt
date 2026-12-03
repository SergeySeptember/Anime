package local.animesources

import org.json.JSONArray
import org.json.JSONObject

/** Only explicit global choices are shared; device settings and account credentials stay local. */
internal data class SharedPlaybackPreferences(val players: Set<String>, val voices: Set<String>) {
    fun json() = JSONObject().put("players", JSONArray(players.sorted())).put("voices", JSONArray(voices.sorted()))

    companion object {
        fun parse(json: JSONObject): SharedPlaybackPreferences? {
            fun values(key: String): Set<String>? {
                val array = json.optJSONArray(key) ?: return null
                if (array.length() > 2000) return null
                val items = (0 until array.length()).map { array.opt(it) }
                if (items.any { it !is String || it.isBlank() || it.length > 120 }) return null
                return items.filterIsInstance<String>().toSet()
            }
            return SharedPlaybackPreferences(values("players") ?: return null, values("voices") ?: return null)
        }
    }
}
