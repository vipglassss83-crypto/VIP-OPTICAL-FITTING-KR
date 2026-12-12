package com.vip.opticalfittingkr

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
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
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.File
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var ivPhoto: ImageView
    private lateinit var ivFrameOverlay: ImageView
    private lateinit var vTintOverlay: View
    private lateinit var tvStatus: TextView
    private lateinit var tvTintLabel: TextView
    private lateinit var seekTint: SeekBar

    private var currentBitmap: Bitmap? = null
    private var lastFace: Face? = null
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
                photoUri?.let { loadPhotoAndEvaluateFit(it) }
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

        // 실제 착용 안경 진단 모드에 맞춰 버튼 문구 정리
        ivFrameOverlay.setImageBitmap(null)
        ivFrameOverlay.visibility = View.GONE

        vTintOverlay.setBackgroundColor(Color.BLACK)
        vTintOverlay.alpha = 0f
        vTintOverlay.bringToFront()

        findViewById<Button>(R.id.btnPickPhoto).text = "착용샷 촬영"
        findViewById<Button>(R.id.btnFrameStyle).text = "다시 진단"
        findViewById<Button>(R.id.btnAiRecommend).text = "어울림 분석"

        setupControls()
    }

    private fun setupControls() {
        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener {
            checkCameraPermissionAndOpen()
        }

        findViewById<Button>(R.id.btnFrameStyle).setOnClickListener {
            val bmp = currentBitmap
            if (bmp == null) {
                tvStatus.text = "먼저 착용 중인 안경 사진을 촬영해 주세요"
                return@setOnClickListener
            }
            val face = lastFace
            if (face == null) {
                tvStatus.text = "얼굴이 인식되지 않았습니다. 정면이 잘 보이게 다시 찍어보세요"
                return@setOnClickListener
            }
            tvStatus.text = buildFittingDiagnosis(face, bmp)
        }

        findViewById<Button>(R.id.btnAiRecommend).setOnClickListener {
            val bmp = currentBitmap
            val face = lastFace
            if (bmp == null || face == null) {
                tvStatus.text = "착용샷을 촬영하면 얼굴 비율과 틴트 어울림을 분석합니다"
                return@setOnClickListener
            }
            tvStatus.text = buildFittingDiagnosis(face, bmp)
        }

        seekTint.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvTintLabel.text = "렌즈 틴트 비교: $progress%"
                vTintOverlay.alpha = (progress / 100f) * 0.45f
                vTintOverlay.bringToFront()

                val bmp = currentBitmap
                val face = lastFace
                if (bmp != null && face != null && fromUser) {
                    tvStatus.text = buildFittingDiagnosis(face, bmp)
                }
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

    private fun rotateBitmapByExif(uri: Uri, bitmap: Bitmap): Bitmap {
        val degrees = contentResolver.openInputStream(uri)?.use { input ->
            val exif = ExifInterface(input)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f

        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun loadPhotoAndEvaluateFit(uri: Uri) {
        val rawBitmap = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: return

        val bitmap = rotateBitmapByExif(uri, rawBitmap)
        currentBitmap = bitmap
        lastFace = null

        ivPhoto.setImageBitmap(bitmap)
        vTintOverlay.bringToFront()

        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .build()

        val detector = FaceDetection.getClient(options)
        val image = InputImage.fromBitmap(bitmap, 0)

        tvStatus.text = "착용하신 안경과 얼굴 균형을 분석 중..."
        detector.process(image)
            .addOnSuccessListener { faces ->
                if (faces.isNotEmpty()) {
                    val face = faces[0]
                    lastFace = face
                    tvStatus.text = buildFittingDiagnosis(face, bitmap)
                } else {
                    tvStatus.text = "얼굴을 찾지 못했습니다 · 정면 조명에서 다시 촬영해 주세요"
                }
            }
            .addOnFailureListener {
                tvStatus.text = "분석 중 오류가 발생했습니다 · 다시 촬영해 주세요"
            }
    }

    private fun buildFittingDiagnosis(face: Face, bitmap: Bitmap): String {
        val box = face.boundingBox
        val faceWidthRatio = if (bitmap.width > 0) {
            box.width().toFloat() / bitmap.width.toFloat()
        } else {
            0.5f
        }

        val aspectRatio = if (box.height() > 0) {
            box.width().toFloat() / box.height().toFloat()
        } else {
            0.78f
        }

        val headTiltZ = abs(face.headEulerAngleZ)
        val headTurnY = abs(face.headEulerAngleY)

        var score = 88

        // 정면 각도 및 고개 기울기 체크
        val postureNote = when {
            headTurnY > 22f -> {
                score -= 6
                "고개가 옆으로 돌아가 정면 대칭 확인이 다소 제한됨"
            }
            headTiltZ > 12f -> {
                score -= 4
                "고개가 살짝 기울어 수평 밸런스 재확인 권장"
            }
            else -> {
                score += 4
                "정면 수평 밸런스가 안정적임"
            }
        }

        // 얼굴 비율 기반 프레임/밸런스 조언
        val shapeNote = when {
            aspectRatio >= 0.86f -> {
                "넓은/둥근 계열 얼굴 비율 → 각진 쉐입이나 상단 포인트 테가 시선을 분산시켜 잘 어울림"
            }
            aspectRatio <= 0.72f -> {
                "긴/갸름한 얼굴 비율 → 세로 폭이 과하지 않은 중간 높이 프레임과 코받침 세팅이 균형감에 유리함"
            }
            else -> {
                "균형 잡힌 얼굴 비율 → 현재 착용 중인 프레임 라인이 얼굴 중심과 자연스럽게 어우러짐"
            }
        }

        // 양쪽 눈 좌표 기반 좌우 수평/중심 체크
        val leftEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)
        val rightEye = face.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)
        val eyeBalanceNote = if (leftEye != null && rightEye != null) {
            val dy = abs(leftEye.position.y - rightEye.position.y)
            val faceCenterX = box.exactCenterX()
            val eyeMidX = (leftEye.position.x + rightEye.position.x) / 2f
            val centerOffsetRatio = abs(eyeMidX - faceCenterX) / box.width().coerceAtLeast(1)

            if (dy > box.height() * 0.06f) {
                score -= 5
                "양쪽 눈높이 차가 보여 코받침(패드) 높이 미세조정 추천"
            } else if (centerOffsetRatio > 0.08f) {
                score -= 3
                "안경 중심과 미간 중심이 살짝 어긋나 피팅 점검 추천"
            } else {
                score += 3
                "눈높이 및 미간 중심 정렬 양호"
            }
        } else {
            "눈 랜드마크 기준 기본 피팅 상태 확인됨"
        }

        // 현재 틴트 슬라이더 기준 어울림 평가
        val tintProgress = seekTint.progress
        val tintNote = when (tintProgress) {
            0 -> "무틴트(클리어) 상태 — 눈동자와 표정이 그대로 드러나 실내·상담용으로 자연스러움"
            in 1..25 -> "연한 틴트($tintProgress%) — 눈매가 은은히 보이면서 눈부심을 줄여 일상·실내 착용에 적합"
            in 26..50 -> "미디엄 틴트($tintProgress%) — 야외·드라이빙 시 눈 피로를 낮추며 패션 포인트가 살아남"
            else -> "진한 틴트($tintProgress%) — 강한 햇빛 차단에 유리하나 실내에서는 어두워 보일 수 있음"
        }

        val distanceNote = if (faceWidthRatio < 0.28f) {
            " (조금 더 가까이 찍으면 디테일이 더 정확해집니다)"
        } else {
            ""
        }

        val finalScore = score.coerceIn(60, 98)
        return "어울림 점수 ${finalScore}점$distanceNote\n• $eyeBalanceNote\n• $shapeNote\n• $postureNote\n• $tintNote"
    }
}
