package com.vip.opticalfittingkr

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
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
import com.google.mlkit.vision.face.FaceLandmark
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class MainActivity : AppCompatActivity() {

    private data class TintOption(
        val name: String,
        val englishLabel: String,
        val red: Int,
        val green: Int,
        val blue: Int,
        val defaultDensity: Int,
        val tip: String
    )

    private lateinit var ivPhoto: ImageView
    private lateinit var ivFrameOverlay: ImageView
    private lateinit var vTintOverlay: View
    private lateinit var tvStatus: TextView
    private lateinit var tvSelectedTintInfo: TextView
    private lateinit var tvTintLabel: TextView
    private lateinit var seekTint: SeekBar

    private val tintOptions = listOf(
        TintOption("투명", "Clear", 255, 255, 255, 0, "눈매와 표정이 그대로 드러나 실내·상담용으로 자연스러움"),
        TintOption("브라운", "Brown", 145, 92, 46, 35, "인상이 부드러워지며 야외·운전 시 눈부심 완화에 적합"),
        TintOption("그린", "Green", 68, 126, 78, 25, "눈의 피로를 줄이고 차분하면서 세련된 느낌 연출"),
        TintOption("블루", "Blue", 52, 112, 182, 20, "시원하고 도시적인 인상을 주며 가벼운 포인트로 활용 가능"),
        TintOption("옐로우", "Yellow", 226, 184, 52, 15, "흐린 날이나 저조도 환경에서 시야 대비감을 살리는 톤"),
        TintOption("퍼플", "Purple", 144, 94, 180, 25, "감각적인 패션 포인트를 주며 부드러운 컬러 밸런스 형성"),
        TintOption("변색그레이", "Photo Gray", 52, 56, 62, 45, "햇빛 환경에서 선글라스처럼 차분하고 깔끔한 톤 변화")
    )

    private var selectedTintIndex = 0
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
        tvSelectedTintInfo = findViewById(R.id.tvSelectedTintInfo)
        tvTintLabel = findViewById(R.id.tvTintLabel)
        seekTint = findViewById(R.id.seekTint)

        ivFrameOverlay.setImageBitmap(null)
        ivFrameOverlay.visibility = View.GONE
        vTintOverlay.alpha = 0f
        vTintOverlay.visibility = View.GONE

        findViewById<Button>(R.id.btnPickPhoto).text = "착용샷 촬영"
        findViewById<Button>(R.id.btnFrameStyle).text = "다시 진단"
        findViewById<Button>(R.id.btnAiRecommend).text = "어울림 분석"

        seekTint.max = 80
        seekTint.progress = tintOptions[selectedTintIndex].defaultDensity
        updateTintLabels()

        setupControls()
    }

    private fun setupControls() {
        val tintButtons = listOf(
            findViewById<Button>(R.id.btnTintClear),
            findViewById<Button>(R.id.btnTintBrown),
            findViewById<Button>(R.id.btnTintGreen),
            findViewById<Button>(R.id.btnTintBlue),
            findViewById<Button>(R.id.btnTintYellow),
            findViewById<Button>(R.id.btnTintPurple),
            findViewById<Button>(R.id.btnTintGray)
        )

        tintButtons.forEachIndexed { index, button ->
            button.setOnClickListener {
                selectTint(index)
            }
        }

        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener {
            checkCameraPermissionAndOpen()
        }

        findViewById<Button>(R.id.btnFrameStyle).setOnClickListener {
            refreshDiagnosis()
        }

        findViewById<Button>(R.id.btnAiRecommend).setOnClickListener {
            refreshDiagnosis()
        }

        seekTint.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                updateTintLabels()
                applyLensTintPreview()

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

    private fun selectTint(index: Int) {
        selectedTintIndex = index
        val option = tintOptions[index]
        seekTint.progress = option.defaultDensity
        updateTintLabels()
        applyLensTintPreview()

        val bmp = currentBitmap
        val face = lastFace
        if (bmp != null && face != null) {
            tvStatus.text = buildFittingDiagnosis(face, bmp)
        } else {
            tvStatus.text = "선택된 틴트: ${option.name} (${option.defaultDensity}%) · 착용샷을 촬영해 보세요"
        }
    }

    private fun updateTintLabels() {
        val option = tintOptions[selectedTintIndex]
        val density = seekTint.progress
        tvSelectedTintInfo.text = "틴트 렌즈 색상: ${option.name} (${option.englishLabel})"
        tvTintLabel.text = "렌즈 농도 조절: $density%"
    }

    private fun refreshDiagnosis() {
        val bmp = currentBitmap
        if (bmp == null) {
            tvStatus.text = "먼저 착용 중인 안경 사진을 촬영해 주세요"
            return
        }
        val face = lastFace
        if (face == null) {
            tvStatus.text = "얼굴이 인식되지 않았습니다. 정면이 잘 보이게 다시 찍어보세요"
            return
        }
        applyLensTintPreview()
        tvStatus.text = buildFittingDiagnosis(face, bmp)
    }

    private fun applyLensTintPreview() {
        val base = currentBitmap ?: return
        val face = lastFace
        val progress = seekTint.progress
        val option = tintOptions[selectedTintIndex]

        if (face == null || progress <= 0 || option.name == "투명") {
            ivPhoto.setImageBitmap(base)
            return
        }

        val result = base.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)

        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        val box = face.boundingBox

        val eyeDist = if (leftEye != null && rightEye != null) {
            hypot((rightEye.x - leftEye.x).toDouble(), (rightEye.y - leftEye.y).toDouble()).toFloat()
        } else {
            box.width() * 0.36f
        }

        val leftCenterX = leftEye?.x ?: (box.left + box.width() * 0.32f)
        val leftCenterY = leftEye?.y ?: (box.top + box.height() * 0.38f)
        val rightCenterX = rightEye?.x ?: (box.left + box.width() * 0.68f)
        val rightCenterY = rightEye?.y ?: (box.top + box.height() * 0.38f)

        // 안경 렌즈 안쪽 규격에 맞게 폭·높이 축소 (테 바깥으로 튀어나오지 않도록 보정)
        val lensWidth = eyeDist * 0.56f
        val lensHeight = eyeDist * 0.38f
        val cornerRadius = lensHeight * 0.36f

        val midX = (leftCenterX + rightCenterX) / 2f
        val midY = (leftCenterY + rightCenterY) / 2f

        val lensPath = Path().apply {
            val leftLens = RectF(
                leftCenterX - lensWidth / 2f,
                leftCenterY - lensHeight / 2f,
                leftCenterX + lensWidth / 2f,
                leftCenterY + lensHeight / 2f
            )
            val rightLens = RectF(
                rightCenterX - lensWidth / 2f,
                rightCenterY - lensHeight / 2f,
                rightCenterX + lensWidth / 2f,
                rightCenterY + lensHeight / 2f
            )
            addRoundRect(leftLens, cornerRadius, cornerRadius, Path.Direction.CW)
            addRoundRect(rightLens, cornerRadius, cornerRadius, Path.Direction.CW)

            val rotMatrix = Matrix().apply {
                setRotate(-face.headEulerAngleZ, midX, midY)
            }
            transform(rotMatrix)
        }

        // 렌즈 전용 오프스크린 레이어에 틴트를 그린 뒤 MULTIPLY로 자연스럽게 합성
        val tintLayer = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val tintCanvas = Canvas(tintLayer)

        val tintAlpha = ((progress / 80f) * 165f).toInt().coerceIn(0, 175)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(tintAlpha, option.red, option.green, option.blue)
            style = Paint.Style.FILL
        }
        tintCanvas.drawPath(lensPath, fillPaint)

        // 렌즈 경계에 은은한 광택(반사) 라인 추가
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((tintAlpha * 0.35f).toInt().coerceIn(0, 80), 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = (eyeDist * 0.022f).coerceAtLeast(2f)
        }
        tintCanvas.drawPath(lensPath, sheenPaint)

        val blendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        }
        canvas.drawBitmap(tintLayer, 0f, 0f, blendPaint)
        tintLayer.recycle()

        ivPhoto.setImageBitmap(result)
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
                    applyLensTintPreview()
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

        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)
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

        val option = tintOptions[selectedTintIndex]
        val density = seekTint.progress
        val tintNote = "${option.name} 틴트($density%) — ${option.tip}"

        val distanceNote = if (faceWidthRatio < 0.28f) {
            " (조금 더 가까이 찍으면 디테일이 더 정확해집니다)"
        } else {
            ""
        }

        val finalScore = score.coerceIn(60, 98)
        return "어울림 점수 ${finalScore}점$distanceNote\n• $eyeBalanceNote\n• $shapeNote\n• $postureNote\n• $tintNote"
    }
}
