package com.faceguard.app

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions

/**
 * Deteksi wajah terbesar pada sebuah bitmap dan kembalikan potongannya.
 * Harus dipanggil dari background thread (bukan main thread), karena
 * memakai Tasks.await secara blocking.
 */
object FaceUtils {

    private val detector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .build()
        FaceDetection.getClient(opts)
    }

    fun detectLargestFaceCrop(bitmap: Bitmap): Bitmap? {
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val faces = Tasks.await(detector.process(image))
            if (faces.isEmpty()) return null
            val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                ?: return null
            val box = face.boundingBox
            val left = box.left.coerceIn(0, bitmap.width - 1)
            val top = box.top.coerceIn(0, bitmap.height - 1)
            val right = box.right.coerceIn(left + 1, bitmap.width)
            val bottom = box.bottom.coerceIn(top + 1, bitmap.height)
            Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        } catch (e: Exception) {
            null
        }
    }
}
