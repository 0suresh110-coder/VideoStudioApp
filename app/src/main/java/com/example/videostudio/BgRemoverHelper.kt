package com.example.videostudio

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions

class BgRemoverHelper {
    private val options = SelfieSegmenterOptions.Builder()
        .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
        .build()

    private val segmenter = Segmentation.getClient(options)

    fun removeBackground(bitmap: Bitmap, bgColor: Int = Color.GREEN, onResult: (Bitmap) -> Unit) {
        val image = InputImage.fromBitmap(bitmap, 0)
        segmenter.process(image)
            .addOnSuccessListener { mask ->
                val maskBuffer = mask.buffer
                val maskWidth = mask.width
                val maskHeight = mask.height

                val resultBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                for (y in 0 until maskHeight) {
                    for (x in 0 until maskWidth) {
                        val confidence = maskBuffer.float
                        if (confidence < 0.5f) {
                            resultBitmap.setPixel(x, y, bgColor)
                        }
                    }
                }
                onResult(resultBitmap)
            }
            .addOnFailureListener {
                onResult(bitmap)
            }
    }
}
