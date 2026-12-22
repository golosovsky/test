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

/** Settings: Timeline (the audio lane's look), the log, Storage (where Crops' bytes are) and About, in Android's own settings list (AndroidX Preference). */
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
        // The app's first setting: how the audio lane under the thumbnails is drawn (stored in default SharedPreferences).
        val timeline = PreferenceCategory(requireContext()).apply { key = "timeline"; setTitle(R.string.timeline); isIconSpaceReserved = false }
        preferenceScreen.addPreference(timeline)
        timeline.addPreference(androidx.preference.ListPreference(requireContext()).apply {
            key = LANE_KEY; setTitle(R.string.audio_lane); isIconSpaceReserved = false
            setEntries(R.array.audio_lane_names); setEntryValues(R.array.audio_lane_values); setDefaultValue(LANE_DEFAULT)
            summaryProvider = androidx.preference.ListPreference.SimpleSummaryProvider.getInstance()
        })
        // The presets that holding Export offers beside the original.
        timeline.addPreference(androidx.preference.MultiSelectListPreference(requireContext()).apply {
            key = Compress.KEY; setTitle(R.string.presets); isIconSpaceReserved = false
            entries = Compress.PRESETS.map { it.name }.toTypedArray(); entryValues = Compress.PRESETS.map { it.id }.toTypedArray(); setDefaultValue(Compress.DEFAULT)
            setSummaryProvider { p -> Compress.PRESETS.filter { it.id in (p as androidx.preference.MultiSelectListPreference).values }.joinToString { it.name }.ifEmpty { getString(R.string.presets_none) } }
            setOnPreferenceChangeListener { _, ids -> ((ids as Set<*>).size <= Compress.MOST).also { if (!it) android.widget.Toast.makeText(requireContext(), getString(R.string.presets_most, Compress.MOST), android.widget.Toast.LENGTH_LONG).show() } }
        })
        val context = requireContext().applicationContext
        // What a bug report needs: this run's log, on the clipboard or as a file.
        val log = PreferenceCategory(requireContext()).apply { key = "log"; setTitle(R.string.log); isIconSpaceReserved = false }
        preferenceScreen.addPreference(log)
        fun add(name: String, title: Int, details: Int, what: (String) -> String) = log.addPreference(Preference(requireContext()).apply {
            key = name; setTitle(title); setSummary(details); isIconSpaceReserved = false
            setOnPreferenceClickListener { p ->
                thread(name = name) { // reading it takes a moment
                    val told = runCatching { what(Library.liveLog()) }.getOrElse { Log.e(TAG, name, it); "$it" }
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
        (screen.preferenceCount - 1 downTo 0).map(screen::getPreference).filter { it.key != "timeline" && it.key != "log" }.forEach { screen.removePreference(it) }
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
