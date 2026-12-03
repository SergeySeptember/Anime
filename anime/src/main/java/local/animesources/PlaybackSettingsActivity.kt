package local.animesources

import android.app.Activity
import android.app.AlertDialog
import android.content.ContextWrapper
import android.os.Bundle
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowManager
import java.util.concurrent.Executors

class PlaybackSettingsActivity : Activity() {
    private lateinit var panel: PlaybackSettingsPanel

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        panel = PlaybackSettingsPanel(this)
        val content = libraryContent()
        content.append(panel.content)
    }

    override fun onResume() { super.onResume(); panel.resume() }
    override fun onPause() { panel.pause(); super.onPause() }
    override fun onDestroy() { panel.close(); super.onDestroy() }
}

internal class PlaybackSettingsPanel(private val activity: Activity) : ContextWrapper(activity), CatalogPanel {
    override val content = column()
    private val preferences by lazy { PlaybackPreferences(this) }
    private lateinit var player: Button
    private lateinit var voice: Button
    private lateinit var playerSelections: LinearLayout
    private lateinit var voiceSelections: LinearLayout
    private data class AccountControls(val status: TextView, val verify: Button)
    private val accounts = mutableMapOf<AnimeSource, AccountControls>()
    private val checking = mutableSetOf<AnimeSource>()
    private val feedback = mutableMapOf<AnimeSource, String>()
    private val worker = Executors.newFixedThreadPool(2)
    private var closed = false
    private var visible = false
    private var shownPreferences: Pair<Set<String>, Set<String>>? = null
    private val syncUpdated: () -> Unit = {
        if (visible && shownPreferences != (preferences.selectedPlayers to preferences.selectedVoices)) refresh()
    }
    private var dialog: AlertDialog? = null

