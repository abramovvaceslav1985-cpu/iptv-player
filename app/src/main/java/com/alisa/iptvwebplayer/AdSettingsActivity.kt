package com.alisa.iptvwebplayer

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class AdSettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val current = prefs.getString("ad_keywords", "") ?: ""

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(48, 48, 48, 48)

        val title = TextView(this)
        title.text = "Ключевые слова для вырезания рекламы"
        title.textSize = 18f
        title.setPadding(0, 0, 0, 24)
        layout.addView(title)

        val hint = TextView(this)
        hint.text = "Введите слова или домены через запятую. Сегменты плейлиста, содержащие любое из этих слов, будут вырезаны. Пример: adfox, /promo/, reklama.example.com"
        hint.textSize = 14f
        hint.setPadding(0, 0, 0, 24)
        layout.addView(hint)

        val input = EditText(this)
        input.setText(current)
        input.minLines = 4
        input.gravity = android.view.Gravity.TOP
        layout.addView(input)

        val save = Button(this)
        save.text = "Сохранить"
        save.setOnClickListener {
            prefs.edit().putString("ad_keywords", input.text.toString()).apply()
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
            finish()
        }
        layout.addView(save)

        setContentView(layout)
    }
}
