package ru.libra.music

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import ru.libra.music.ui.FilesPicker
import ru.libra.music.ui.ImagePicker
import ru.libra.music.offline.Offline

class MainActivity : ComponentActivity() {
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        ImagePicker.pending?.complete(uri)
        ImagePicker.pending = null
    }

    private val filesPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        FilesPicker.pending?.complete(uris)
        FilesPicker.pending = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        Offline.install()
        ImagePicker.launch = { picker.launch("image/*") }
        FilesPicker.launch = { filesPicker.launch(arrayOf("audio/*", "application/zip", "application/x-7z-compressed", "application/x-rar-compressed",
            "application/vnd.rar", "application/x-tar", "application/gzip", "application/x-bzip2", "application/x-xz", "application/octet-stream")) }
        setContent { App() }
    }

    override fun onStart() {
        super.onStart()
        AppVisibility.onChange?.invoke(true)
    }

    override fun onStop() {
        AppVisibility.onChange?.invoke(false)
        super.onStop()
    }
}
