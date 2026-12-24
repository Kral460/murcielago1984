package com.kral.troyabiblioteca

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.kral.troyabiblioteca.multimedia.DescriptionAppRepository
import com.kral.troyabiblioteca.multimedia.DescriptionAppsConfigActivity
import com.kral.troyabiblioteca.multimedia.MultimediaItem
import com.kral.troyabiblioteca.multimedia.MultimediaMediaStore
import com.kral.troyabiblioteca.multimedia.RandomDescriptionPicker
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MainActivity : AppCompatActivity() {

    private var service: AudioPlaybackService? = null
    private var bound = false
    private var pendingDeleteStep = 0
    private var pendingDeletePath: String? = null
    private var pendingSystemDeletePath: String? = null

    private lateinit var tvStatus: TextView
    private lateinit var btnNext: Button
    private lateinit var btnPrev: Button
    private lateinit var btnRewind: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnForward: Button
    private lateinit var btnAddList: Button
    private lateinit var btnMultimediaMenu: Button
    private lateinit var btnMore: Button
    private lateinit var btnDelete: Button

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        service?.scanAudios(announce = false)
        refreshUi()
    }

    private val deleteRequestLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val path = pendingSystemDeletePath
        pendingSystemDeletePath = null
        if (result.resultCode == RESULT_OK && path != null) {
            service?.finalizeFileDeletion(path)
            removePathFromAllLists(path)
            Toast.makeText(this, "Audio eliminado", Toast.LENGTH_SHORT).show()
            service?.speak("Audio eliminado.")
        } else {
            Toast.makeText(this, "Eliminación cancelada", Toast.LENGTH_SHORT).show()
        }
        refreshUi()
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val local = binder as? AudioPlaybackService.LocalBinder ?: return
            service = local.getService()
            bound = true
            service?.onStateChanged = { runOnUiThread { refreshUi() } }
            if (service?.getPlaylist()?.isEmpty() == true && service?.getActiveListName() == null) {
                service?.scanAudios(announce = false)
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
            gravity = Gravity.TOP
            setPadding(24, 32, 24, 32)
        }

        tvStatus = TextView(this).apply {
            text = "Biblioteca completa · Listo para reproducir"
            setTextColor(Color.parseColor("#F4F7FA"))
            textSize = 20f
            setPadding(0, 0, 0, 24)
        }

        btnNext = makeButton("Siguiente pista", "#243444").apply {
            setOnClickListener { service?.nextTrack() }
        }
        btnPrev = makeButton("Anterior pista", "#243444").apply {
            setOnClickListener { service?.previousTrack() }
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
            setOnClickListener { showVirtualListsMenu() }
        }
        btnMultimediaMenu = makeButton("Multimedia (fotos y videos)", "#26463A").apply {
            setOnClickListener { showMultimediaMenu() }
        }
        btnMore = makeButton("Más opciones", "#243444").apply {
            setOnClickListener { showMoreOptionsDialog() }
        }
        btnDelete = makeButton("Eliminar", "#5C282C").apply {
            setOnClickListener { handleDeleteClick() }
        }

        container.addView(tvStatus)
        listOf(
            btnNext,
            btnPrev,
            btnRewind,
            btnPlayPause,
            btnForward,
            btnAddList,
            btnMultimediaMenu,
            btnMore,
            btnDelete
        ).forEach {
            container.addView(it)
        }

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
            setPadding(28, 24, 28, 24)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, 14)
            layoutParams = lp
        }
    }

    private fun showMultimediaMenu() {
        val options = arrayOf(
            "Aplicaciones de descripción (10 espacios)",
            "Explorar fotos y videos",
            "Describir al azar (foto o video)"
        )
        AlertDialog.Builder(this)
            .setTitle("Multimedia (fotos y videos)")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(this, DescriptionAppsConfigActivity::class.java))
                    1 -> showMultimediaBrowserDialog(filterMode = "todos")
                    2 -> pickRandomMultimediaForDescription()
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showMultimediaBrowserDialog(filterMode: String) {
        val store = MultimediaMediaStore(this)
        val all = store.scanAllMultimedia()
        val items = when (filterMode) {
            "fotos" -> all.filter { !it.isVideo }
            "videos" -> all.filter { it.isVideo }
            else -> all
        }

        if (items.isEmpty()) {
            Toast.makeText(this, "No se encontraron archivos multimedia", Toast.LENGTH_SHORT).show()
            return
        }

        val labels = items.map { item ->
            val kind = if (item.isVideo) "Video" else "Foto"
            "[$kind] ${item.name}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Multimedia (${items.size})")
            .setItems(labels) { _, which ->
                showMultimediaItemActions(items[which])
            }
            .setNeutralButton("Solo fotos") { _, _ -> showMultimediaBrowserDialog("fotos") }
            .setPositiveButton("Solo videos") { _, _ -> showMultimediaBrowserDialog("videos") }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun showMultimediaItemActions(item: MultimediaItem) {
        val store = MultimediaMediaStore(this)
        val actions = arrayOf(
            "Describir al azar",
            "Compartir",
            "Renombrar",
            "Agregar a lista multimedia",
            "Eliminar"
        )
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> launchDescriptionForItem(item)
                    1 -> {
                        val intent = store.buildSendIntent(item.path)
                        if (intent != null) {
                            runCatching { startActivity(Intent.createChooser(intent, "Compartir")) }
                        } else {
                            Toast.makeText(this, "No se pudo compartir", Toast.LENGTH_SHORT).show()
                        }
                    }
                    2 -> promptRenameMultimedia(item)
                    3 -> promptAddMultimediaToList(item)
                    4 -> {
                        if (store.deleteItem(item.path)) {
                            Toast.makeText(this, "Archivo eliminado", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "No se pudo eliminar", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun pickRandomMultimediaForDescription() {
        val store = MultimediaMediaStore(this)
        val all = store.scanAllMultimedia()
        if (all.isEmpty()) {
            Toast.makeText(this, "No hay fotos ni videos disponibles", Toast.LENGTH_SHORT).show()
            return
        }
        val item = all.random()
        launchDescriptionForItem(item)
    }

    private fun launchDescriptionForItem(item: MultimediaItem) {
        val repo = DescriptionAppRepository(this)
        val slots = repo.loadAllSlots()
        val chosen = RandomDescriptionPicker.pick(slots, item.isVideo)
        val store = MultimediaMediaStore(this)

        if (chosen == null) {
            val kind = if (item.isVideo) "videos" else "fotos"
            Toast.makeText(
                this,
                "No hay aplicación configurada para $kind",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val intent = store.buildSendIntent(item.path, chosen.packageName)
        if (intent == null) {
            Toast.makeText(this, "No se pudo preparar el archivo", Toast.LENGTH_SHORT).show()
            return
        }

        runCatching {
            startActivity(intent)
        }.onFailure {
            val fallback = store.buildSendIntent(item.path, null)
            if (fallback != null) {
                runCatching { startActivity(Intent.createChooser(fallback, "Describir con")) }
            }
        }
    }

    private fun promptRenameMultimedia(item: MultimediaItem) {
        val input = EditText(this).apply {
            setText(item.name.substringBeforeLast('.'))
        }
        AlertDialog.Builder(this)
            .setTitle("Renombrar")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val store = MultimediaMediaStore(this)
                val renamed = store.renameItem(item.path, input.text.toString())
                if (renamed != null) {
                    Toast.makeText(this, "Renombrado a ${renamed.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No se pudo renombrar", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun promptAddMultimediaToList(item: MultimediaItem) {
        val store = MultimediaMediaStore(this)
        val names = store.getListNames()
        val choices = names.toMutableList().apply { add("Crear nueva lista") }
        AlertDialog.Builder(this)
            .setTitle("Lista multimedia")
            .setItems(choices.toTypedArray()) { _, which ->
                if (which == names.size) {
                    val input = EditText(this).apply { hint = "Nombre de la lista" }
                    AlertDialog.Builder(this)
                        .setTitle("Nueva lista multimedia")
                        .setView(input)
                        .setPositiveButton("Crear") { _, _ ->
                            val listName = input.text.toString().trim()
                            if (listName.isNotEmpty() && store.createList(listName)) {
                                store.addToList(listName, item.path)
                                Toast.makeText(this, "Agregado a $listName", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                } else {
                    val listName = names[which]
                    store.addToList(listName, item.path)
                    Toast.makeText(this, "Agregado a $listName", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun refreshUi() {
        val s = service ?: return
        val file = s.getCurrentFile()
        val seek = s.getSeekSeconds()
        val isPlaying = s.isPlayingNow()
        val activeList = s.getActiveListName()

        val statusText = if (file != null) {
            val scope = if (activeList != null) "Lista: $activeList · " else "Biblioteca completa · "
            "$scope${file.nameWithoutExtension} · Perfil: ${s.getProfileName()}"
        } else {
            if (activeList != null) "Lista: $activeList (vacía)" else "Sin audios cargados"
        }
        tvStatus.text = statusText
        tvStatus.contentDescription = statusText

        btnRewind.text = "Retroceder $seek s"
        btnRewind.contentDescription = "Retroceder $seek segundos"
        btnForward.text = "Adelantar $seek s"
        btnForward.contentDescription = "Adelantar $seek segundos"
        btnPlayPause.text = if (isPlaying) "Pausar" else "Reproducir"
        btnPlayPause.contentDescription = if (isPlaying) "Pausar" else "Reproducir"
    }

    private fun handleDeleteClick() {
        val s = service ?: return
        val file = s.getCurrentFile() ?: return
        if (pendingDeleteStep == 1 && pendingDeletePath == file.absolutePath) {
            pendingDeleteStep = 0
            pendingDeletePath = null
            when (val res = s.deleteCurrentFile()) {
                is AudioPlaybackService.DeleteResult.Deleted -> {
                    removePathFromAllLists(file.absolutePath)
                    Toast.makeText(this, "Audio eliminado", Toast.LENGTH_SHORT).show()
                    s.speak("Audio eliminado.")
                    refreshUi()
                }
                is AudioPlaybackService.DeleteResult.NeedsPermission -> {
                    pendingSystemDeletePath = res.path
                    deleteRequestLauncher.launch(IntentSenderRequest.Builder(res.intentSender).build())
                }
                is AudioPlaybackService.DeleteResult.Failed -> {
                    Toast.makeText(this, res.reason, Toast.LENGTH_LONG).show()
                    s.speak(res.reason)
                }
            }
        } else {
            pendingDeleteStep = 1
            pendingDeletePath = file.absolutePath
            val msg = "Doble confirmación: pulsa Eliminar otra vez para borrar ${file.nameWithoutExtension}"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            s.speak(msg)
        }
    }

    private fun showVirtualListsMenu() {
        val currentFile = service?.getCurrentFile()
        val activeList = service?.getActiveListName()
        val lists = loadVirtualLists()
        val listNames = lists.keys.sorted()

        val activeLabel = if (activeList != null) "Lista: $activeList" else "Biblioteca completa"
        val items = mutableListOf(
            "Biblioteca completa (actual: $activeLabel)",
            "Crear nueva lista",
            "Agregar canción actual a una lista"
        )
        listNames.forEach { name ->
            val count = lists[name]?.size ?: 0
            val mark = if (activeList == name) " [Activa]" else ""
            items.add("$name ($count audios)$mark")
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Listas virtuales")
            .setItems(items.toTypedArray()) { _, _ -> }
            .create()

        dialog.setOnShowListener { dlg ->
            val alert = dlg as AlertDialog
            val lv = alert.listView ?: return@setOnShowListener
            lv.setOnItemClickListener { _, _, position, _ ->
                when (position) {
                    0 -> {
                        alert.dismiss()
                        service?.scanAudios(announce = true, autoPlay = true)
                        Toast.makeText(this, "Cargando biblioteca completa", Toast.LENGTH_SHORT).show()
                        refreshUi()
                    }
                    1 -> {
                        alert.dismiss()
                        promptNewVirtualList(currentFile)
                    }
                    2 -> {
                        alert.dismiss()
                        promptSelectListToAdd(currentFile, listNames)
                    }
                    else -> {
                        val name = listNames[position - 3]
                        alert.dismiss()
                        openVirtualListDirect(name)
                    }
                }
            }
            lv.setOnItemLongClickListener { _, _, position, _ ->
                if (position >= 3) {
                    val name = listNames[position - 3]
                    alert.dismiss()
                    confirmDeleteVirtualList(name)
                    true
                } else {
                    false
                }
            }
        }
        dialog.show()
    }

    private fun openVirtualListDirect(name: String) {
        val lists = loadVirtualLists()
        val paths = lists[name].orEmpty()
        val loaded = service?.loadVirtualPlaylist(name, paths, startPlayback = true) ?: 0
        if (loaded > 0) {
            service?.speak("Lista $name cargada con $loaded audios.")
        } else {
            service?.speak("Lista $name vacía.")
        }
        refreshUi()
        showVirtualListTracksDialog(name)
    }

    private fun showVirtualListTracksDialog(name: String) {
        val lists = loadVirtualLists()
        val paths = lists[name].orEmpty()
        val labels = if (paths.isEmpty()) {
            listOf("Lista vacía. Mantén pulsada la lista en el menú para eliminarla.")
        } else {
            paths.mapIndexed { idx, p -> "${idx + 1}. ${File(p).nameWithoutExtension}" }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("$name (${paths.size} audios)")
            .setItems(labels.toTypedArray()) { _, _ -> }
            .setPositiveButton("Eliminar lista") { _, _ -> confirmDeleteVirtualList(name) }
            .setNegativeButton("Cerrar", null)
            .create()

        dialog.setOnShowListener { dlg ->
            val alert = dlg as AlertDialog
            val lv = alert.listView ?: return@setOnShowListener
            if (paths.isNotEmpty()) {
                lv.setOnItemClickListener { _, _, position, _ ->
                    showTrackOptionsForList(name, paths[position], alert)
                }
                lv.setOnItemLongClickListener { _, _, position, _ ->
                    confirmRemoveTrackFromList(name, paths[position], alert)
                    true
                }
            }
        }
        dialog.show()
    }

    private fun showTrackOptionsForList(listName: String, path: String, parentDialog: AlertDialog) {
        val fileName = File(path).nameWithoutExtension
        val actions = arrayOf("Quitar de esta lista")
        AlertDialog.Builder(this)
            .setTitle(fileName)
            .setItems(actions) { _, which ->
                if (which == 0) {
                    confirmRemoveTrackFromList(listName, path, parentDialog)
                }
            }
            .show()
    }

    private fun confirmRemoveTrackFromList(listName: String, path: String, parentDialog: AlertDialog) {
        val fileName = File(path).nameWithoutExtension
        AlertDialog.Builder(this)
            .setTitle("Quitar de la lista")
            .setMessage("Quitar \"$fileName\" de \"$listName\"? No se borrará del dispositivo ni de la biblioteca.")
            .setPositiveButton("Quitar") { _, _ ->
                val map = loadVirtualLists()
                map[listName]?.removeAll { it == path }
                saveVirtualLists(map)
                service?.removeFileFromActiveListIfMatches(listName, path)
                service?.speak("Quitado de $listName.")
                Toast.makeText(this, "Quitado de $listName", Toast.LENGTH_SHORT).show()
                parentDialog.dismiss()
                refreshUi()
                showVirtualListTracksDialog(listName)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmDeleteVirtualList(name: String) {
        AlertDialog.Builder(this)
            .setTitle("Eliminar lista")
            .setMessage("Eliminar la lista \"$name\"? No se borrarán los archivos del dispositivo ni de la biblioteca.")
            .setPositiveButton("Eliminar") { _, _ ->
                val map = loadVirtualLists()
                map.remove(name)
                saveVirtualLists(map)
                service?.clearActiveListIfMatches(name)
                service?.speak("Lista $name eliminada.")
                Toast.makeText(this, "Lista $name eliminada", Toast.LENGTH_SHORT).show()
                refreshUi()
                showVirtualListsMenu()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun promptSelectListToAdd(currentFile: File?, listNames: List<String>) {
        if (currentFile == null) {
            Toast.makeText(this, "No hay audio actual seleccionado", Toast.LENGTH_SHORT).show()
            return
        }
        if (listNames.isEmpty()) {
            promptNewVirtualList(currentFile)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Agregar canción actual a")
            .setItems(listNames.toTypedArray()) { _, which ->
                val name = listNames[which]
                addFileToVirtualList(name, currentFile.absolutePath)
                showVirtualListsMenu()
            }
            .show()
    }

    private fun promptNewVirtualList(currentFile: File?) {
        val input = EditText(this).apply { hint = "Nombre de la lista" }
        AlertDialog.Builder(this)
            .setTitle("Crear nueva lista")
            .setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val map = loadVirtualLists()
                    map.putIfAbsent(name, mutableListOf())
                    saveVirtualLists(map)
                    if (currentFile != null) {
                        addFileToVirtualList(name, currentFile.absolutePath)
                    } else {
                        Toast.makeText(this, "Lista $name creada", Toast.LENGTH_SHORT).show()
                    }
                    showVirtualListsMenu()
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

    private fun saveVirtualLists(map: Map<String, List<String>>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, JSONArray(v)) }
        getSharedPreferences("troya_lists", Context.MODE_PRIVATE)
            .edit().putString("lists_json", obj.toString()).apply()
    }

    private fun addFileToVirtualList(name: String, path: String) {
        val map = loadVirtualLists()
        val list = map.getOrPut(name) { mutableListOf() }
        val normalized = File(path).absolutePath
        if (list.any { File(it).absolutePath == normalized }) {
            val msg = "Esta canción ya existe en $name."
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            service?.speak(msg)
            return
        }
        list.add(normalized)
        saveVirtualLists(map)
        val msg = "Agregado a $name."
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        service?.speak(msg)
    }

    private fun removePathFromAllLists(path: String) {
        val normalized = File(path).absolutePath
        val map = loadVirtualLists()
        var changed = false
        map.values.forEach { list ->
            if (list.removeAll { File(it).absolutePath == normalized }) {
                changed = true
            }
        }
        if (changed) saveVirtualLists(map)
    }

    private fun showMoreOptionsDialog() {
        val s = service ?: return

        fun buildOptions(): Array<String> {
            val repeatLabel = if (s.isRepeatOne()) "Activado" else "Desactivado"
            val shuffleLabel = if (s.isShuffleEnabled()) "Activado" else "Desactivado"
            val chainLabel = if (s.isChainEnabled()) "Activado" else "Desactivado"
            val shortLabel = if (s.getMinDurationSec() == 0) "Off" else "${s.getMinDurationSec()} s"
            return arrayOf(
                "Escanear audios",
                "Repetir pista: $repeatLabel",
                "Aleatorio: $shuffleLabel",
                "Encadenar: $chainLabel",
                "Compartir audio",
                "Perfil de audio: ${s.getProfileName()}",
                "Salto: ${s.getSeekSeconds()} s",
                "Ocultar cortos: $shortLabel",
                "Detener servicio",
                "Volver"
            )
        }

        val items = buildOptions().toMutableList()
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Más opciones")
            .setAdapter(adapter, null)
            .create()

        dialog.setOnShowListener { dlg ->
            val alert = dlg as AlertDialog
            alert.listView?.setOnItemClickListener { _, _, position, _ ->
                when (position) {
                    0 -> s.scanAudios(announce = true)
                    1 -> {
                        val on = s.toggleRepeatOne()
                        s.speak(if (on) "Repetir pista activado." else "Repetir pista desactivado.")
                    }
                    2 -> {
                        val on = s.toggleShuffle()
                        s.speak(if (on) "Aleatorio activado." else "Aleatorio desactivado.")
                    }
                    3 -> {
                        val on = s.toggleChain()
                        s.speak(if (on) "Encadenar activado." else "Encadenar desactivado.")
                    }
                    4 -> {
                        alert.dismiss()
                        shareCurrentAudio()
                        return@setOnItemClickListener
                    }
                    5 -> {
                        val profile = s.cycleProfileLive()
                        s.speak("Perfil $profile.")
                    }
                    6 -> s.cycleSeekSeconds()
                    7 -> s.cycleMinDuration()
                    8 -> {
                        startService(
                            Intent(this@MainActivity, AudioPlaybackService::class.java)
                                .setAction(AudioPlaybackService.ACTION_STOP)
                        )
                        alert.dismiss()
                        finish()
                        return@setOnItemClickListener
                    }
                    9 -> {
                        alert.dismiss()
                        return@setOnItemClickListener
                    }
                }
                val updated = buildOptions()
                items.clear()
                items.addAll(updated)
                adapter.notifyDataSetChanged()
                refreshUi()
            }
        }
        dialog.show()
    }

    private fun shareCurrentAudio() {
        val file = service?.getCurrentFile() ?: return
        if (!file.exists()) {
            Toast.makeText(this, "Archivo de audio no disponible", Toast.LENGTH_SHORT).show()
            return
        }
        val uri: Uri = try {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        } catch (_: Exception) {
            Toast.makeText(this, "No se pudo preparar el archivo para compartir", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, "Compartir audio"))
        } catch (_: Exception) {
            Toast.makeText(this, "No hay aplicación disponible para compartir", Toast.LENGTH_SHORT).show()
        }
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
