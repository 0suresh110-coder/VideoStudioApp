package com.example.videostudio

import android.content.ContentValues
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var videoView: VideoView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView

    private var selectedVideoUri: Uri? = null
    private var selectedBgPhotoUri: Uri? = null
    private var processedVideoFile: File? = null

    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            selectedVideoUri = uri
            processedVideoFile = null
            playVideo(uri)
            tvStatus.text = "वीडियो तैयार है! अब BG PHOTO चुनें या सीधा BG हटाएं"
        }
    }

    private val pickBgPhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            selectedBgPhotoUri = uri
            tvStatus.text = "बैकग्राउंड फोटो चुन ली गई है! अब 'BG हटाएं' दबाएं"
            Toast.makeText(this, "फोटो सेलेक्ट हो गई!", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        videoView = findViewById(R.id.videoView)
        progressBar = findViewById(R.id.progressBar)
        tvStatus = findViewById(R.id.tvStatus)

        val btnSelectVideo: Button = findViewById(R.id.btnSelectVideo)
        val btnSelectBgPhoto: Button = findViewById(R.id.btnSelectBgPhoto)
        val btnRemoveBg: Button = findViewById(R.id.btnRemoveBg)
        val btnSaveVideo: Button = findViewById(R.id.btnSaveVideo)

        val mediaController = MediaController(this)
        mediaController.setAnchorView(videoView)
        videoView.setMediaController(mediaController)

        btnSelectVideo.setOnClickListener {
            pickVideoLauncher.launch("video/*")
        }

        btnSelectBgPhoto.setOnClickListener {
            pickBgPhotoLauncher.launch("image/*")
        }

        btnRemoveBg.setOnClickListener {
            val videoUri = selectedVideoUri
            if (videoUri == null) {
                Toast.makeText(this, "कृपया पहले कोई वीडियो चुनें", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            progressBar.visibility = View.VISIBLE
            tvStatus.text = "बैकग्राउंड बदला जा रहा है... 0%"

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val resultFile = BgRemoverHelper.processVideo(
                        context = this@MainActivity,
                        inputUri = videoUri,
                        bgImageUri = selectedBgPhotoUri,
                        bgColor = Color.GREEN
                    ) { progress ->
                        runOnUiThread {
                            tvStatus.text = "बैकग्राउंड बदला जा रहा है... $progress%"
                        }
                    }

                    processedVideoFile = resultFile

                    withContext(Dispatchers.Main) {
                        progressBar.visibility = View.GONE
                        tvStatus.text = "बैकग्राउंड बदल गया! नीचे से Save करें"
                        playVideo(Uri.fromFile(resultFile))
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        progressBar.visibility = View.GONE
                        tvStatus.text = "त्रुटि हुई: ${e.message}"
                        Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        btnSaveVideo.setOnClickListener {
            val file = processedVideoFile
            if (file == null || !file.exists()) {
                Toast.makeText(this, "सेव करने के लिए पहले वीडियो का बैकग्राउंड हटाएं", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            saveVideoToGallery(file)
        }
    }

    private fun playVideo(uri: Uri) {
        videoView.setZOrderMediaOverlay(true)
        videoView.setVideoURI(uri)
        videoView.setOnPreparedListener { mp ->
            mp.isLooping = true
            videoView.start()
        }
    }

    private fun saveVideoToGallery(videoFile: File) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "VideoStudio_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VideoStudio")
            }

            val resolver = contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)

            if (uri != null) {
                resolver.openOutputStream(uri)?.use { outputStream ->
                    FileInputStream(videoFile).use { inputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                Toast.makeText(this, "वीडियो गैलरी (Movies/VideoStudio) में सेव हो गया!", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "सेव करने में समस्या: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
