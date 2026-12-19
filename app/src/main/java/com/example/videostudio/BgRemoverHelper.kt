package com.example.videostudio

import android.content.Context
import android.graphics.*
import android.media.*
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
        val tempVideoFile = File(context.cacheDir, "temp_video_${System.currentTimeMillis()}.mp4")
        val finalOutputFile = File(context.cacheDir, "bg_removed_${System.currentTimeMillis()}.mp4")

        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        val segmenter = Segmentation.getClient(options)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(context, inputUri)
        val rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 480
        val rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 854
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 1000L
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0

        var targetWidth = if (rotation == 90 || rotation == 270) rawHeight else rawWidth
        var targetHeight = if (rotation == 90 || rotation == 270) rawWidth else rawHeight

        val maxDim = 480
        if (targetWidth > maxDim || targetHeight > maxDim) {
            val scale = maxDim.toFloat() / maxOf(targetWidth, targetHeight)
            targetWidth = (targetWidth * scale).toInt()
            targetHeight = (targetHeight * scale).toInt()
        }
        targetWidth -= targetWidth % 2
        targetHeight -= targetHeight % 2

        var customBgBitmap: Bitmap? = null
        if (bgImageUri != null) {
            try {
                context.contentResolver.openInputStream(bgImageUri)?.use { stream ->
                    val decoded = BitmapFactory.decodeStream(stream)
                    if (decoded != null) {
                        customBgBitmap = Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        val mime = "video/avc"
        val fps = 12
        val format = MediaFormat.createVideoFormat(mime, targetWidth, targetHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 2000000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(mime)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface: Surface = encoder.createInputSurface()
        encoder.start()

        val muxer = MediaMuxer(tempVideoFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrackIndex = -1
        var muxerStarted = false

        val bufferInfo = MediaCodec.BufferInfo()
        val frameIntervalUs = 1_000_000L / fps
        val totalFrames = ((durationMs * fps) / 1000).toInt().coerceAtLeast(1)

        val resultBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val resultCanvas = Canvas(resultBitmap)
        val personLayerBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val personLayerCanvas = Canvas(personLayerBitmap)

        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
        }
        val dstRect = Rect(0, 0, targetWidth, targetHeight)

        var rawMaskBitmap: Bitmap? = null
        var alphaBytes: ByteArray? = null
        var maskFloats: FloatArray? = null

        try {
            for (i in 0 until totalFrames) {
                val timeUs = i * frameIntervalUs
                val rawFrame = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                val frameBitmap = if (rawFrame.width != targetWidth || rawFrame.height != targetHeight) {
                    Bitmap.createScaledBitmap(rawFrame, targetWidth, targetHeight, true)
                } else {
                    rawFrame
                }

                val inputImage = InputImage.fromBitmap(frameBitmap, 0)
                val mask = Tasks.await(segmenter.process(inputImage))

                val mW = mask.width
                val mH = mask.height
                val pixelCount = mW * mH

                if (rawMaskBitmap == null || rawMaskBitmap.width != mW || rawMaskBitmap.height != mH) {
                    rawMaskBitmap = Bitmap.createBitmap(mW, mH, Bitmap.Config.ALPHA_8)
                    alphaBytes = ByteArray(pixelCount)
                    maskFloats = FloatArray(pixelCount)
                }

                mask.buffer.rewind()
                mask.buffer.asFloatBuffer().get(maskFloats!!)

                val bytes = alphaBytes!!
                val floats = maskFloats!!
                for (j in 0 until pixelCount) {
                    val conf = floats[j]
                    bytes[j] = when {
                        conf >= 0.80f -> 255.toByte()
                        conf <= 0.35f -> 0.toByte()
                        else -> (((conf - 0.35f) / 0.45f) * 255).toInt().toByte()
                    }
                }

                rawMaskBitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))

                personLayerCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                personLayerCanvas.drawBitmap(frameBitmap, 0f, 0f, null)
                personLayerCanvas.drawBitmap(rawMaskBitmap, null, dstRect, maskPaint)

                if (customBgBitmap != null) {
                    resultCanvas.drawBitmap(customBgBitmap!!, 0f, 0f, null)
                } else {
                    resultCanvas.drawColor(bgColor)
                }
                resultCanvas.drawBitmap(personLayerBitmap, 0f, 0f, null)

                val canvas = inputSurface.lockCanvas(null)
                canvas.drawBitmap(resultBitmap, 0f, 0f, null)
                inputSurface.unlockCanvasAndPost(canvas)

                drainEncoder(encoder, muxer, bufferInfo, false, timeUs, { videoTrackIndex }, { idx: Int ->
                    videoTrackIndex = idx
                    muxer.start()
                    muxerStarted = true
                })

                onProgress(((i + 1) * 95) / totalFrames)
            }

            encoder.signalEndOfInputStream()
            drainEncoder(encoder, muxer, bufferInfo, true, totalFrames * frameIntervalUs, { videoTrackIndex }, { idx: Int ->
                videoTrackIndex = idx
                muxer.start()
                muxerStarted = true
            })
        } finally {
            try { encoder.stop() } catch (e: Exception) {}
            try { encoder.release() } catch (e: Exception) {}
            try { retriever.release() } catch (e: Exception) {}
            try { segmenter.close() } catch (e: Exception) {}
            if (muxerStarted) {
                try { muxer.stop() } catch (e: Exception) {}
            }
            try { muxer.release() } catch (e: Exception) {}
        }

        onProgress(98)
        val merged = mergeAudioWithVideo(context, inputUri, tempVideoFile, finalOutputFile, durationMs * 1000L)
        onProgress(100)

        return if (merged && finalOutputFile.exists() && finalOutputFile.length() > 0) {
            tempVideoFile.delete()
            finalOutputFile
        } else {
            tempVideoFile
        }
    }

    private fun mergeAudioWithVideo(
        context: Context,
        originalAudioUri: Uri,
        processedVideoFile: File,
        outputFile: File,
        targetDurationUs: Long
    ): Boolean {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        return try {
            videoExtractor.setDataSource(processedVideoFile.absolutePath)
            audioExtractor.setDataSource(context, originalAudioUri, null)

            var videoTrack = -1
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    videoTrack = i
                    break
                }
            }

            var audioTrack = -1
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    audioTrack = i
                    break
                }
            }

            if (videoTrack == -1 || audioTrack == -1) return false

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxVideoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val muxAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            muxer.start()

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            var lastVideoPts = -1L

            while (true) {
                val sampleSize = videoExtractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val pts = videoExtractor.sampleTime
                if (pts <= lastVideoPts) {
                    videoExtractor.advance()
                    continue
                }
                lastVideoPts = pts
                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = pts
                bufferInfo.flags = videoExtractor.sampleFlags
                muxer.writeSampleData(muxVideoTrack, buffer, bufferInfo)
                videoExtractor.advance()
            }

            val maxAudioTime = if (lastVideoPts > 0) lastVideoPts else targetDurationUs
            var lastAudioPts = -1L
            while (true) {
                val sampleSize = audioExtractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTime = audioExtractor.sampleTime
                if (maxAudioTime > 0 && sampleTime > maxAudioTime) break
                if (sampleTime <= lastAudioPts) {
                    audioExtractor.advance()
                    continue
                }
                lastAudioPts = sampleTime
                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = sampleTime
                bufferInfo.flags = audioExtractor.sampleFlags
                muxer.writeSampleData(muxAudioTrack, buffer, bufferInfo)
                audioExtractor.advance()
            }

            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        } finally {
            try { videoExtractor.release() } catch (e: Exception) {}
            try { audioExtractor.release() } catch (e: Exception) {}
            try { muxer?.stop() } catch (e: Exception) {}
            try { muxer?.release() } catch (e: Exception) {}
        }
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        exactTimeUs: Long,
        getTrackIndex: () -> Int,
        onFormatChanged: (Int) -> Unit
    ) {
        var safetyCounter = 0
        while (safetyCounter < 100) {
            safetyCounter++
            val outputBufferIndex = encoder.dequeueOutputBuffer(bufferInfo, 10000)
            if (outputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream) break
            } else if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (getTrackIndex() == -1) {
                    val trackIndex = muxer.addTrack(encoder.outputFormat)
                    onFormatChanged(trackIndex)
                }
            } else if (outputBufferIndex >= 0) {
                val encodedData = encoder.getOutputBuffer(outputBufferIndex)
                if (encodedData != null) {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        bufferInfo.size = 0
                    }
                    if (bufferInfo.size > 0 && getTrackIndex() != -1) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        bufferInfo.presentationTimeUs = exactTimeUs
                        muxer.writeSampleData(getTrackIndex(), encodedData, bufferInfo)
                    }
                }
                encoder.releaseOutputBuffer(outputBufferIndex, false)
                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
    }
}