    init {
        if (!isTablet) content.append(label(getString(R.string.settings), 28f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
        player = cinemaButton("") { choosePlayer() }
        voice = cinemaButton("Все озвучки · выбрать из справочника") { chooseVoice() }
        val layout = LinearLayout(this).apply { orientation = if (if (isTablet) isTabletWide else resources.configuration.screenWidthDp >= 700) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val left = column()
        val right = column()
        if (layout.orientation == LinearLayout.HORIZONTAL) {
            layout.addView(left, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginEnd = dp(28) })
            layout.addView(right, LinearLayout.LayoutParams(0, wrap, 1f))
        } else { layout.append(left); layout.append(right, 22) }
        left.append(label("Предпочтительные плееры", 17f))
        playerSelections = column().also { left.append(it) }
        left.append(label("Выбранные варианты идут первыми. Остальные остаются доступны.", 11f).apply { setTextColor(MUTED) })
        left.append(label("Предпочтительная озвучка", 17f), 22)
        voiceSelections = column().also { left.append(it) }
        left.append(voice)
        right.append(label("Аккаунты источников", 17f))
        content.append(layout, 22)
        for (site in AnimeSource.entries) {
            val block = column().apply { background = surface(PANEL); setPadding(dp(14), dp(10), dp(14), dp(10)) }
            val status = label("", 11f).apply { setTextColor(MUTED) }
            val login = cinemaButton("Аккаунт") {
                feedback.remove(site)
                startActivity(if (site == AnimeSource.AnimeLib) android.content.Intent(activity, AnimeLibLoginActivity::class.java)
                    else android.content.Intent(activity, SourceLoginActivity::class.java).putExtra("source", site.name))
            }
            val verify = cinemaButton("Проверить автовход") { verify(site) }
            accounts[site] = AccountControls(status, verify)
            block.append(label(site.label, 15f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
            block.append(status)
            block.append(cinemaActions(login, verify))
            right.append(block, 12)
        }
        right.append(cinemaButton(getString(R.string.network)) {
            activity.startActivity(android.content.Intent(activity, CatalogActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(OPEN_SECTION, 3))
        }, 18)
        refresh()
        worker.execute { runCatching { VoiceDirectory.refresh(this) } }
    }

    override fun resume() { visible = true; LibrarySync.observe(syncUpdated); feedback.clear(); refresh() }

    private fun verify(site: AnimeSource) {
        if (!checking.add(site)) return
        refresh()
        worker.execute {
            val result = runCatching { if (site == AnimeSource.AnimeLib) AnimeLibAccount.verifySession() else SourceAccounts.verifySession(site) }
            activity.runOnUiThread {
                if (closed || activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                checking.remove(site)
                feedback[site] = result.fold(
                    onSuccess = { getString(if (it) R.string.account_site_verified else R.string.account_site_expired, site.label) },
                    onFailure = { getString(R.string.account_site_unavailable, site.label) })
                if (result.getOrDefault(false)) EpisodeIndex.clear()
                refresh()
            }
        }
    }

    private fun refresh() {
        shownPreferences = preferences.selectedPlayers to preferences.selectedVoices
        player.text = getString(R.string.preferred_player, selectionLabel(preferences.selectedPlayers))
        fun chips(box: LinearLayout, names: List<String>, selected: Set<String>, save: (Set<String>) -> Unit) {
            box.removeAllViews()
            names.chunked(2).forEach { group ->
                box.append(actionRow(*group.map { name ->
                    android.widget.CheckBox(this).apply {
                        text = name; textSize = 12f; setTextColor(INK); minimumHeight = dp(36)
                        background = focusBackground(PANEL); buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                        isChecked = name in selected
                        setOnCheckedChangeListener { _, checked ->
                            val current = if (box === playerSelections) preferences.selectedPlayers else preferences.selectedVoices
                            save(if (checked) current + name else current - name)
                        }
                    }
                }.toTypedArray()), 6)
            }
        }
        chips(playerSelections, listOf("AnimeLIB", "Alloha", "Kodik", "CVH"), preferences.selectedPlayers) { preferences.selectedPlayers = it }
        val names = (preferences.selectedVoices.sorted() + listOf("AniLibria.TV", "Dream Cast", "Studio Band", "AniDub")).distinct()
        chips(voiceSelections, names, preferences.selectedVoices) { preferences.selectedVoices = it }
        voice.text = "Все озвучки · " + VoiceDirectory.choices(this).size
        accounts.forEach { (site, controls) ->
            controls.verify.isEnabled = site !in checking
            val signedIn = if (site == AnimeSource.AnimeLib) AnimeLibAccount.signedIn() else SourceAccounts.signedIn(site)
            val expired = if (site == AnimeSource.AnimeLib) AnimeLibAccount.needsLogin() else SourceAccounts.needsLogin(site)
            controls.status.text = if (site in checking) getString(R.string.account_site_checking, site.label)
            else feedback[site] ?: when {
                expired -> getString(R.string.account_site_expired, site.label)
                signedIn -> getString(R.string.account_site_connected, site.label,
                    if (site == AnimeSource.AnimeLib) AnimeLibAccount.name() else SourceAccounts.name(site))
                else -> getString(R.string.account_site_guest, site.label)
            }
        }
    }

    private fun choosePlayer() {
        val choices = listOf("CVH", "Kodik", "AnimeLIB", "Alloha")
        val selected = preferences.selectedPlayers.toMutableSet()
        val labels = listOf(getString(R.string.all_players)) + choices
        val checks = booleanArrayOf(selected.isEmpty(), *choices.map { it in selected }.toBooleanArray())
        dialog = AlertDialog.Builder(this).setTitle(R.string.choose_preferred_player)
            .setMultiChoiceItems(labels.toTypedArray(), checks) { dialog, index, checked ->
                val list = (dialog as AlertDialog).listView
                if (index == 0) {
                    selected.clear()
                    choices.indices.forEach { list.setItemChecked(it + 1, false) }
                } else if (checked) selected.add(choices[index - 1]) else selected.remove(choices[index - 1])
                checks[0] = selected.isEmpty()
                choices.forEachIndexed { i, value -> checks[i + 1] = value in selected }
                checks.forEachIndexed { i, value -> list.setItemChecked(i, value) }
            }.setPositiveButton(R.string.save_filters) { _, _ ->
                preferences.selectedPlayers = selected
                refresh()
                player.requestFocus()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseVoice() {
        val choices = VoiceDirectory.choices(this)
        val selected = preferences.selectedVoices.map { saved ->
            choices.firstOrNull { voiceIdentity(it) == voiceIdentity(saved) } ?: saved
        }.toMutableSet()
        var shown = listOf("") + choices
        val search = EditText(this).apply {
            hint = getString(R.string.search_voice)
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice,
            shown.map { it.ifBlank { getString(R.string.all_voices) } }.toMutableList())
        val list = ListView(this).apply { this.adapter = adapter; choiceMode = ListView.CHOICE_MODE_MULTIPLE; isFocusableInTouchMode = true }
        fun checkRows() {
            list.clearChoices()
            shown.forEachIndexed { index, name -> list.setItemChecked(index, if (index == 0) selected.isEmpty() else name in selected) }
        }
        val box = column().apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            append(search)
            addView(list, LinearLayout.LayoutParams(fill, dp(if (isTv) 300 else 380)))
        }
        val picker = AlertDialog.Builder(this).setTitle(getString(R.string.voice_directory_count, choices.size))
            .setView(box).setPositiveButton(R.string.save_filters) { _, _ ->
                preferences.selectedVoices = selected
                refresh()
                voice.requestFocus()
            }.setNegativeButton(android.R.string.cancel, null).create()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s.toString()
                shown = listOf("") + choices.filter { it.contains(query, true) ||
                    voiceIdentity(it).contains(voiceIdentity(query)) }
                adapter.clear()
                adapter.addAll(shown.map { it.ifBlank { getString(R.string.all_voices) } })
                checkRows()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        search.setOnEditorActionListener { _, _, _ ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
            list.requestFocus()
            true
        }
        list.setOnItemClickListener { _, _, index, _ ->
            if (index == 0) selected.clear()
            else if (list.isItemChecked(index)) selected.add(shown[index]) else selected.remove(shown[index])
            checkRows()
        }
        picker.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        picker.setOnShowListener { checkRows(); if (isTv) list.requestFocus() }
        dialog = picker
        picker.show()
    }

    private fun selectionLabel(values: Set<String>): String = if (values.isEmpty()) getString(R.string.no_preferences)
        else values.sorted().take(2).joinToString(", ") + if (values.size > 2) " +${values.size - 2}" else ""

    override fun pause() { visible = false; LibrarySync.stopObserving(syncUpdated); dialog?.dismiss() }
    override fun close() { closed = true; pause(); worker.shutdownNow() }
}
