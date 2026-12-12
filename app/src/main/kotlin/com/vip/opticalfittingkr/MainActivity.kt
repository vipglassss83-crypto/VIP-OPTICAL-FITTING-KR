package com.vip.opticalfittingkr

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var ivPhoto: ImageView
    private lateinit var ivFrameOverlay: ImageView
    private lateinit var vTintOverlay: View
    private lateinit var tvStatus: TextView
    private lateinit var tvTintLabel: TextView
    private lateinit var seekTint: SeekBar

    private var frameStyleIndex = 0
    private val frameNames = listOf("클래식 뿔테", "메탈 라운드", "하금테 VIP")
    private val frameColors = listOf(
        Color.WHITE,
        Color.parseColor("#FFD54F"),
        Color.parseColor("#80CBC4")
    )

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var currentBitmap: Bitmap? = null
    private var photoUri: Uri? = null

    private val requestCameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                launchCamera()
            } else {
                tvStatus.text = "카메라 권한이 필요합니다"
            }
        }

    private val takePictureLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            if (success) {
                photoUri?.let { loadPhotoAndDetectFace(it) }
            } else {
                tvStatus.text = "촬영이 취소되었습니다"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ivPhoto = findViewById(R.id.ivPhoto)
        ivFrameOverlay = findViewById(R.id.ivFrameOverlay)
        vTintOverlay = findViewById(R.id.vTintOverlay)
        tvStatus = findViewById(R.id.tvStatus)
        tvTintLabel = findViewById(R.id.tvTintLabel)
        seekTint = findViewById(R.id.seekTint)

        findViewById<Button>(R.id.btnPickPhoto).text = "카메라 촬영"

        updateFrameBitmap()
        setupTouchDrag()
        setupControls()
    }

    private fun setupControls() {
        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener {
            checkCameraPermissionAndOpen()
        }

        findViewById<Button>(R.id.btnFrameStyle).setOnClickListener {
            frameStyleIndex = (frameStyleIndex + 1) % frameNames.size
            updateFrameBitmap()
            tvStatus.text = "선택된 테: ${frameNames[frameStyleIndex]}"
        }

        findViewById<Button>(R.id.btnAiRecommend).setOnClickListener {
            val recommendedStyle = when (seekTint.progress) {
                in 0..20 -> "실내·사무용 투명/연한 틴트 + ${frameNames[frameStyleIndex]}"
                in 21..50 -> "운전·야외용 미디엄 틴트 + ${frameNames[frameStyleIndex]}"
                else -> "강한 햇빛/선글라스용 딥 틴트 + ${frameNames[frameStyleIndex]}"
            }
            tvStatus.text = "AI 추천: $recommendedStyle"
        }

        seekTint.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvTintLabel.text = "틴트 농도: $progress%"
                vTintOverlay.alpha = progress / 100f
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun checkCameraPermissionAndOpen() {
        when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED -> launchCamera()
            else -> requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCamera() {
        val imageDir = File(cacheDir, "images").apply { mkdirs() }
        val photoFile = File(imageDir, "fitting_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            this,
            "${applicationContext.packageName}.fileprovider",
            photoFile
        )
        photoUri = uri
        takePictureLauncher.launch(uri)
    }

    private fun setupTouchDrag() {
        ivFrameOverlay.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastTouchX
                    val dy = event.rawY - lastTouchY
                    v.translationX += dx
                    v.translationY += dy
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    true
                }
                else -> false
            }
        }
    }

    private fun loadPhotoAndDetectFace(uri: Uri) {
        val rawBitmap = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: return

        val bitmap = if (rawBitmap.width > rawBitmap.height) {
            Matrix().apply { postRotate(90f) }.let { matrix ->
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
            }
        } else {
            rawBitmap
        }

        currentBitmap = bitmap
        ivPhoto.setImageBitmap(bitmap)
        ivFrameOverlay.translationX = 0f
        ivFrameOverlay.translationY = 0f

        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .build()
        val detector = FaceDetection.getClient(options)
        val image = InputImage.fromBitmap(bitmap, 0)

        tvStatus.text = "얼굴 위치 분석 중..."
        detector.process(image)
            .addOnSuccessListener { faces ->
                if (faces.isNotEmpty()) {
                    val face = faces[0]
                    val widthScale = (face.boundingBox.width().toFloat() / bitmap.width.toFloat())
                        .coerceIn(0.65f, 1.5f)
                    ivFrameOverlay.scaleX = widthScale
                    ivFrameOverlay.scaleY = widthScale
                    tvStatus.text = "얼굴 인식 완료 (${frameNames[frameStyleIndex]}) · 드래그로 위치 미세조정"
                } else {
                    tvStatus.text = "얼굴을 못 찾았습니다 · 드래그로 직접 맞춰주세요"
                }
            }
            .addOnFailureListener {
                tvStatus.text = "분석 실패 · 드래그로 프레임을 맞춰주세요"
            }
    }

    private fun updateFrameBitmap() {
        val w = 440
        val h = 180
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = frameColors[frameStyleIndex]
            style = Paint.Style.STROKE
            strokeWidth = 10f
        }

        val leftEye = RectF(25f, 35f, 195f, 145f)
        val rightEye = RectF(245f, 35f, 415f, 145f)
        canvas.drawRoundRect(leftEye, 28f, 28f, paint)
        canvas.drawRoundRect(rightEye, 28f, 28f, paint)
        canvas.drawLine(195f, 80f, 245f, 80f, paint)

        ivFrameOverlay.setImageBitmap(bmp)
    }
}
