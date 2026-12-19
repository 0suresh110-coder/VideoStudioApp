
package com.example.videostudio

import android.content.Context
import android.graphics.*
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.view.Surface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File
import java.nio.ByteBuffer

object BgRemoverHelper {

    fun processVideo(
        context: Context,
        inputUri: Uri,
        bgImageUri: Uri? = null,
        bgColor: Int = Color.GREEN,
        onProgress: (Int) -> Unit
    ): File {
        val outputFile = File(context.cacheDir, "bg_removed_${System.currentTimeMillis()}.mp4")
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .build()
        val segmenter = Segmentation.getClient(options)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(context, inputUri)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 720
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 1280
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 1000L
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0

        val finalWidth = if (rotation == 90 || rotation == 270) height else width
        val finalHeight = if (rotation == 90 || rotation == 270) width else height

        // बैकग्राउंड फोटो लोड करना (यदि चुनी गई हो)
        var customBgBitmap: Bitmap? = null
        if (bgImageUri != null) {
            try {
                val inputStream = context.contentResolver.openInputStream(bgImageUri)
                val rawBitmap = BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                if (rawBitmap != null) {
                    customBgBitmap = Bitmap.createScaledBitmap(rawBitmap, finalWidth, finalHeight, true)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        val mime = "video/avc"
        val format = MediaFormat.createVideoFormat(mime, finalWidth, finalHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 3000000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 24)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(mime)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface: Surface = encoder.createInputSurface()
        encoder.start()

        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrackIndex = -1
        var muxerStarted = false

        val bufferInfo = MediaCodec.BufferInfo()
        val fps = 24
        val frameIntervalUs = 1_000_000L / fps
        val totalFrames = ((durationMs * fps) / 1000).toInt().coerceAtLeast(1)

        for (i in 0 until totalFrames) {
            val timeUs = i * frameIntervalUs
            val frameBitmap = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue

            val inputImage = InputImage.fromBitmap(frameBitmap, 0)
            val mask = Tasks.await(segmenter.process(inputImage))

            val resultBitmap = applyBackground(frameBitmap, mask.buffer, mask.width, mask.height, customBgBitmap, bgColor)

            val canvas = inputSurface.lockCanvas(null)
            canvas.drawBitmap(resultBitmap, 0f, 0f, null)
            inputSurface.unlockCanvasAndPost(canvas)

            drainEncoder(encoder, muxer, bufferInfo, false, timeUs) { trackIdx ->
                if (!muxerStarted) {
                    videoTrackIndex = trackIdx
                    muxer.start()
                    muxerStarted = true
                }
            }

            onProgress(((i + 1) * 100) / totalFrames)
        }

        encoder.signalEndOfInputStream()
        drainEncoder(encoder, muxer, bufferInfo, true, 0L) { }

        encoder.stop()
        encoder.release()
        retriever.release()
        segmenter.close()
        if (muxerStarted) {
            muxer.stop()
        }
        muxer.release()

        return outputFile
    }

    private fun applyBackground(
        fgBitmap: Bitmap,
        maskBuffer: ByteBuffer,
        maskWidth: Int,
        maskHeight: Int,
        bgBitmap: Bitmap?,
        bgColor: Int
    ): Bitmap {
        val w = fgBitmap.width
        val h = fgBitmap.height
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)

        if (bgBitmap != null) {
            canvas.drawBitmap(bgBitmap, 0f, 0f, null)
        } else {
            canvas.drawColor(bgColor)
        }

        val fgPixels = IntArray(w * h)
        fgBitmap.getPixels(fgPixels, 0, w, 0, 0, w, h)

        val personBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val personPixels = IntArray(w * h)

        maskBuffer.rewind()
        val maskFloats = FloatArray(maskWidth * maskHeight)
        maskBuffer.asFloatBuffer().get(maskFloats)

        for (y in 0 until h) {
            val maskY = (y * maskHeight) / h
            for (x in 0 until w) {
                val maskX = (x * maskWidth) / w
                val confidence = maskFloats[maskY * maskWidth + maskX]
                val idx = y * w + x
                if (confidence > 0.5f) {
                    personPixels[idx] = fgPixels[idx]
                } else {
                    personPixels[idx] = Color.TRANSPARENT
                }
            }
        }

        personBitmap.setPixels(personPixels, 0, w, 0, 0, w, h)
        canvas.drawBitmap(personBitmap, 0f, 0f, null)
        return result
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        presentationTimeUs: Long,
        onFormatChanged: (Int) -> Unit
    ) {
        while (true) {
            val outputBufferIndex = encoder.dequeueOutputBuffer(bufferInfo, 10000)
            if (outputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
            } else if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val trackIndex = muxer.addTrack(encoder.outputFormat)
                onFormatChanged(trackIndex)
            } else if (outputBufferIndex >= 0) {
                val encodedData = encoder.getOutputBuffer(outputBufferIndex) ?: continue
                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    bufferInfo.size = 0
                }
                if (bufferInfo.size != 0) {
                    encodedData.position(bufferInfo.offset)
                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                    bufferInfo.presentationTimeUs = presentationTimeUs
                    muxer.writeSampleData(0, encodedData, bufferInfo)
                }
                encoder.releaseOutputBuffer(outputBufferIndex, false)
                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    }
}
