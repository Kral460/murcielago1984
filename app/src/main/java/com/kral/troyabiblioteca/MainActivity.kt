package com.kral.troyabiblioteca

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognizerIntent
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var service: AudioPlaybackService? = null
    private var bound = false
    private var pendingDeleteStep = 0
    private var pendingDeletePath: String? = null

    private lateinit var tvStatus: TextView
    private lateinit var btnVoiceTrack: Button
    private lateinit var btnRewind: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnForward: Button
    private lateinit var btnAddList: Button
    private lateinit var btnMore: Button
    private lateinit var btnDelete: Button

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        service?.scanAudios(announce = true)
        refreshUi()
    }

    private val voiceLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val heard = matches?.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
            handleVoiceCommand(heard)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val local = binder as? AudioPlaybackService.LocalBinder ?: return
            service = local.getService()
            bound = true
            service?.onStateChanged = { runOnUiThread { refreshUi() } }
            if (service?.getPlaylist()?.isEmpty() == true) {
                service?.scanAudios(announce = true)
            }
            refreshUi()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        requestAudioPermissionIfNeeded()
        val intent = Intent(this, AudioPlaybackService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    private fun buildUi() {
        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#16222E"))
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 32, 24, 32)
        }

        val title = TextView(this).apply {
            text = "Troya Biblioteca"
            setTextColor(Color.parseColor("#F4F7FA"))
            textSize = 22f
            setPadding(0, 0, 0, 12)
        }

        tvStatus = TextView(this).apply {
            text = "Listo para reproducir"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 16f
            setPadding(0, 0, 0, 24)
        }

        val hScroll = HorizontalScrollView(this).apply {
            isFillViewport = true
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnVoiceTrack = makeButton("Cambio de pista por voz", "#243444").apply {
            setOnClickListener { startVoiceCommand() }
        }
        btnRewind = makeButton("Retroceder 5 s", "#243444").apply {
            setOnClickListener { service?.seekBackward() }
        }
        btnPlayPause = makeButton("Reproducir", "#2B5B84").apply {
            setOnClickListener { service?.togglePlayPause() }
        }
        btnForward = makeButton("Adelantar 5 s", "#243444").apply {
            setOnClickListener { service?.seekForward() }
        }
        btnAddList = makeButton("Agregar a lista", "#243444").apply {
            setOnClickListener { showVirtualListsDialog() }
        }
        btnMore = makeButton("Más opciones", "#243444").apply {
            setOnClickListener { showMoreOptionsDialog() }
        }
        btnDelete = makeButton("Eliminar", "#5C282C").apply {
            setOnClickListener { handleDeleteClick() }
        }

        listOf(btnVoiceTrack, btnRewind, btnPlayPause, btnForward, btnAddList, btnMore, btnDelete).forEach {
            row.addView(it)
        }

        hScroll.addView(row)
        container.addView(title)
        container.addView(tvStatus)
        container.addView(hScroll)
        root.addView(container)
        setContentView(root)
    }

    private fun makeButton(label: String, hexColor: String): Button {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f
            setColor(Color.parseColor(hexColor))
            setStroke(2, Color.parseColor("#3B526B"))
        }
        return Button(this).apply {
            text = label
            contentDescription = label
            setTextColor(Color.parseColor("#F4F7FA"))
            background = bg
            isAllCaps = false
            setPadding(28, 22, 28, 22)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(8, 0, 8, 0)
            layoutParams = lp
        }
    }

    private fun refreshUi() {
        val s = service ?: return
        val file = s.getCurrentFile()
        val seek = s.getSeekSeconds()
        val isPlaying = s.isPlayingNow()

        tvStatus.text = if (file != null) {
            "${file.nameWithoutExtension} · Perfil: ${s.getProfileName()}"
        } else {
            "Sin audios cargados"
        }

        btnRewind.text = "Retroceder $seek s"
        btnRewind.contentDescription = "Retroceder $seek segundos"
        btnForward.text = "Adelantar $seek s"
        btnForward.contentDescription = "Adelantar $seek segundos"
        btnPlayPause.text = if (isPlaying) "Pausar" else "Reproducir"
        btnPlayPause.contentDescription = if (isPlaying) "Pausar" else "Reproducir"
    }

    private fun startVoiceCommand() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-MX")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Di siguiente o anterior")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Reconocimiento de voz no disponible", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleVoiceCommand(heard: String) {
        val s = service ?: return
        when {
            heard.contains("siguiente") || heard.contains("adelante") -> s.nextTrack()
            heard.contains("anterior") || heard.contains("atrás") || heard.contains("atras") -> s.previousTrack()
            heard.contains("pausa") || heard.contains("detener") -> s.pausePlayback()
            heard.contains("reproduc") || heard.contains("continuar") -> s.togglePlayPause()
            else -> Toast.makeText(this, "No reconocido: $heard", Toast.LENGTH_SHORT).show()
        }
        refreshUi()
    }

    private fun handleDeleteClick() {
        val file = service?.getCurrentFile() ?: return
        if (pendingDeleteStep == 1 && pendingDeletePath == file.absolutePath) {
            pendingDeleteStep = 0
            pendingDeletePath = null
            if (service?.deleteCurrentFile() == true) {
                Toast.makeText(this, "Audio eliminado", Toast.LENGTH_SHORT).show()
            }
            refreshUi()
        } else {
            pendingDeleteStep = 1
            pendingDeletePath = file.absolutePath
            Toast.makeText(
                this,
                "Doble confirmación: pulsa Eliminar otra vez para borrar ${file.nameWithoutExtension}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showVirtualListsDialog() {
        val currentFile = service?.getCurrentFile()
        val lists = loadVirtualLists()
        val items = mutableListOf("Crear nueva lista")
        items.addAll(lists.keys)

        AlertDialog.Builder(this)
            .setTitle("Listas virtuales")
            .setItems(items.toTypedArray()) { _, which ->
                if (which == 0) {
                    promptNewVirtualList(currentFile)
                } else {
                    val name = items[which]
                    currentFile?.let { addFileToVirtualList(name, it.absolutePath) }
                    Toast.makeText(this, "Agregado a $name", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun promptNewVirtualList(currentFile: File?) {
        val input = EditText(this).apply { hint = "Nombre de la lista" }
        AlertDialog.Builder(this)
            .setTitle("Crear nueva lista")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    currentFile?.let { addFileToVirtualList(name, it.absolutePath) }
                    Toast.makeText(this, "Lista $name creada", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun loadVirtualLists(): MutableMap<String, MutableList<String>> {
        val prefs = getSharedPreferences("troya_lists", Context.MODE_PRIVATE)
        val raw = prefs.getString("lists_json", "{}") ?: "{}"
        val obj = JSONObject(raw)
        val map = mutableMapOf<String, MutableList<String>>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val arr = obj.getJSONArray(k)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) list.add(arr.getString(i))
            map[k] = list
        }
        return map
    }

    private fun addFileToVirtualList(name: String, path: String) {
        val map = loadVirtualLists()
        val list = map.getOrPut(name) { mutableListOf() }
        if (!list.contains(path)) list.add(path)
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, JSONArray(v)) }
        getSharedPreferences("troya_lists", Context.MODE_PRIVATE)
            .edit().putString("lists_json", obj.toString()).apply()
    }

    private fun showMoreOptionsDialog() {
        val s = service ?: return
        val repeatLabel = if (s.isRepeatOne()) "Activado" else "Desactivado"
        val shuffleLabel = if (s.isShuffleEnabled()) "Activado" else "Desactivado"
        val chainLabel = if (s.isChainEnabled()) "Activado" else "Desactivado"
        val shortLabel = if (s.getMinDurationSec() == 0) "Off" else "${s.getMinDurationSec()} s"

        val options = arrayOf(
            "Escanear audios",
            "Repetir pista: $repeatLabel",
            "Aleatorio: $shuffleLabel",
            "Encadenar: $chainLabel",
            "Compartir audio",
            "Perfil de audio: ${s.getProfileName()}",
            "Salto: ${s.getSeekSeconds()} s",
            "Ocultar cortos: $shortLabel",
            "Detener servicio"
        )

        AlertDialog.Builder(this)
            .setTitle("Más opciones")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> s.scanAudios(announce = true)
                    1 -> s.toggleRepeatOne()
                    2 -> s.toggleShuffle()
                    3 -> s.toggleChain()
                    4 -> shareCurrentAudio()
                    5 -> s.cycleProfileLive()
                    6 -> s.cycleSeekSeconds()
                    7 -> s.cycleMinDuration()
                    8 -> {
                        startService(Intent(this, AudioPlaybackService::class.java).setAction(AudioPlaybackService.ACTION_STOP))
                        finish()
                    }
                }
                refreshUi()
            }
            .show()
    }

    private fun shareCurrentAudio() {
        val file = service?.getCurrentFile() ?: return
        val uri: Uri = try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        } catch (_: Exception) {
            Uri.fromFile(file)
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Compartir audio"))
    }

    private fun requestAudioPermissionIfNeeded() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onDestroy() {
        if (bound) {
            unbindService(connection)
            bound = false
        }
        super.onDestroy()
    }
}
