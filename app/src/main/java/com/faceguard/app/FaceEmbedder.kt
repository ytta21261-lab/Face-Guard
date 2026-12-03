package com.faceguard.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Menghasilkan "sidik jari wajah" (embedding) dari potongan gambar wajah,
 * menggunakan model mobilefacenet.tflite (input 112x112, output 192 dimensi).
 */
class FaceEmbedder(context: Context) {

    private val interpreter: Interpreter
    private val inputSize: Int
    private val embeddingDim: Int

    init {
        val afd = context.assets.openFd("mobilefacenet.tflite")
        val inputStream = FileInputStream(afd.fileDescriptor)
        val fileChannel = inputStream.channel
        val mapped: MappedByteBuffer = fileChannel.map(
            FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength
        )
        interpreter = Interpreter(mapped)

        // Baca langsung dari file model, jangan asumsikan angka tetap -
        // supaya tidak gagal diam-diam kalau model yang terpasang sedikit
        // berbeda spesifikasinya.
        val inputShape = interpreter.getInputTensor(0).shape() // [1, H, W, 3]
        val outputShape = interpreter.getOutputTensor(0).shape() // [1, D]
        inputSize = inputShape[1]
        embeddingDim = outputShape[1]
        Log.d("FaceEmbedder", "Model input=${inputSize}x$inputSize output=${embeddingDim}d")
    }

    fun embed(faceBitmap: Bitmap): FloatArray {
        val resized = Bitmap.createScaledBitmap(faceBitmap, inputSize, inputSize, true)
        val inputBuffer = ByteBuffer.allocateDirect(1 * inputSize * inputSize * 3 * 4)
        inputBuffer.order(ByteOrder.nativeOrder())
        val pixels = IntArray(inputSize * inputSize)
        resized.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        for (pixel in pixels) {
            val r = ((pixel shr 16) and 0xFF) / 127.5f - 1f
            val g = ((pixel shr 8) and 0xFF) / 127.5f - 1f
            val b = (pixel and 0xFF) / 127.5f - 1f
            inputBuffer.putFloat(r)
            inputBuffer.putFloat(g)
            inputBuffer.putFloat(b)
        }
        val output = Array(1) { FloatArray(embeddingDim) }
        interpreter.run(inputBuffer, output)
        return output[0]
    }

    companion object {
        fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            var dot = 0f
            var normA = 0f
            var normB = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
                normA += a[i] * a[i]
                normB += b[i] * b[i]
            }
            val denom = (Math.sqrt(normA.toDouble()) * Math.sqrt(normB.toDouble())).toFloat()
            return if (denom == 0f) 0f else dot / denom
        }

        fun toStoredString(arr: FloatArray): String = arr.joinToString(",")

        fun fromStoredString(s: String): FloatArray =
            s.split(",").map { it.toFloat() }.toFloatArray()
    }
}
