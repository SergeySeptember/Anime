package local.animesources

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.util.UUID

internal class LibraryStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "anime-library.db", null, 1) {

    private val preferences = context.getSharedPreferences("anime-library", Context.MODE_PRIVATE)
    private val writer: String = preferences.getString("writer", null) ?: UUID.randomUUID().toString().also {
        preferences.edit().putString("writer", it).apply()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE records (
              key TEXT PRIMARY KEY NOT NULL,
              body TEXT NOT NULL,
              changed_at INTEGER NOT NULL,
              writer TEXT NOT NULL,
              pending INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE sync_state (id INTEGER PRIMARY KEY CHECK (id = 1), cursor INTEGER NOT NULL)")
        db.execSQL("INSERT INTO sync_state VALUES (1, 0)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized fun unsupportedNames(): List<String> =
        readableDatabase.rawQuery("SELECT body FROM records", null).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) runCatching {
                    val ref = JSONObject(cursor.getString(0)).optJSONObject("ref") ?: return@runCatching
                    if (AnimeSource.entries.none { it.name == ref.optString("source") })
                        ref.optString("name").takeIf(String::isNotBlank)?.let(::add)
                }
            }.toList()
        }

    @Synchronized fun rebindUnsupported(refs: List<TitleRef>) {
        if (refs.isEmpty()) return
        val changes = readableDatabase.rawQuery("SELECT key, body FROM records", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val replacement = runCatching { rebindUnsupportedReference(JSONObject(cursor.getString(1)), refs) }.getOrNull()
                    if (replacement != null) add(cursor.getString(0) to replacement)
                }
            }
        }
        changes.forEach { (key, value) -> change(key, value) }
    }

    @Synchronized fun title(ref: TitleRef): LibraryTitle =
        record("t:${ref.id}")?.let { LibraryTitle.parse(JSONObject(it.body)) } ?: LibraryTitle(ref)

    @Synchronized fun titles(): List<LibraryTitle> =
        records("t:%").mapNotNull { LibraryTitle.parse(JSONObject(it.body)) }

    @Synchronized fun episode(ref: TitleRef, number: Int): EpisodeProgress =
        record("e:${ref.id}:$number")?.let { EpisodeProgress.parse(JSONObject(it.body)) } ?: EpisodeProgress(ref, number)

    @Synchronized fun episodes(ref: TitleRef? = null): List<EpisodeProgress> =
        records(if (ref == null) "e:%" else "e:${ref.id}:%").mapNotNull { EpisodeProgress.parse(JSONObject(it.body)) }

    @Synchronized fun setStatus(ref: TitleRef, status: LibraryStatus?) {
        updateTitle(title(ref).copy(ref = ref, status = status))
    }

    @Synchronized fun track(ref: TitleRef, tracked: Boolean, baseline: Int) {
        val current = title(ref)
        updateTitle(current.copy(ref = ref, tracked = tracked, seenEpisodes = maxOf(current.seenEpisodes, baseline)))
    }

    @Synchronized fun markSeen(ref: TitleRef, number: Int) {
        val current = title(ref)
        if (current.tracked && number > current.seenEpisodes) updateTitle(current.copy(seenEpisodes = number))
    }

    @Synchronized fun markWatched(ref: TitleRef, number: Int, watched: Boolean) {
        updateEpisode(episode(ref, number).copy(watched = watched))
    }

    @Synchronized fun checkpoint(
        ref: TitleRef, number: Int, page: String, position: Long, duration: Long, ended: Boolean, variant: String = ""
    ): Boolean {
        if (position !in 1..MAX_VIDEO_MS || duration !in 1..MAX_VIDEO_MS || number !in 1..10000) return false
        val stablePage = stablePlaybackPage(ref, page)
        val current = episode(ref, number)
        val watched = current.watched || ended
        if (current.positionMs == position && current.watched == watched && current.pageUrl == stablePage &&
            current.ref == ref && current.durationMs == duration && current.variant == variant) return false
        updateEpisode(EpisodeProgress(ref, number, position, duration, System.currentTimeMillis(), watched, stablePage, variant))
        return true
    }

    @Synchronized fun pending(): List<LibraryUpdate> =
        readableDatabase.rawQuery(
            "SELECT key, body, changed_at, writer FROM records WHERE pending = 1 ORDER BY changed_at", null
        ).use { it.readUpdates() }.filter { LibraryUpdate.read(it.json()) != null }.take(40)

    @Synchronized fun prepareSync(identity: String) {
        if (preferences.getString("syncProfile", null) == identity) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE sync_state SET cursor = 0 WHERE id = 1")
            db.execSQL("UPDATE records SET pending = 1")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        preferences.edit().putString("syncProfile", identity).commit()
    }

    @Synchronized fun cursor(): Long =
        readableDatabase.rawQuery("SELECT cursor FROM sync_state WHERE id = 1", null).use {
            it.moveToFirst()
            it.getLong(0)
        }

    @Synchronized fun capturePlaybackPreferences(context: Context) {
        val state = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
        if (listOf("selectedPlayers", "selectedVoices", "preferredPlayer", "preferredVoice").none(state::contains)) return
        val preferences = PlaybackPreferences(context)
        change("p:playback", SharedPlaybackPreferences(preferences.selectedPlayers, preferences.selectedVoices).json())
    }

    @Synchronized fun setPlaybackChoices(context: Context, players: Set<String>? = null, voices: Set<String>? = null) {
        val edit = context.getSharedPreferences("playback", Context.MODE_PRIVATE).edit()
        players?.let(::supportedPlayerChoices)?.let { edit.putStringSet("selectedPlayers", it).putString("preferredPlayer", it.sorted().firstOrNull().orEmpty()) }
        voices?.let { edit.putStringSet("selectedVoices", it.toSet()).putString("preferredVoice", it.sorted().firstOrNull().orEmpty()) }
        edit.apply()
        capturePlaybackPreferences(context)
    }

    @Synchronized fun applyPlaybackPreferences(context: Context) {
        val shared = record("p:playback")?.let { SharedPlaybackPreferences.parse(JSONObject(it.body)) } ?: return
        val players = supportedPlayerChoices(shared.players)
        context.getSharedPreferences("playback", Context.MODE_PRIVATE).edit()
            .putStringSet("selectedPlayers", players).putString("preferredPlayer", players.sorted().firstOrNull().orEmpty())
            .putStringSet("selectedVoices", shared.voices).putString("preferredVoice", shared.voices.sorted().firstOrNull().orEmpty()).apply()
    }

    @Synchronized fun merge(sent: List<LibraryUpdate>, received: List<LibraryUpdate>, newCursor: Long, context: Context? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (remote in received) {
                val local = record(remote.key)
                if (local == null || remote.isAfter(local)) write(remote, false)
            }
            for (acknowledged in sent) {
                db.execSQL("UPDATE records SET pending = 0 WHERE key = ? AND changed_at = ? AND writer = ?",
                    arrayOf<Any>(acknowledged.key, acknowledged.changedAt, acknowledged.writer))
            }
            db.execSQL("UPDATE sync_state SET cursor = MAX(cursor, ?) WHERE id = 1", arrayOf(newCursor))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (context != null) applyPlaybackPreferences(context)
    }

    private fun updateTitle(title: LibraryTitle) = change("t:${title.ref.id}", title.json())

    private fun updateEpisode(episode: EpisodeProgress) = change("e:${episode.ref.id}:${episode.number}", episode.json())

    private fun change(key: String, json: JSONObject) {
        val old = record(key)
        val body = json.toString()
        if (old?.body == body) return
        val version = maxOf(System.currentTimeMillis(), (old?.changedAt ?: 0) + 1)
        write(LibraryUpdate(key, body, version, writer), true)
    }

    private fun write(update: LibraryUpdate, pending: Boolean) {
        writableDatabase.insertWithOnConflict("records", null, ContentValues().apply {
            put("key", update.key)
            put("body", update.body)
            put("changed_at", update.changedAt)
            put("writer", update.writer)
            put("pending", if (pending) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun record(key: String): LibraryUpdate? =
        readableDatabase.rawQuery(
            "SELECT key, body, changed_at, writer FROM records WHERE key = ?", arrayOf(key)
        ).use { if (it.moveToFirst()) it.readUpdate() else null }

    private fun records(pattern: String): List<LibraryUpdate> =
        readableDatabase.rawQuery(
            "SELECT key, body, changed_at, writer FROM records WHERE key LIKE ?", arrayOf(pattern)
        ).use { it.readUpdates() }

    private fun Cursor.readUpdates() = buildList { while (moveToNext()) add(readUpdate()) }
    private fun Cursor.readUpdate() = LibraryUpdate(getString(0), getString(1), getLong(2), getString(3))

    companion object {
        @Volatile private var instance: LibraryStore? = null

        fun get(context: Context): LibraryStore = instance ?: synchronized(this) {
            instance ?: LibraryStore(context.applicationContext).also { instance = it }
        }
    }
}
