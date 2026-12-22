package dev.crops

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.appbar.MaterialToolbar
import kotlin.concurrent.thread

/** Settings: what Save offers, Timeline (the audio lane's look), the log, Storage (where Crops' bytes are) and About, in Android's own settings list (AndroidX Preference). */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
    }
}

/** The changelog, on GitHub (the app has no network permission of its own; the browser opens it). */
const val CHANGELOG = "https://github.com/golosovsky/test/blob/claude/jolly-tesla-w0ezei/crops/CHANGELOG.md"

class StorageFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        // What Save offers beside the original: a switch for each preset, at most four on.
        val menu = PreferenceCategory(requireContext()).apply { key = "save"; setTitle(R.string.presets); isIconSpaceReserved = false }
        preferenceScreen.addPreference(menu)
        val store = preferenceManager.sharedPreferences!!
        fun count() { menu.summary = getString(R.string.presets_details, Compress.on(requireContext()).size, Compress.MOST) }
        Compress.PRESETS.forEach { x ->
            menu.addPreference(androidx.preference.CheckBoxPreference(requireContext()).apply {
                key = "preset/${x.id}"; title = x.name; isIconSpaceReserved = false; isPersistent = false
                widgetLayoutResource = R.layout.check
                isChecked = x in Compress.on(requireContext())
                summary = getString(R.string.preset_details, x.about, x.percent)
                setOnPreferenceChangeListener { _, on ->
                    val now = Compress.on(requireContext()).map { it.id }.toSet()
                    if (on == true && now.size >= Compress.MOST) {
                        Haptics(requireView()).play(Feel.STOP)
                        com.google.android.material.snackbar.Snackbar.make(requireView(), getString(R.string.presets_most, Compress.MOST), 2500).show()
                        return@setOnPreferenceChangeListener false
                    }
                    store.edit().putStringSet(Compress.KEY, if (on == true) now + x.id else now - x.id).apply()
                    count(); true
                }
            })
        }
        count()
        // The app's first setting: how the audio lane under the thumbnails is drawn (stored in default SharedPreferences).
        val timeline = PreferenceCategory(requireContext()).apply { key = "timeline"; setTitle(R.string.timeline); isIconSpaceReserved = false }
        preferenceScreen.addPreference(timeline)
        timeline.addPreference(androidx.preference.ListPreference(requireContext()).apply {
            key = LANE_KEY; setTitle(R.string.audio_lane); isIconSpaceReserved = false
            setEntries(R.array.audio_lane_names); setEntryValues(R.array.audio_lane_values); setDefaultValue(LANE_DEFAULT)
            summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
        })
        val context = requireContext().applicationContext
        // What a bug report needs: this run's log, on the clipboard or as a file.
        val log = PreferenceCategory(requireContext()).apply { key = "log"; setTitle(R.string.log); isIconSpaceReserved = false }
        preferenceScreen.addPreference(log)
        fun add(name: String, title: Int, details: Int, what: (String) -> String) = log.addPreference(Preference(requireContext()).apply {
            key = name; setTitle(title); setSummary(details); isIconSpaceReserved = false
            setOnPreferenceClickListener { p ->
                thread(name = name) { // reading it takes a moment
                    val told = runCatching { what(Library.liveLog()) }.getOrElse { Log.e(TAG, "log: $name", it); "$it" }
                    activity?.runOnUiThread { p.summary = told }
                }
                true
            }
        })
        add("log_copy", R.string.log_copy, R.string.log_copy_details) { text ->
            val cut = Library.copy(context, context.getString(R.string.log), text)
            Log.i(TAG, "log: copied, ${text.length} characters" + if (cut > 0) ", $cut left out" else "")
            context.getString(R.string.copied, context.getString(R.string.log), Formatter.formatShortFileSize(context, text.length.toLong()))
        }
        add("log_save", R.string.log_save, R.string.log_save_details) { text ->
            val name = "crops_${java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())}.log"
            Library.save(context, "crops/logs", name, "text/plain") { it.write(text.toByteArray()) }
            context.getString(R.string.log_saved, name)
        }
        thread(name = "storage") { Storage.measure(context).let { r -> activity?.runOnUiThread { if (isAdded) show(r) } } }
    }

    private fun show(r: Storage.Report) {
        val screen = preferenceScreen
        (screen.preferenceCount - 1 downTo 0).map(screen::getPreference).filter { it.key !in setOf("save", "timeline", "log") }.forEach { screen.removePreference(it) }
        fun size(b: Long) = Formatter.formatShortFileSize(requireContext(), b)
        fun category(key: String, title: Int, items: List<Storage.Item>) {
            if (items.isEmpty()) return
            val cat = PreferenceCategory(requireContext()).apply { this.key = key; setTitle(title); isIconSpaceReserved = false }
            screen.addPreference(cat)
            items.forEach { item ->
                cat.addPreference(Preference(requireContext()).apply {
                    this.key = "$key/${item.title}"
                    this.title = item.title
                    summary = listOfNotNull(size(item.bytes), item.files?.let { resources.getQuantityString(R.plurals.files, it, it) }, item.note)
                        .joinToString(" · ")
                    isIconSpaceReserved = false
                    isSelectable = false
                })
            }
        }
        category("phone", R.string.storage_phone, r.phone)
        category("app", R.string.storage_app, r.app)
        category("folders", R.string.storage_folders, r.folders)
        category("downloads", R.string.storage_downloads, r.downloads)
        category("memory", R.string.storage_memory, r.memory)
        val about = PreferenceCategory(requireContext()).apply { key = "about"; setTitle(R.string.about); isIconSpaceReserved = false }
        screen.addPreference(about)
        about.addPreference(Preference(requireContext()).apply {
            key = "version"; isIconSpaceReserved = false
            title = getString(R.string.version, requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName)
            setSummary(R.string.whats_new)
            intent = Intent(Intent.ACTION_VIEW, Uri.parse(CHANGELOG))
        })
        about.addPreference(Preference(requireContext()).apply {
            key = "ffmpeg"; title = Engine.instance.version(); isIconSpaceReserved = false; isSelectable = false
        })
        screen.addPreference(Preference(requireContext()).apply {
            key = "app_info"; setTitle(R.string.app_info); isIconSpaceReserved = false
            intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", requireContext().packageName, null))
        })
    }
}
