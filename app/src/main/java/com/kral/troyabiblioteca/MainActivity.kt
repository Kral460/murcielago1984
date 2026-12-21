package com.kral.troyabiblioteca

import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var tts: TextToSpeech? = null
    private var ttsListo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val marca = (Build.MANUFACTURER ?: "").lowercase(Locale.ROOT)
        val modelo = Build.MODEL ?: ""
        val esXiaomi = marca.contains("xiaomi") || marca.contains("redmi") || marca.contains("poco")
        val perfilControl = if (esXiaomi) {
            "Perfil Xiaomi/POCO: respaldo Jieshuo activo"
        } else {
            "Perfil estandar: MediaSession y volumen"
        }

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
            contentDescription = "Troya Biblioteca, etapa 1 lista"
        }

        val info = TextView(this).apply {
            text = "Equipo: $modelo\n$perfilControl\nBase compilable lista para Etapa 2."
            textSize = 16f
            setPadding(0, 20, 0, 30)
        }

        val btnProbarVoz = Button(this).apply {
            text = "Probar voz del sistema"
            contentDescription = "Probar voz del sistema"
            setOnClickListener {
                val msg = "Troya Biblioteca lista en $modelo. $perfilControl"
                if (ttsListo) {
                    tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "etapa1")
                }
            }
        }

        root.addView(titulo)
        root.addView(info)
        root.addView(btnProbarVoz)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
