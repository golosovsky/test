package dev.crops

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.appbar.MaterialToolbar
import kotlin.concurrent.thread

/** Settings > Storage: where Crops' bytes are, in Android's own settings list (AndroidX Preference). */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
    }
}

class StorageFragment : PreferenceFragmentCompat() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        val context = requireContext().applicationContext
        thread(name = "storage") { Storage.measure(context).let { r -> activity?.runOnUiThread { if (isAdded) show(r) } } }
    }

    private fun show(r: Storage.Report) {
        val screen = preferenceScreen
        screen.removeAll()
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
        screen.addPreference(Preference(requireContext()).apply {
            key = "app_info"; setTitle(R.string.app_info); isIconSpaceReserved = false
            intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", requireContext().packageName, null))
        })
    }
}
