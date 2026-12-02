package com.faceguard.app

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.faceguard.app.databinding.ActivityMainBinding
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var faceEmbedder: FaceEmbedder? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCameraPreview()
        else Toast.makeText(this, "Izin kamera diperlukan untuk mendaftarkan wajah", Toast.LENGTH_LONG).show()
    }

    private val monitorPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            startMonitorService()
        } else {
            Toast.makeText(this, "Semua izin diperlukan agar monitoring berjalan", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Prefs.init(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        try {
            faceEmbedder = FaceEmbedder(this)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal memuat model wajah (facenet.tflite hilang?)", Toast.LENGTH_LONG).show()
        }

        updateTimeLabels()
        if (Prefs.faceEmbedding != null) {
            binding.tvFaceStatus.text = "Status wajah: sudah terdaftar"
        }

        binding.btnSetStart.setOnClickListener { pickTime(true) }
        binding.btnSetEnd.setOnClickListener { pickTime(false) }
        binding.btnCapture.setOnClickListener { captureAndRegisterFace() }
        binding.btnStart.setOnClickListener { requestPermissionsAndStart() }
        binding.btnStop.setOnClickListener {
            stopService(Intent(this, MonitorService::class.java))
            Prefs.monitoringEnabled = false
            Toast.makeText(this, "Monitoring dihentikan", Toast.LENGTH_SHORT).show()
        }
        binding.btnBattery.setOnClickListener { requestIgnoreBatteryOptimization() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCameraPreview()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun updateTimeLabels() {
        binding.tvStart.text = "Jam mulai: %02d:%02d".format(Prefs.startHour, Prefs.startMinute)
        binding.tvEnd.text = "Jam selesai: %02d:%02d".format(Prefs.endHour, Prefs.endMinute)
    }

    private fun pickTime(isStart: Boolean) {
        val hour = if (isStart) Prefs.startHour else Prefs.endHour
        val minute = if (isStart) Prefs.startMinute else Prefs.endMinute
        TimePickerDialog(this, { _, h, m ->
            if (isStart) {
                Prefs.startHour = h
                Prefs.startMinute = m
            } else {
                Prefs.endHour = h
                Prefs.endMinute = m
            }
            updateTimeLabels()
        }, hour, minute, true).show()
    }

    private fun startCameraPreview() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.previewView.surfaceProvider)
            }
            imageCapture = ImageCapture.Builder().build()
            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, imageCapture
                )
            } catch (e: Exception) {
                Toast.makeText(this, "Gagal membuka kamera", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureAndRegisterFace() {
        val capture = imageCapture ?: return
        capture.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val bitmap = imageProxyToBitmap(image)
                    val face = bitmap?.let { FaceUtils.detectLargestFaceCrop(it) }
                    val embedder = faceEmbedder
                    if (face != null && embedder != null) {
                        val emb = embedder.embed(face)
                        Prefs.faceEmbedding = FaceEmbedder.toStoredString(emb)
                        runOnUiThread {
                            binding.tvFaceStatus.text = "Status wajah: sudah terdaftar"
                            Toast.makeText(
                                this@MainActivity,
                                "Wajah berhasil didaftarkan",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        runOnUiThread {
                            Toast.makeText(
                                this@MainActivity,
                                "Wajah tidak terdeteksi, coba lagi dengan pencahayaan lebih baik",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Gagal memproses wajah", Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    image.close()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                Toast.makeText(this@MainActivity, "Gagal mengambil foto", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
        val buffer = image.planes[0].buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val matrix = Matrix()
        matrix.postRotate(image.imageInfo.rotationDegrees.toFloat())
        matrix.postScale(-1f, 1f) // kamera depan biasanya perlu dicerminkan
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    }

    private fun requestPermissionsAndStart() {
        if (Prefs.faceEmbedding == null) {
            Toast.makeText(this, "Daftarkan wajahmu terlebih dahulu", Toast.LENGTH_SHORT).show()
            return
        }
        val permissions = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val notGranted = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (notGranted.isNotEmpty()) {
            monitorPermissionLauncher.launch(notGranted.toTypedArray())
        } else {
            startMonitorService()
        }
    }

    private fun startMonitorService() {
        Prefs.monitoringEnabled = true
        val intent = Intent(this, MonitorService::class.java)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "Monitoring dimulai", Toast.LENGTH_SHORT).show()
    }

    private fun requestIgnoreBatteryOptimization() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            intent.data = Uri.parse("package:$packageName")
            startActivity(intent)
        } else {
            Toast.makeText(this, "Optimasi baterai sudah dimatikan", Toast.LENGTH_SHORT).show()
        }
    }
}
