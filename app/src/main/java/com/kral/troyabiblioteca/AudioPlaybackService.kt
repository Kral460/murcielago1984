package com.kral.troyabiblioteca

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.MediaStore
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import java.io.File
import kotlin.random.Random

class AudioPlaybackService : Service() {

    companion object {
        const val CANAL_ID = "troya_audio_canal"
        const val NOTIF_ID = 1042
        const val EXTRA_ACCION = "accion"
        const val EXTRA_ENCADENAR = "encadenar"
        const val EXTRA_ALEATORIO = "aleatorio"
        const val EXTRA_PERFIL_DSP = "perfil_dsp"
        const val ACCION_ESTADO = "com.kral.troyabiblioteca.ESTADO_AUDIO"
        const val EXTRA_MENSAJE = "mensaje"
    }

    private var mediaSession: MediaSessionCompat? = null
    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudness: LoudnessEnhancer? = null

    private var cola: ArrayList<String> = arrayListOf()
    private var indice = 0
    private var encadenar = true
    private var aleatorio = false
    private var perfilDsp = "ATMOS_DSP"

    override fun onCreate() {
        super.onCreate()
        crearCanal()
        adquirirWakeLock()
        configurarMediaSession()
        escanearAudiosLocales()
        startForeground(NOTIF_ID, construirNotificacion("Listo. Pistas: ${cola.size}"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            encadenar = intent.getBooleanExtra(EXTRA_ENCADENAR, encadenar)
            aleatorio = intent.getBooleanExtra(EXTRA_ALEATORIO, aleatorio)
            val nuevoPerfil = intent.getStringExtra(EXTRA_PERFIL_DSP)
            if (!nuevoPerfil.isNullOrBlank()) {
                perfilDsp = nuevoPerfil
                aplicarEfectosAudio()
            }

            when (intent.getStringExtra(EXTRA_ACCION)) {
                "SCAN" -> {
                    escanearAudiosLocales()
                    notificarEstado("Escaneados ${cola.size} audios.")
                }
                "PLAY" -> reproducirActual()
                "PAUSE" -> pausar()
                "NEXT" -> siguientePista()
                "PREV" -> anteriorPista()
                "SEEK_FWD" -> saltarSegundos(10_000)
                "SEEK_REW" -> saltarSegundos(-10_000)
                "STOP" -> detenerServicio()
            }
        }
        return START_STICKY
    }

    private fun escanearAudiosLocales() {
        val encontrados = linkedSetOf<String>()
        runCatching {
            val proyeccion = arrayOf(MediaStore.Audio.Media.DATA)
            val seleccion = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DATA} LIKE '%.mp3' OR ${MediaStore.Audio.Media.DATA} LIKE '%.m4a' OR ${MediaStore.Audio.Media.DATA} LIKE '%.wav' OR ${MediaStore.Audio.Media.DATA} LIKE '%.ogg'"
            contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                proyeccion,
                seleccion,
                null,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { cursor ->
                val colData = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                while (cursor.moveToNext()) {
                    val ruta = cursor.getString(colData)
                    if (!ruta.isNullOrBlank() && File(ruta).exists()) {
                        encontrados.add(ruta)
                    }
                }
            }
        }

        if (encontrados.isEmpty()) {
            val carpetas = listOf(
                "/storage/emulated/0/Music",
                "/storage/emulated/0/Download",
                "/storage/emulated/0/Podcasts"
            )
            val extValidas = setOf("mp3", "m4a", "wav", "ogg", "flac", "opus")
            for (carpeta in carpetas) {
                val dir = File(carpeta)
                if (dir.exists() && dir.isDirectory) {
                    dir.walkTopDown().maxDepth(2).forEach { archivo ->
                        if (archivo.isFile) {
                            val ext = archivo.extension.lowercase()
                            if (ext in extValidas) {
                                encontrados.add(archivo.absolutePath)
                            }
                        }
                    }
                }
            }
        }

        cola = ArrayList(encontrados.take(200))
        indice = 0
    }

