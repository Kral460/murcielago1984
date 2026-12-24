package com.kral.troyabiblioteca.multimedia

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.kral.troyabiblioteca.R
import java.util.Locale

class DescriptionAppsConfigActivity : AppCompatActivity() {

    private lateinit var repository: DescriptionAppRepository
    private lateinit var tvPreviewInfo: TextView
    private lateinit var btnAddDescriptionApp: Button
    private lateinit var etPackageName: EditText
    private lateinit var etSupportType: EditText
    private lateinit var btnSaveDescriptionApp: Button
    private lateinit var tvConfiguredSlots: TextView

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_description_apps_config)

        repository = DescriptionAppRepository(this)

        tvPreviewInfo = findViewById(R.id.tvPreviewInfo)
        btnAddDescriptionApp = findViewById(R.id.btnAddDescriptionApp)
        etPackageName = findViewById(R.id.etPackageName)
        etSupportType = findViewById(R.id.etSupportType)
        btnSaveDescriptionApp = findViewById(R.id.btnSaveDescriptionApp)
        tvConfiguredSlots = findViewById(R.id.tvConfiguredSlots)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                ttsReady = true
            }
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                refreshPreviewOnly()
            }
        }
        etPackageName.addTextChangedListener(watcher)
        etSupportType.addTextChangedListener(watcher)

        btnAddDescriptionApp.setOnClickListener {
            openInstalledAppsPicker()
        }

        btnSaveDescriptionApp.setOnClickListener {
            saveCurrentSlot()
        }

        refreshPreviewOnly()
        refreshSlotsSummary()
    }

    private fun refreshPreviewOnly() {
        val pkg = etPackageName.text?.toString().orEmpty()
        val raw = etSupportType.text?.toString().orEmpty()
        tvPreviewInfo.text = repository.buildPreviewText(pkg, raw)
    }

    private fun refreshSlotsSummary() {
        val configured = repository.getConfiguredSlots()
        if (configured.isEmpty()) {
            tvConfiguredSlots.text = "Espacios configurados: ninguno"
            return
        }
        val lines = configured.joinToString("\n") { slot ->
            "${slot.slotIndex}. ${slot.packageName} (${slot.supportType.label()})"
        }
        tvConfiguredSlots.text = "Espacios configurados:\n$lines"
    }

    private fun openInstalledAppsPicker() {
        val pm = packageManager
        val candidates = mutableListOf<Pair<String, String>>()
        val seen = HashSet<String>()

        val intents = listOf(
            Intent(Intent.ACTION_SEND).apply { type = "image/*" },
            Intent(Intent.ACTION_SEND).apply { type = "video/*" }
        )

        for (intent in intents) {
            val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName.orEmpty()
                if (pkg.isBlank() || pkg in seen) continue
                seen.add(pkg)
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                candidates.add(label to pkg)
            }
        }

        candidates.sortBy { it.first.lowercase() }

        if (candidates.isEmpty()) {
            speakBrief("No se encontraron aplicaciones. Escribe el paquete manualmente")
            return
        }

        val labels = candidates.map { "${it.first} (${it.second})" }.toTypedArray()
        val nextSlot = repository.getConfiguredSlots().size + 1
        val announcedSlot = nextSlot.coerceAtMost(DescriptionAppRepository.MAX_SLOTS)

        AlertDialog.Builder(this)
            .setTitle("Selecciona aplicación")
            .setItems(labels) { _, which ->
                val selectedPkg = candidates[which].second
                etPackageName.setText(selectedPkg)
                refreshPreviewOnly()
                speakBrief("Aplicación $announcedSlot de ${DescriptionAppRepository.MAX_SLOTS}")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun saveCurrentSlot() {
        val pkg = etPackageName.text?.toString().orEmpty().trim()
        val raw = etSupportType.text?.toString().orEmpty().trim()

        if (pkg.isEmpty()) {
            speakBrief("Falta el paquete")
            return
        }

        val result = repository.saveSlot(pkg, raw)
        if (!result.success) {
            speakBrief("No se pudo guardar")
            return
        }

        etPackageName.setText("")
        etSupportType.setText("")
        refreshSlotsSummary()
        tvPreviewInfo.text = "Guardado en ${result.slotIndex}/${DescriptionAppRepository.MAX_SLOTS}: $pkg · ${result.supportType.label()}"
        speakBrief("Cambios guardados")
    }

    private fun speakBrief(text: String) {
        if (!ttsReady) return
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cfg_brief")
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }
}
