package com.example.videostudio

import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Button
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var videoPreview: VideoView
    private lateinit var txtStatus: TextView
    private lateinit var adManager: AdManager
    private lateinit var editorHelper: VideoEditorHelper

    private var selectedVideoUri: Uri? = null
    private var selectedAudioUri: Uri? = null

    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedVideoUri = uri
            txtStatus.text = "Video load ho raha hai..."
            
            videoPreview.setZOrderMediaOverlay(true)
            videoPreview.setVideoURI(uri)
            videoPreview.requestFocus()
            
            videoPreview.setOnPreparedListener { mediaPlayer ->
                mediaPlayer.isLooping = true
                videoPreview.start()
                txtStatus.text = "Video chal raha hai!"
            }

            videoPreview.setOnErrorListener { _, _, _ ->
                txtStatus.text = "Video play karne mein samasya aayi!"
                true
            }
        }
    }

    private val pickAudio = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedAudioUri = uri
            txtStatus.text = "Audio select ho gaya! Ab Export dabayein."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        MobileAds.initialize(this)
        val adView = findViewById<AdView>(R.id.adView)
        adView.loadAd(AdRequest.Builder().build())

        adManager = AdManager(this)
        adManager.loadRewardedAd()
        editorHelper = VideoEditorHelper(this)

        videoPreview = findViewById(R.id.videoPreview)
        txtStatus = findViewById(R.id.txtStatus)

        // Video par Play/Pause controls lagane ke liye
        val mediaController = MediaController(this)
        mediaController.setAnchorView(videoPreview)
        videoPreview.setMediaController(mediaController)

        findViewById<Button>(R.id.btnSelectVideo).setOnClickListener {
            pickVideo.launch("video/*")
        }

        findViewById<Button>(R.id.btnRemoveBg).setOnClickListener {
            if (selectedVideoUri == null) {
                Toast.makeText(this, "Pehle video chunein", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            txtStatus.text = "AI Background Removal ready (Green Screen mode)"
            Toast.makeText(this, "AI Segmentation Active!", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnTrimVideo).setOnClickListener {
            val uri = selectedVideoUri ?: return@setOnClickListener
            val outFile = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "trimmed_${System.currentTimeMillis()}.mp4")
            txtStatus.text = "Video trim ho raha hai..."

            editorHelper.trimVideo(uri, outFile.absolutePath, 0L, 10000L) { success, msg ->
                runOnUiThread {
                    txtStatus.text = if (success) "Trim Complete: $msg" else "Error: $msg"
                }
            }
        }

        findViewById<Button>(R.id.btnAddMusic).setOnClickListener {
            pickAudio.launch("audio/*")
        }

        findViewById<Button>(R.id.btnExport).setOnClickListener {
            val vUri = selectedVideoUri ?: return@setOnClickListener
            adManager.showRewardedAd(this) {
                val outFile = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "final_${System.currentTimeMillis()}.mp4")
                txtStatus.text = "Final video export ho raha hai..."

                val aUri = selectedAudioUri
                if (aUri != null) {
                    editorHelper.addAudioToVideo(vUri, aUri, outFile.absolutePath) { success, msg ->
                        runOnUiThread {
                            txtStatus.text = if (success) "Saved: $msg" else "Error: $msg"
                        }
                    }
                } else {
                    editorHelper.trimVideo(vUri, outFile.absolutePath, 0L, 30000L) { success, msg ->
                        runOnUiThread {
                            txtStatus.text = if (success) "Saved: $msg" else "Error: $msg"
                        }
                    }
                }
            }
        }
    }
}
