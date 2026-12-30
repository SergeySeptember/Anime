package local.animesources

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class NewRelease(val title: LibraryTitle, val maximum: Int)
internal fun hasNewRelease(tracked: Boolean, seen: Int, released: Int?): Boolean = tracked && released != null && released > seen

internal fun releaseVoiceScope(voices: Set<String>): String = voices.map(::voiceIdentity).distinct().sorted().joinToString("|")

internal fun preferredReleaseNumber(options: List<EpisodeOption>, voices: Set<String>): Int? {
    if (voices.isEmpty()) return options.maxOfOrNull(EpisodeOption::number)
    val studios = options.map { voiceIdentity(it.voice) }.distinct()
    val matches = voices.mapNotNull { preferredNormalizedVoice(voiceIdentity(it), studios) }.toSet()
    return options.filter { voiceIdentity(it.voice) in matches }.maxOfOrNull(EpisodeOption::number)
}

internal object ReleaseMonitor {
    private const val JOB = 801
    private const val CHANNEL = "new-episodes"
    private val worker = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    private fun prefs(context: Context) = context.getSharedPreferences("release-checks", Context.MODE_PRIVATE)

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB) == null) scheduler.schedule(JobInfo.Builder(JOB,
            ComponentName(context, ReleaseJobService::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(15 * 60_000L).setPersisted(true).build())
    }

    fun count(context: Context, ref: TitleRef): Int? {
        val state = prefs(context)
        val scope = releaseVoiceScope(PlaybackPreferences(context).selectedVoices)
        if (state.getString("voiceScope:${ref.id}", "") != scope) return null
        return state.getInt("count:${ref.id}", 0).takeIf { it > 0 }
    }
    fun updates(context: Context): List<NewRelease> = LibraryStore.get(context).titles().mapNotNull { title ->
        val count = count(context, title.ref)
        if (hasNewRelease(title.tracked, title.seenEpisodes, count)) NewRelease(title, checkNotNull(count)) else null
    }.sortedBy { it.title.ref.name.lowercase() }

    /** Checks are shared by Home, Library and the background job; failures keep the last good count. */
    fun check(context: Context, finished: (() -> Unit)? = null, changed: (() -> Unit)? = null) {
        val application = context.applicationContext
        if (!running.compareAndSet(false, true)) { finished?.let { main.post(it) }; return }
        worker.execute {
            var updated = false
            try {
                val state = prefs(application)
                val store = LibraryStore.get(application)
                val now = System.currentTimeMillis()
                val voices = PlaybackPreferences(application).selectedVoices
                val scope = releaseVoiceScope(voices)
                for (title in store.titles().filter(LibraryTitle::tracked)) {
                    val ref = title.ref
                    val checked = state.getLong("checked:${ref.id}", 0)
                    val oldScope = state.getString("voiceScope:${ref.id}", "")
                    if (oldScope == scope && now - checked in 0 until 120_000) continue
                    if (oldScope != scope) acknowledge(application, ref)
                    val released = CatalogMetadata.entry(ref).refs.mapNotNull { source ->
                        runCatching {
                            val index = EpisodeIndex.load(application, source)
                            when {
                                index.incomplete -> null
                                voices.isEmpty() -> index.numbers.lastOrNull() ?: index.reported
                                source.source == AnimeSource.YummyAnime -> preferredReleaseNumber(index.options, voices) ?: title.seenEpisodes
                                else -> {
                                    // AnimeLIB publishes the teams on the episode endpoint, not in its index.
                                    index.numbers.asReversed().asSequence().filter { it > title.seenEpisodes }
                                        .firstOrNull { number -> preferredReleaseNumber(index.forEpisode(source, number), voices) != null }
                                        ?: title.seenEpisodes
                                }
                            }
                        }.getOrNull()
                    }.maxOrNull()
                    if (scope != releaseVoiceScope(PlaybackPreferences(application).selectedVoices)) continue
                    state.edit().putLong("checked:${ref.id}", now).apply()
                    if (released == null) continue
                    if (oldScope != scope || state.getInt("count:${ref.id}", 0) != released) updated = true
                    state.edit().putInt("count:${ref.id}", released).putString("voiceScope:${ref.id}", scope).apply()
                    val current = store.title(ref)
                    val notified = if (state.getString("notifiedScope:${ref.id}", "") == scope)
                        state.getInt("notified:${ref.id}", current.seenEpisodes) else current.seenEpisodes
                    if (hasNewRelease(current.tracked, current.seenEpisodes, released) &&
                        released > notified && notify(application, current, released)) {
                        state.edit().putInt("notified:${ref.id}", released).putString("notifiedScope:${ref.id}", scope).apply()
                    }
                }
            } finally {
                running.set(false)
                main.post { if (updated) changed?.invoke(); finished?.invoke() }
            }
        }
    }

    fun acknowledge(context: Context, ref: TitleRef) {
        context.getSystemService(NotificationManager::class.java).cancel(ref.id, 1)
    }

    private fun notify(context: Context, title: LibraryTitle, count: Int): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.release_channel), NotificationManager.IMPORTANCE_DEFAULT))
        if (!manager.areNotificationsEnabled()) return false
        val intent = Intent(context, TitleActivity::class.java).putTitleRefs(title.ref, CatalogMetadata.entry(title.ref).refs)
            .setAction("release:${title.ref.id}")
        val pending = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(title.ref.id, 1, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.anime_notification)
            .setContentTitle(title.ref.name).setContentText(context.getString(R.string.new_episode_badge, count))
            .setContentIntent(pending).setAutoCancel(true).build())
        return true
    }
}

class ReleaseJobService : JobService() {
    private var active: JobParameters? = null
    override fun onStartJob(params: JobParameters): Boolean {
        active = params
        ReleaseMonitor.check(this, finished = { if (active === params) { active = null; jobFinished(params, false) } })
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { active = null; return true }
}