    private fun configurarMediaSession() {
        mediaSession = MediaSessionCompat(this, "TroyaAudioSession").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = reproducirActual()
                override fun onPause() = pausar()
                override fun onSkipToNext() = siguientePista()
                override fun onSkipToPrevious() = anteriorPista()
            })
            isActive = true
        }
        actualizarEstado(PlaybackStateCompat.STATE_PAUSED)
    }

    private fun reproducirActual() {
        if (cola.isEmpty()) {
            escanearAudiosLocales()
        }
        if (cola.isEmpty()) {
            actualizarEstado(PlaybackStateCompat.STATE_STOPPED)
            notificarEstado("No se encontraron audios locales para reproducir.")
            return
        }
        if (indice !in cola.indices) indice = 0
        val ruta = cola[indice]
        val nombre = File(ruta).name

        runCatching {
            liberarEfectos()
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(ruta)
                setOnPreparedListener { mp ->
                    configurarEfectos(mp.audioSessionId)
                    mp.start()
                    actualizarEstado(PlaybackStateCompat.STATE_PLAYING)
                    notificarEstado("Reproduciendo (${indice + 1}/${cola.size}): $nombre")
                }
                setOnCompletionListener {
                    if (encadenar) {
                        siguientePista()
                    } else {
                        actualizarEstado(PlaybackStateCompat.STATE_PAUSED)
                        notificarEstado("Finalizado: $nombre")
                    }
                }
                prepareAsync()
            }
        }.onFailure {
            actualizarEstado(PlaybackStateCompat.STATE_PAUSED)
            notificarEstado("Error al abrir: $nombre")
        }
    }

    private fun configurarEfectos(audioSessionId: Int) {
        if (audioSessionId == 0) return
        runCatching {
            equalizer = Equalizer(0, audioSessionId).apply { enabled = true }
            bassBoost = BassBoost(0, audioSessionId).apply { enabled = true }
            loudness = LoudnessEnhancer(audioSessionId).apply { enabled = true }
            aplicarEfectosAudio()
        }
    }

    private fun aplicarEfectosAudio() {
        runCatching {
            val eq = equalizer ?: return
            val bandas = eq.numberOfBands.toInt()
            val rango = eq.bandLevelRange
            val minDb = rango[0].toInt()
            val maxDb = rango[1].toInt()

            when (perfilDsp) {
                "ATMOS_DSP" -> {
                    for (b in 0 until bandas) {
                        val factor = when {
                            b == 0 -> 0.85f
                            b == bandas - 1 -> 0.75f
                            b == bandas / 2 -> -0.15f
                            else -> 0.35f
                        }
                        val nivel = (factor * maxDb).toInt().coerceIn(minDb, maxDb)
                        eq.setBandLevel(b.toShort(), nivel.toShort())
                    }
                    bassBoost?.setStrength(750)
                    loudness?.setTargetGain(900)
                }
                "GRAVES" -> {
                    for (b in 0 until bandas) {
                        val factor = if (b <= 1) 0.95f else 0.10f
                        val nivel = (factor * maxDb).toInt().coerceIn(minDb, maxDb)
                        eq.setBandLevel(b.toShort(), nivel.toShort())
                    }
                    bassBoost?.setStrength(950)
                    loudness?.setTargetGain(700)
                }
                "VOCES" -> {
                    for (b in 0 until bandas) {
                        val factor = if (b in 1..(bandas - 2)) 0.65f else 0.0f
                        val nivel = (factor * maxDb).toInt().coerceIn(minDb, maxDb)
                        eq.setBandLevel(b.toShort(), nivel.toShort())
                    }
                    bassBoost?.setStrength(250)
                    loudness?.setTargetGain(650)
                }
                else -> {
                    for (b in 0 until bandas) {
                        eq.setBandLevel(b.toShort(), 0)
                    }
                    bassBoost?.setStrength(0)
                    loudness?.setTargetGain(0)
                }
            }
        }
    }

    private fun liberarEfectos() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        bassBoost = null
        loudness = null
    }

    private fun pausar() {
        runCatching {
            if (player?.isPlaying == true) {
                player?.pause()
            }
        }
        actualizarEstado(PlaybackStateCompat.STATE_PAUSED)
        notificarEstado("Pausado")
    }

    private fun siguientePista() {
        if (cola.isEmpty()) {
            escanearAudiosLocales()
            if (cola.isEmpty()) return
        }
        indice = if (aleatorio && cola.size > 1) {
            Random.nextInt(cola.size)
        } else {
            (indice + 1) % cola.size
        }
        reproducirActual()
    }

    private fun anteriorPista() {
        if (cola.isEmpty()) {
            escanearAudiosLocales()
            if (cola.isEmpty()) return
        }
        indice = if (indice - 1 < 0) cola.size - 1 else indice - 1
        reproducirActual()
    }

    private fun saltarSegundos(deltaMs: Int) {
        runCatching {
            val mp = player ?: return
            val destino = (mp.currentPosition + deltaMs).coerceIn(0, mp.duration)
            mp.seekTo(destino)
        }
    }

    private fun actualizarEstado(estado: Int) {
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_SEEK_TO
            )
            .setState(estado, player?.currentPosition?.toLong() ?: 0L, 1.0f)
            .build()
        mediaSession?.setPlaybackState(state)
    }

    private fun pendingAccion(accion: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, AudioPlaybackService::class.java).apply {
            putExtra(EXTRA_ACCION, accion)
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun construirNotificacion(texto: String): Notification {
        val intentApp = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intentApp,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CANAL_ID)
            .setContentTitle("Troya Biblioteca")
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_media_previous, "Anterior", pendingAccion("PREV", 11))
            .addAction(android.R.drawable.ic_media_pause, "Pausar", pendingAccion("PAUSE", 12))
            .addAction(android.R.drawable.ic_media_next, "Siguiente", pendingAccion("NEXT", 13))
            .setOngoing(true)
            .build()
    }

    private fun notificarEstado(texto: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, construirNotificacion(texto))
        val broadcast = Intent(ACCION_ESTADO).apply {
            putExtra(EXTRA_MENSAJE, texto)
        }
        sendBroadcast(broadcast)
    }

    private fun crearCanal() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(
                CANAL_ID,
                "Reproduccion Troya Biblioteca",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(canal)
        }
    }

    private fun adquirirWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TroyaBiblioteca:AudioLock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun detenerServicio() {
        liberarEfectos()
        runCatching {
            player?.stop()
            player?.release()
            player = null
        }
        mediaSession?.isActive = false
        mediaSession?.release()
        liberarWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun liberarWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    override fun onDestroy() {
        detenerServicio()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
