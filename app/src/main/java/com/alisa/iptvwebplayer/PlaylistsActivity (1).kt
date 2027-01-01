package com.alisa.iptvwebplayer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class PlaylistsActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_playlists)

        urlInput = findViewById(R.id.urlInputPl)

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        urlInput.setText(prefs.getString("last_url", ""))

        findViewById<Button>(R.id.btnLoadPl).setOnClickListener { saveFromInput() }
        findViewById<Button>(R.id.btnPickFilePl).setOnClickListener { openFilePicker() }
        findViewById<Button>(R.id.btnDeletePl).setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.btnClosePl).setOnClickListener { finish() }

        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveFromInput()
                true
            } else {
                false
            }
        }
    }

    private fun saveFromInput() {
        val raw = urlInput.text.toString().trim().replace("\n", "").replace(" ", "")
        if (raw.isEmpty()) {
            Toast.makeText(this, "Введите ссылку на плейлист", Toast.LENGTH_SHORT).show()
            return
        }
        val url = if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("content://")) {
            raw
        } else {
            "https://" + raw
        }
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .putString("last_url", url)
            .putLong("url_saved_at", System.currentTimeMillis())
            .remove("last_file_uri")
            .putBoolean("playlist_changed", true)
            .apply()
        Toast.makeText(this, "Плейлист сохранён", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        try {
            startActivityForResult(intent, REQUEST_PICK_PLAYLIST)
        } catch (e: Exception) {
            Toast.makeText(this, "Файловый менеджер не найден - установите проводник из Google Play на ТВ", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_PLAYLIST && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // Не критично: доступ может быть и без сохранения
            }
            getSharedPreferences("prefs", MODE_PRIVATE).edit()
                .putString("last_file_uri", uri.toString())
                .putLong("file_saved_at", System.currentTimeMillis())
                .remove("last_url")
                .putBoolean("playlist_changed", true)
                .apply()
            finish()
        }
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle("Удалить плейлист?")
            .setMessage("Список каналов будет очищен, сохранённая ссылка удалена.")
            .setPositiveButton("Удалить") { _, _ -> deletePlaylist() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun deletePlaylist() {
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .remove("last_url")
            .remove("last_file_uri")
            .putBoolean("playlist_changed", true)
            .apply()
        Toast.makeText(this, "Плейлист удалён", Toast.LENGTH_SHORT).show()
        finish()
    }

    companion object {
        private const val REQUEST_PICK_PLAYLIST = 1002
    }
}
