package com.kral.troyabiblioteca

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.app.Service
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Binder
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.Locale
import kotlin.random.Random

class AudioPlaybackService : Service(), TextToSpeech.OnInitListener {

    sealed class DeleteResult {
        data object Deleted : DeleteResult()
        data class NeedsPermission(val intentSender: IntentSender, val path: String) : DeleteResult()
        data class Failed(val reason: String) : DeleteResult()
    }

    inner class LocalBinder : Binder() {
        fun getService(): AudioPlaybackService = this@AudioPlaybackService
    }

    private val binder = LocalBinder()
    private var mediaPlayer: MediaPlayer? = null
    private var mediaSession: MediaSessionCompat? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingTtsMessage: String? = null

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private var playlist: MutableList<File> = mutableListOf()
    private var currentIndex: Int = -1
    private var activeListName: String? = null
    private var isPlaying: Boolean = false
    private var repeatOne: Boolean = false
    private var shuffleEnabled: Boolean = false
    private var chainEnabled: Boolean = true
    private var profileIndex: Int = 0
    private var seekSeconds: Int = 5
    private var minDurationSec: Int = 0

    private val sessionPositions = mutableMapOf<String, String>()
    private val libraryKey = "__LIBRARY__"

    private val profiles = listOf("Plano", "Graves", "Voces", "Atmos")
    private val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "wma", "amr")

    var onStateChanged: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        loadPrefs()
        createNotificationChannel()
        initMediaSession()
        acquireWakeLock()
        tts = TextToSpeech(this, this)
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("es", "MX")
            ttsReady = true
            pendingTtsMessage?.let {
                speak(it)
                pendingTtsMessage = null
            }
        }
    }

    fun speak(text: String) {
        if (!ttsReady) {
            pendingTtsMessage = text
            return
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "troya_tts")
    }

    private fun loadPrefs() {
        val prefs = getSharedPreferences("troya_prefs", Context.MODE_PRIVATE)
        repeatOne = prefs.getBoolean("repeat_one", false)
        shuffleEnabled = prefs.getBoolean("shuffle", false)
        chainEnabled = prefs.getBoolean("chain", true)
        profileIndex = prefs.getInt("profile_index", 0).coerceIn(0, profiles.lastIndex)
        seekSeconds = prefs.getInt("seek_seconds", 5)
        minDurationSec = prefs.getInt("min_duration_sec", 0)
    }

    private fun savePrefs() {
        val prefs = getSharedPreferences("troya_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("repeat_one", repeatOne)
            .putBoolean("shuffle", shuffleEnabled)
            .putBoolean("chain", chainEnabled)
            .putInt("profile_index", profileIndex)
            .putInt("seek_seconds", seekSeconds)
            .putInt("min_duration_sec", minDurationSec)
            .apply()
    }

    private fun rememberCurrentScopePosition() {
        val currentPath = getCurrentFile()?.absolutePath ?: return
        val key = activeListName ?: libraryKey
        sessionPositions[key] = currentPath
    }

    private fun resolveIndexForScope(scopeKey: String, files: List<File>): Int {
        if (files.isEmpty()) return -1
        val savedPath = sessionPositions[scopeKey] ?: return 0
        val idx = files.indexOfFirst { it.absolutePath == savedPath }
        return if (idx >= 0) idx else 0
    }

    fun scanAudios(announce: Boolean = true, autoPlay: Boolean = false): Int {
        rememberCurrentScopePosition()
        val found = LinkedHashSet<File>()
        val projection = arrayOf(MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DURATION)
        val uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val dataIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val durIdx = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (cursor.moveToNext()) {
                val path = cursor.getString(dataIdx) ?: continue
                val durMs = cursor.getLong(durIdx)
                val file = File(path)
                val ext = file.extension.lowercase(Locale.ROOT)
                if (file.exists() && ext in audioExtensions && matchesDuration(file, durMs)) {
                    found.add(file)
                }
            }
        }
        if (found.isEmpty()) {
            val root = Environment.getExternalStorageDirectory()
            walkAudioFiles(root, found)
        }
        activeListName = null
        playlist = found.sortedBy { it.name.lowercase(Locale.ROOT) }.toMutableList()
        currentIndex = resolveIndexForScope(libraryKey, playlist)
        if (announce) {
            val msg = if (playlist.isEmpty()) {
                "No se encontraron audios con el filtro actual."
            } else {
                "Escaneo completado. ${playlist.size} audios encontrados."
            }
            speak(msg)
        }
        if (autoPlay && playlist.isNotEmpty()) {
            playCurrent()
        } else {
            notifyState()
        }
        return playlist.size
    }

    fun loadVirtualPlaylist(name: String, paths: List<String>, startPlayback: Boolean = false): Int {
        rememberCurrentScopePosition()
        val files = paths.map { File(it) }.filter { it.exists() }
        activeListName = name
        playlist = files.toMutableList()
        if (files.isEmpty()) {
            currentIndex = -1
            pausePlayback()
            notifyState()
            return 0
        }
        currentIndex = resolveIndexForScope(name, playlist)
        if (startPlayback) {
            playCurrent()
        } else {
            notifyState()
        }
        return playlist.size
    }

    fun clearActiveListIfMatches(name: String) {
        sessionPositions.remove(name)
        if (activeListName == name) {
            scanAudios(announce = false, autoPlay = false)
        }
    }

    fun removeFileFromActiveListIfMatches(listName: String, path: String) {
        if (sessionPositions[listName] == path) {
            sessionPositions.remove(listName)
        }
        if (activeListName != listName) return
        val wasPlaying = isPlaying
        val removedCurrent = getCurrentFile()?.absolutePath == path
        val oldIndex = currentIndex
        playlist.removeAll { it.absolutePath == path }
        if (playlist.isEmpty()) {
            currentIndex = -1
            pausePlayback()
            releaseEffects()
            mediaPlayer?.release()
            mediaPlayer = null
            notifyState()
            return
        }
        currentIndex = if (removedCurrent) {
            oldIndex.coerceIn(0, playlist.lastIndex)
        } else {
            playlist.indexOfFirst { it.absolutePath == sessionPositions[listName] }.let {
                if (it >= 0) it else oldIndex.coerceIn(0, playlist.lastIndex)
            }
        }
        rememberCurrentScopePosition()
        if (removedCurrent && wasPlaying) {
            playCurrent()
        } else {
            notifyState()
        }
    }

    private fun walkAudioFiles(dir: File, out: MutableSet<File>) {
        val list = dir.listFiles() ?: return
        for (f in list) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".")) walkAudioFiles(f, out)
            } else {
                val ext = f.extension.lowercase(Locale.ROOT)
                if (ext in audioExtensions && matchesDuration(f, -1L)) {
                    out.add(f)
                }
            }
        }
    }

    private fun matchesDuration(file: File, knownMs: Long): Boolean {
        if (minDurationSec <= 0) return true
        val ms = if (knownMs > 0L) knownMs else readDurationMs(file)
        if (ms <= 0L) return true
        return (ms / 1000L) >= minDurationSec
    }

    private fun readDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: -1L
        } catch (_: Exception) {
            -1L
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    fun getPlaylist(): List<File> = playlist.toList()
    fun getCurrentFile(): File? = playlist.getOrNull(currentIndex)
    fun getActiveListName(): String? = activeListName
    fun isPlayingNow(): Boolean = isPlaying
    fun getProfileName(): String = profiles[profileIndex]
    fun getSeekSeconds(): Int = seekSeconds
    fun getMinDurationSec(): Int = minDurationSec
    fun isRepeatOne(): Boolean = repeatOne
    fun isShuffleEnabled(): Boolean = shuffleEnabled
    fun isChainEnabled(): Boolean = chainEnabled

    fun togglePlayPause() {
        if (isPlaying) {
            pausePlayback()
        } else {
            if (playlist.isEmpty()) scanAudios(announce = false)
            if (playlist.isEmpty()) {
                notifyState()
                return
            }
            if (currentIndex !in playlist.indices) {
                currentIndex = resolveIndexForScope(activeListName ?: libraryKey, playlist)
            }
            val mp = mediaPlayer
            if (mp != null && currentIndex in playlist.indices) {
                try {
                    mp.start()
                    isPlaying = true
                    updateMediaSessionState(PlaybackStateCompat.STATE_PLAYING)
                    updateNotification()
                    notifyState()
                    return
                } catch (_: IllegalStateException) {
                    playCurrent()
                    return
                }
            }
            playCurrent()
        }
    }

    fun pausePlayback() {
        mediaPlayer?.let { if (it.isPlaying) it.pause() }
        isPlaying = false
        updateMediaSessionState(PlaybackStateCompat.STATE_PAUSED)
        updateNotification()
        notifyState()
    }

    fun playCurrent() {
        val file = getCurrentFile() ?: return
        rememberCurrentScopePosition()
        releaseEffects()
        mediaPlayer?.release()
        mediaPlayer = null

        val mp = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            setDataSource(file.absolutePath)
            setOnPreparedListener { player ->
                attachEffects(player.audioSessionId)
                applyProfileLive()
                player.start()
                this@AudioPlaybackService.isPlaying = true
                updateMediaMetadata(file)
                updateMediaSessionState(PlaybackStateCompat.STATE_PLAYING)
                updateNotification()
                notifyState()
            }
            setOnCompletionListener { handleTrackCompleted() }
            setOnErrorListener { _, _, _ ->
                this@AudioPlaybackService.isPlaying = false
                notifyState()
                true
            }
            prepareAsync()
        }
        mediaPlayer = mp
    }

    private fun handleTrackCompleted() {
        if (repeatOne) {
            mediaPlayer?.seekTo(0)
            mediaPlayer?.start()
            return
        }
        if (shuffleEnabled && playlist.size > 1) {
            var next = Random.nextInt(playlist.size)
            if (next == currentIndex) next = (currentIndex + 1) % playlist.size
            currentIndex = next
            playCurrent()
            return
        }
        if (chainEnabled && currentIndex + 1 < playlist.size) {
            currentIndex += 1
            playCurrent()
        } else {
            isPlaying = false
            updateMediaSessionState(PlaybackStateCompat.STATE_PAUSED)
            updateNotification()
            notifyState()
        }
    }

    fun nextTrack() {
        if (playlist.isEmpty()) return
        currentIndex = if (shuffleEnabled && playlist.size > 1) {
            Random.nextInt(playlist.size)
        } else {
            (currentIndex + 1) % playlist.size
        }
        playCurrent()
    }

    fun previousTrack() {
        if (playlist.isEmpty()) return
        currentIndex = if (currentIndex - 1 < 0) playlist.lastIndex else currentIndex - 1
        playCurrent()
    }

    fun seekForward() {
        val mp = mediaPlayer ?: return
        val target = (mp.currentPosition + seekSeconds * 1000).coerceAtMost(mp.duration)
        mp.seekTo(target)
        updateMediaSessionState(if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED)
    }

    fun seekBackward() {
        val mp = mediaPlayer ?: return
        val target = (mp.currentPosition - seekSeconds * 1000).coerceAtLeast(0)
        mp.seekTo(target)
        updateMediaSessionState(if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED)
    }

    fun cycleSeekSeconds(): Int {
        val steps = listOf(5, 10, 15, 20, 30)
        val idx = steps.indexOf(seekSeconds)
        seekSeconds = steps[(idx + 1) % steps.size]
        savePrefs()
        speak("Salto de $seekSeconds segundos.")
        notifyState()
        return seekSeconds
    }

    fun cycleMinDuration(): Int {
        val steps = listOf(0, 30, 60, 120)
        val idx = steps.indexOf(minDurationSec)
        minDurationSec = steps[(idx + 1) % steps.size]
        savePrefs()
        val label = if (minDurationSec == 0) "Ocultar cortos desactivado." else "Ocultar audios menores a $minDurationSec segundos."
        speak(label)
        scanAudios(announce = false)
        return minDurationSec
    }

    fun toggleRepeatOne(): Boolean {
        repeatOne = !repeatOne
        savePrefs()
        notifyState()
        return repeatOne
    }

    fun toggleShuffle(): Boolean {
        shuffleEnabled = !shuffleEnabled
        savePrefs()
        notifyState()
        return shuffleEnabled
    }

    fun toggleChain(): Boolean {
        chainEnabled = !chainEnabled
        savePrefs()
        notifyState()
        return chainEnabled
    }

    fun cycleProfileLive(): String {
        profileIndex = (profileIndex + 1) % profiles.size
        savePrefs()
        applyProfileLive()
        notifyState()
        return getProfileName()
    }

    private fun attachEffects(sessionId: Int) {
        if (sessionId == 0) return
        try {
            equalizer = Equalizer(0, sessionId).apply { enabled = true }
            bassBoost = BassBoost(0, sessionId).apply { enabled = true }
            loudnessEnhancer = LoudnessEnhancer(sessionId).apply { enabled = true }
        } catch (_: Exception) {}
    }

    private fun applyProfileLive() {
        val eq = equalizer
        val bb = bassBoost
        val le = loudnessEnhancer
        try {
            when (profileIndex) {
                0 -> {
                    bb?.setStrength(0)
                    le?.setTargetGain(0)
                    eq?.let {
                        for (i in 0 until it.numberOfBands) it.setBandLevel(i.toShort(), 0)
                    }
                }
                1 -> {
                    bb?.setStrength(750)
                    le?.setTargetGain(300)
                    eq?.let {
                        val range = it.bandLevelRange
                        val low = (range[0] * 0.65).toInt().toShort()
                        it.setBandLevel(0, low)
                        if (it.numberOfBands > 1) it.setBandLevel(1, (low / 2).toShort())
                    }
                }
                2 -> {
                    bb?.setStrength(100)
                    le?.setTargetGain(500)
                    eq?.let {
                        val range = it.bandLevelRange
                        val mid = (range[1] * 0.55).toInt().toShort()
                        val midIdx = (it.numberOfBands / 2).coerceIn(0, it.numberOfBands - 1)
                        it.setBandLevel(midIdx.toShort(), mid)
                    }
                }
                else -> {
                    bb?.setStrength(500)
                    le?.setTargetGain(700)
                    eq?.let {
                        val range = it.bandLevelRange
                        val edge = (range[1] * 0.45).toInt().toShort()
                        it.setBandLevel(0, edge)
                        val last = (it.numberOfBands - 1).coerceAtLeast(0)
                        it.setBandLevel(last.toShort(), edge)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun releaseEffects() {
        try { equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
    }

    fun deleteCurrentFile(): DeleteResult {
        val file = getCurrentFile() ?: return DeleteResult.Failed("No hay audio seleccionado.")
        val targetPath = file.absolutePath
        val mediaUri = findMediaStoreUri(targetPath)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mediaUri != null) {
            val pi = MediaStore.createDeleteRequest(contentResolver, listOf(mediaUri))
            return DeleteResult.NeedsPermission(pi.intentSender, targetPath)
        }
        if (mediaUri != null) {
            try {
                val rows = contentResolver.delete(mediaUri, null, null)
                if (rows > 0) {
                    finalizeFileDeletion(targetPath)
                    return DeleteResult.Deleted
                }
            } catch (sec: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sec is RecoverableSecurityException) {
                    return DeleteResult.NeedsPermission(sec.userAction.actionIntent.intentSender, targetPath)
                }
            } catch (_: Exception) {}
        }
        val deleted = try { file.delete() } catch (_: Exception) { false }
        return if (deleted) {
            finalizeFileDeletion(targetPath)
            DeleteResult.Deleted
        } else {
            DeleteResult.Failed("Android bloqueó la eliminación del archivo.")
        }
    }

    fun finalizeFileDeletion(targetPath: String) {
        val idx = playlist.indexOfFirst { it.absolutePath == targetPath }
        val wasPlaying = isPlaying
        val scopeKey = activeListName ?: libraryKey
        sessionPositions.remove(scopeKey)
        if (idx >= 0) {
            playlist.removeAt(idx)
            if (playlist.isEmpty()) {
                currentIndex = -1
                pausePlayback()
                releaseEffects()
                mediaPlayer?.release()
                mediaPlayer = null
                notifyState()
                return
            }
            currentIndex = idx.coerceIn(0, playlist.lastIndex)
            rememberCurrentScopePosition()
            if (wasPlaying) {
                playCurrent()
            } else {
                releaseEffects()
                mediaPlayer?.release()
                mediaPlayer = null
                notifyState()
            }
        } else {
            notifyState()
        }
    }

    private fun findMediaStoreUri(path: String): android.net.Uri? {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media._ID)
        val selection = "${MediaStore.Audio.Media.DATA} = ?"
        contentResolver.query(collection, projection, selection, arrayOf(path), null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID))
                return ContentUris.withAppendedId(collection, id)
            }
        }
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> togglePlayPause()
            ACTION_NEXT -> nextTrack()
            ACTION_PREV -> previousTrack()
            ACTION_STOP -> stopServiceSelf()
        }
        return START_STICKY
    }

    private fun stopServiceSelf() {
        pausePlayback()
        releaseEffects()
        mediaPlayer?.release()
        mediaPlayer = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun initMediaSession() {
        val session = MediaSessionCompat(this, "TroyaBibliotecaSession")
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() = togglePlayPause()
            override fun onPause() = pausePlayback()
            override fun onSkipToNext() = nextTrack()
            override fun onSkipToPrevious() = previousTrack()
            override fun onStop() = stopServiceSelf()
        })
        session.isActive = true
        mediaSession = session
        updateMediaSessionState(PlaybackStateCompat.STATE_NONE)
    }

    private fun updateMediaMetadata(file: File) {
        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, file.nameWithoutExtension)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Troya Biblioteca")
            .build()
        mediaSession?.setMetadata(meta)
    }

    private fun updateMediaSessionState(state: Int) {
        val pos = mediaPlayer?.currentPosition?.toLong() ?: 0L
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_STOP
        val pb = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, pos, if (state == PlaybackStateCompat.STATE_PLAYING) 1.0f else 0.0f)
            .build()
        mediaSession?.setPlaybackState(pb)
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TroyaBiblioteca:WakeLock").apply {
            acquire(12 * 60 * 60 * 1000L)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Troya Biblioteca", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prevIntent = PendingIntent.getService(
            this, 1, Intent(this, AudioPlaybackService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIntent = PendingIntent.getService(
            this, 2, Intent(this, AudioPlaybackService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nextIntent = PendingIntent.getService(
            this, 3, Intent(this, AudioPlaybackService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = getCurrentFile()?.nameWithoutExtension ?: "Listo para reproducir"
        val toggleLabel = if (isPlaying) "Pausar" else "Reproducir"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Troya Biblioteca")
            .setContentText(title)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .addAction(android.R.drawable.ic_media_previous, "Anterior", prevIntent)
            .addAction(android.R.drawable.ic_media_pause, toggleLabel, toggleIntent)
            .addAction(android.R.drawable.ic_media_next, "Siguiente", nextIntent)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun notifyState() {
        onStateChanged?.invoke()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        releaseEffects()
        mediaPlayer?.release()
        mediaPlayer = null
        mediaSession?.release()
        tts?.stop()
        tts?.shutdown()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "troya_playback_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_TOGGLE = "com.kral.troyabiblioteca.TOGGLE"
        const val ACTION_NEXT = "com.kral.troyabiblioteca.NEXT"
        const val ACTION_PREV = "com.kral.troyabiblioteca.PREV"
        const val ACTION_STOP = "com.kral.troyabiblioteca.STOP"
    }
}
