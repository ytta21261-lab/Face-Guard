package com.faceguard.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Service ini berjalan terus di latar belakang (dengan notifikasi permanen).
 * Saat HP dibuka (unlock) di luar jam yang diizinkan, service akan:
 * 1. Mengambil satu frame dari kamera depan.
 * 2. Mendeteksi & mencocokkan wajah dengan wajah yang terdaftar.
 * 3. Kalau wajah TIDAK cocok -> merekam video (kamera depan + mic) 5 menit, lalu berhenti sendiri.
 */
class MonitorService : LifecycleService() {

    private lateinit var cameraExecutor: ExecutorService
    private var faceEmbedder: FaceEmbedder? = null
    private var activeRecording: Recording? = null
    private var isBusy = false
    private val handler = Handler(Looper.getMainLooper())

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                checkScheduleAndMaybeVerify()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        try {
            faceEmbedder = FaceEmbedder(this)
        } catch (e: Exception) {
            Log.e(TAG, "Gagal memuat model wajah", e)
        }
        startForeground(NOTIF_ID, buildNotification("Memantau jadwal penggunaan HP"))
        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    private fun checkScheduleAndMaybeVerify() {
        if (isBusy) return
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        if (Prefs.isWithinAllowedWindow(hour, minute)) return
        val storedEmbeddingStr = Prefs.faceEmbedding ?: return
        isBusy = true
        updateNotification("Memverifikasi wajah...")
        captureAndVerify(storedEmbeddingStr)
    }

    private fun captureAndVerify(storedEmbeddingStr: String) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                try {
                    val bitmap = imageProxyToBitmap(imageProxy)
                    val face = bitmap?.let { FaceUtils.detectLargestFaceCrop(it) }
                    if (face != null && faceEmbedder != null) {
                        val emb = faceEmbedder!!.embed(face)
                        val stored = FaceEmbedder.fromStoredString(storedEmbeddingStr)
                        val sim = FaceEmbedder.cosineSimilarity(emb, stored)
                        Log.d(TAG, "Kemiripan wajah: $sim")
                        handler.post {
                            provider.unbindAll()
                            if (sim < MATCH_THRESHOLD) {
                                startEvidenceRecording()
                            } else {
                                updateNotification("Memantau jadwal penggunaan HP")
                                isBusy = false
                            }
                        }
                    } else {
                        handler.post {
                            provider.unbindAll()
                            updateNotification("Memantau jadwal penggunaan HP")
                            isBusy = false
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error saat analisis wajah", e)
                    handler.post {
                        provider.unbindAll()
                        isBusy = false
                    }
                } finally {
                    imageProxy.close()
                }
            }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (e: Exception) {
                Log.e(TAG, "Gagal membuka kamera untuk verifikasi", e)
                isBusy = false
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
        if (image.format != ImageFormat.YUV_420_888) return null
        val yBuffer = image.planes[0].buffer
        val uBuffer = image.planes[1].buffer
        val vBuffer = image.planes[2].buffer
        val ySize = yBuffer.remaining()
        val uSize = uBuffer.remaining()
        val vSize = vBuffer.remaining()
        val nv21 = ByteArray(ySize + uSize + vSize)
        yBuffer.get(nv21, 0, ySize)
        vBuffer.get(nv21, ySize, vSize)
        uBuffer.get(nv21, ySize + vSize, uSize)
        val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        val out = ByteArrayOutputStream()
        yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 90, out)
        val bytes = out.toByteArray()
        val rawBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null

        // PENTING: frame mentah dari sensor kamera belum tegak (biasanya
        // miring 90/270 derajat) dan kamera depan perlu dicerminkan.
        // Tanpa ini, ML Kit nyaris tidak pernah mendeteksi wajah.
        val matrix = android.graphics.Matrix()
        matrix.postRotate(image.imageInfo.rotationDegrees.toFloat())
        matrix.postScale(-1f, 1f)
        return Bitmap.createBitmap(
            rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true
        )
    }

    private fun startEvidenceRecording() {
        updateNotification("Wajah tidak cocok - merekam bukti")
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.LOWEST))
                .build()
            val videoCapture = VideoCapture.withOutput(recorder)

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, videoCapture)
            } catch (e: Exception) {
                Log.e(TAG, "Gagal membuka kamera untuk rekam bukti", e)
                isBusy = false
                return@addListener
            }

            val dir = File(getExternalFilesDir(null), "FaceGuard")
            if (!dir.exists()) dir.mkdirs()
            val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val file = File(dir, "bukti_$name.mp4")
            val outputOptions = FileOutputOptions.Builder(file).build()

            activeRecording = videoCapture.output
                .prepareRecording(this, outputOptions)
                .withAudioEnabled()
                .start(ContextCompat.getMainExecutor(this)) { event ->
                    if (event is VideoRecordEvent.Finalize) {
                        provider.unbindAll()
                        updateNotification("Memantau jadwal penggunaan HP")
                        isBusy = false
                    }
                }

            handler.postDelayed({
                activeRecording?.stop()
                activeRecording = null
            }, RECORD_DURATION_MS)
        }, ContextCompat.getMainExecutor(this))
    }

    private fun buildNotification(text: String): Notification {
        val channelId = "faceguard_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(channelId, "FaceGuard", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(channel)
        }
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("FaceGuard aktif")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        activeRecording?.stop()
        cameraExecutor.shutdown()
    }

    companion object {
        private const val TAG = "MonitorService"
        const val NOTIF_ID = 1001

        // Semakin tinggi nilainya, semakin ketat kecocokan wajah yang diminta.
        // 1.0 = identik sempurna, di bawah ini dianggap wajah lain.
        const val MATCH_THRESHOLD = 0.6f

        const val RECORD_DURATION_MS = 5 * 60 * 1000L
    }
}
