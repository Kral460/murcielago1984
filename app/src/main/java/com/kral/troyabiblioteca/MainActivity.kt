package com.kral.troyabiblioteca

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var tts: TextToSpeech? = null
    private var ttsListo = false
    private var encadenar = true
    private var aleatorio = false
    private var idxPerfil = 0
    private val perfiles = listOf(
        "ATMOS_DSP" to "Perfil Atmos-DSP (amplitud y graves)",
        "GRAVES" to "Perfil Graves potentes",
        "VOCES" to "Perfil Voces claras",
        "PLANO" to "Perfil Plano sin efectos"
    )

    private lateinit var tvEstado: TextView
    private lateinit var btnPerfil: Button

    private val receptorEstado = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val msg = intent?.getStringExtra(AudioPlaybackService.EXTRA_MENSAJE) ?: return
            tvEstado.text = msg
        }
    }

    private val pedirPermisos = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        enviarComandoServicio("SCAN")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val modelo = Build.MODEL ?: ""
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                ttsListo = true
            }
        }

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }

        val titulo = TextView(this).apply {
            text = "Troya Biblioteca"
            textSize = 24f
            gravity = Gravity.START
        }

        tvEstado = TextView(this).apply {
            text = "Equipo: $modelo\nListo para escanear audios y probar audifonos."
            textSize = 16f
            setPadding(0, 20, 0, 30)
        }

        val btnEscanear = Button(this).apply {
            text = "Escanear audios locales"
            setOnClickListener { asegurarPermisosYComandar("SCAN") }
        }

        val btnReproducir = Button(this).apply {
            text = "Reproducir"
            setOnClickListener { asegurarPermisosYComandar("PLAY") }
        }

        val btnPausar = Button(this).apply {
            text = "Pausar"
            setOnClickListener { enviarComandoServicio("PAUSE") }
        }

        val btnAnterior = Button(this).apply {
            text = "Anterior"
            setOnClickListener { enviarComandoServicio("PREV") }
        }

        val btnSiguiente = Button(this).apply {
            text = "Siguiente"
            setOnClickListener { enviarComandoServicio("NEXT") }
        }

        val btnEncadenar = Button(this).apply {
            text = "Encadenar: activado"
            setOnClickListener {
                encadenar = !encadenar
                text = if (encadenar) "Encadenar: activado" else "Encadenar: desactivado"
                enviarComandoServicio("PLAY")
            }
        }

        val btnAleatorio = Button(this).apply {
            text = "Aleatorio: desactivado"
            setOnClickListener {
                aleatorio = !aleatorio
                text = if (aleatorio) "Aleatorio: activado" else "Aleatorio: desactivado"
            }
        }

        btnPerfil = Button(this).apply {
            text = perfiles[idxPerfil].second
            setOnClickListener {
                idxPerfil = (idxPerfil + 1) % perfiles.size
                text = perfiles[idxPerfil].second
                enviarComandoServicio("PLAY")
                hablar(text.toString())
            }
        }

        val btnDetener = Button(this).apply {
            text = "Detener servicio"
            setOnClickListener { enviarComandoServicio("STOP") }
        }

        root.addView(titulo)
        root.addView(tvEstado)
        root.addView(btnEscanear)
        root.addView(btnReproducir)
        root.addView(btnPausar)
        root.addView(btnAnterior)
        root.addView(btnSiguiente)
        root.addView(btnEncadenar)
        root.addView(btnAleatorio)
        root.addView(btnPerfil)
        root.addView(btnDetener)
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun asegurarPermisosYComandar(accion: String) {
        val permisos = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permisos.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permisos.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                permisos.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (permisos.isNotEmpty()) {
            pedirPermisos.launch(permisos.toTypedArray())
        } else {
            enviarComandoServicio(accion)
        }
    }

    private fun enviarComandoServicio(accion: String) {
        val intent = Intent(this, AudioPlaybackService::class.java).apply {
            putExtra(AudioPlaybackService.EXTRA_ACCION, accion)
            putExtra(AudioPlaybackService.EXTRA_ENCADENAR, encadenar)
            putExtra(AudioPlaybackService.EXTRA_ALEATORIO, aleatorio)
            putExtra(AudioPlaybackService.EXTRA_PERFIL_DSP, perfiles[idxPerfil].first)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun hablar(texto: String) {
        if (ttsListo) {
            tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "dsp")
        }
    }

    override fun onStart() {
        super.onStart()
        val filtro = IntentFilter(AudioPlaybackService.ACCION_ESTADO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receptorEstado, filtro, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receptorEstado, filtro)
        }
    }

    override fun onStop() {
        runCatching { unregisterReceiver(receptorEstado) }
        super.onStop()
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
