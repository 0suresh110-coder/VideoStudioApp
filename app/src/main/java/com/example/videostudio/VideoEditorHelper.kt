package com.example.videostudio

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer

@OptIn(UnstableApi::class)
class VideoEditorHelper(private val context: Context) {

    fun trimVideo(
        inputUri: Uri,
        outputPath: String,
        startMs: Long,
        endMs: Long,
        onComplete: (Boolean, String) -> Unit
    ) {
        val clippingConfig = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .setEndPositionMs(endMs)
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(inputUri)
            .setClippingConfiguration(clippingConfig)
            .build()

        val editedMediaItem = EditedMediaItem.Builder(mediaItem).build()

        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onComplete(true, outputPath)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    onComplete(false, exportException.message ?: "Export Error")
                }
            })
            .build()

        transformer.start(editedMediaItem, outputPath)
    }

    fun addAudioToVideo(
        videoUri: Uri,
        audioUri: Uri,
        outputPath: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        val videoItem = EditedMediaItem.Builder(MediaItem.fromUri(videoUri))
            .setRemoveAudio(true)
            .build()
        val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(audioUri)).build()

        val videoSequence = EditedMediaItemSequence(listOf(videoItem))
        val audioSequence = EditedMediaItemSequence(listOf(audioItem))

        val composition = Composition.Builder(listOf(videoSequence, audioSequence)).build()

        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onComplete(true, outputPath)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    onComplete(false, exportException.message ?: "Audio Mix Error")
                }
            })
            .build()

        transformer.start(composition, outputPath)
    }
}
