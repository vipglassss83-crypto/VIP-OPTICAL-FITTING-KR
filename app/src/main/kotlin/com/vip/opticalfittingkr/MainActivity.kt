package com.vip.opticalfittingkr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

enum class FrameShape(val label: String) {
    SQUARE("사각"),
    BOSTON("보스턴"),
    ROUND("라운드")
}

class MainActivity : AppCompatActivity() {

    private lateinit var ivFacePhoto: ImageView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var tintOverlayView: TintOverlayView
    private lateinit var tvTopScoreBanner: TextView
    private lateinit var tvSelectedTint: TextView
    private lateinit var tvDensityLabel: TextView
    private lateinit var tvDiagnosisResult: TextView
    private lateinit var seekDensity: SeekBar

    private var currentBitmap: Bitmap? = null
    private var lastDetectedFace: Face? = null
    private var pendingCameraUri: Uri? = null

    private var selectedTintName = "그린 (Green)"
    private var selectedTintColor = Color.rgb(54, 102, 74)
    private var tintDensity = 26
    private var selectedShape = FrameShape.BOSTON

    private val soundHandler = Handler(Looper.getMainLooper())

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            runCatching {
                val bitmap = decodeOrientedBitmap(uri) ?: return@registerForActivityResult
                setAnalyzedPhoto(bitmap)
            }.onFailure {
                tvDiagnosisResult.text = "사진을 불러오는 중 오류가 발생했습니다. 다른 사진으로 시도해 주세요."
            }
        }

    private val takePictureLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { success: Boolean ->
            val uri = pendingCameraUri
            if (!success || uri == null) {
                tvDiagnosisResult.text = "카메라 촬영이 취소되었거나 실패했습니다."
                return@registerForActivityResult
            }
            runCatching {
                val bitmap = decodeOrientedBitmap(uri) ?: return@runCatching
                setAnalyzedPhoto(bitmap)
            }.onFailure {
                tvDiagnosisResult.text = "촬영된 사진을 불러오는 중 오류가 발생했습니다."
            }
        }

    private val requestCameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted: Boolean ->
            if (granted) {
                openCameraInternal()
            } else {
                tvDiagnosisResult.text = "카메라 권한이 거부되었습니다. 앱 정보 > 권한에서 카메라를 허용해 주세요."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        ivFacePhoto = findViewById(R.id.ivFacePhoto)
        overlayContainer = findViewById(R.id.overlayContainer)
        tvSelectedTint = findViewById(R.id.tvSelectedTint)
        tvDensityLabel = findViewById(R.id.tvDensityLabel)
        tvDiagnosisResult = findViewById(R.id.tvDiagnosisResult)
        seekDensity = findViewById(R.id.seekDensity)

        tintOverlayView = TintOverlayView(this)
        overlayContainer.removeAllViews()
        overlayContainer.addView(
            tintOverlayView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        tvTopScoreBanner = TextView(this).apply {
            text = ""
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            val dp = resources.displayMetrics.density.toInt()
            setPadding(14 * dp, 7 * dp, 14 * dp, 7 * dp)
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 32, 34, 44))
                cornerRadius = 20f * dp
            }
            visibility = View.INVISIBLE
        }
        val bannerParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = (10 * resources.displayMetrics.density).toInt()
        }
        overlayContainer.addView(tvTopScoreBanner, bannerParams)

        findViewById<Button>(R.id.btnTintPurple).apply {
            text = "렌즈:${selectedShape.label}"
            setOnClickListener {
                selectedShape = when (selectedShape) {
                    FrameShape.BOSTON -> FrameShape.SQUARE
                    FrameShape.SQUARE -> FrameShape.ROUND
                    FrameShape.ROUND -> FrameShape.BOSTON
                }
                text = "렌즈:${selectedShape.label}"
                tintOverlayView.setLensShape(selectedShape)
                currentBitmap?.let { bmp ->
                    lastDetectedFace?.let { face ->
                        applyFaceLandmarksToOverlay(bmp, face)
                        updateDiagnosisText(bmp, face, playSound = true)
                    }
                }
            }
        }

        seekDensity.progress = tintDensity
        updateTintLabels()
        tintOverlayView.setTint(selectedTintColor, tintDensity)
        tintOverlayView.setLensShape(selectedShape)

        bindTintButtons()
        bindControls()
    }

    override fun onDestroy() {
        soundHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun launchCameraCapture() {
        val hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCameraPermission) {
            openCameraInternal()
        } else {
            requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openCameraInternal() {
        runCatching {
            val imagesDir = File(cacheDir, "images").apply { mkdirs() }
            val photoFile = File(imagesDir, "capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                photoFile
            )
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        }.onFailure { e ->
            tvDiagnosisResult.text = "카메라 실행 오류: ${e.message ?: "FileProvider 설정을 확인해 주세요."}"
        }
    }

    private fun setAnalyzedPhoto(bitmap: Bitmap) {
        currentBitmap = bitmap
        ivFacePhoto.setImageBitmap(bitmap)
        tintOverlayView.resetAdjustment()
        ivFacePhoto.post {
            if (!isFinishing && !isDestroyed) {
                detectFaceAndPlaceTint(bitmap)
            }
        }
    }

    private fun bindTintButtons() {
        findViewById<Button>(R.id.btnTintClear).setOnClickListener {
            updateTint("투명 (Clear)", Color.TRANSPARENT, 0)
        }
        findViewById<Button>(R.id.btnTintBrown).setOnClickListener {
            val next = if (tintDensity > 0) tintDensity.coerceIn(18, 45) else 28
            updateTint("브라운 (Brown)", Color.rgb(138, 86, 46), next)
        }
        findViewById<Button>(R.id.btnTintGreen).setOnClickListener {
            val next = if (tintDensity > 0) tintDensity.coerceIn(18, 45) else 26
            updateTint("그린 (Green)", Color.rgb(54, 102, 74), next)
        }
        findViewById<Button>(R.id.btnTintBlue).setOnClickListener {
            val next = if (tintDensity > 0) tintDensity.coerceIn(15, 40) else 22
            updateTint("블루 (Blue)", Color.rgb(58, 104, 158), next)
        }
        findViewById<Button>(R.id.btnTintYellow).setOnClickListener {
            val next = if (tintDensity > 0) tintDensity.coerceIn(15, 40) else 24
            updateTint("옐로우 (Yellow)", Color.rgb(212, 168, 44), next)
        }
    }

    private fun bindControls() {
        seekDensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val capped = progress.coerceAtMost(50)
                if (progress != capped) {
                    seekBar?.progress = capped
                }
                tintDensity = capped
                updateTintLabels()
                tintOverlayView.setTint(selectedTintColor, capped)
                val bmp = currentBitmap
                val face = lastDetectedFace
                if (bmp != null && face != null) {
                    updateDiagnosisText(bmp, face, playSound = false)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        findViewById<Button>(R.id.btnResetTint).apply {
            text = "사진 촬영"
            setOnClickListener {
                launchCameraCapture()
            }
        }

        findViewById<Button>(R.id.btnPickPhoto).apply {
            text = "사진 선택"
            setOnClickListener {
                pickImageLauncher.launch("image/*")
            }
        }

        findViewById<Button>(R.id.btnAnalyze).apply {
            text = "어울림 분석"
            setOnClickListener {
                val bitmap = currentBitmap
                if (bitmap == null) {
                    tvDiagnosisResult.text = "먼저 '사진 촬영' 또는 '사진 선택'으로 사진을 불러와 주세요."
                } else {
                    tintOverlayView.resetAdjustment()
                    detectFaceAndPlaceTint(bitmap)
                }
            }
        }
    }

    private fun updateTint(name: String, color: Int, density: Int) {
        selectedTintName = name
        selectedTintColor = color
        tintDensity = density.coerceIn(0, 50)
        seekDensity.progress = tintDensity
        updateTintLabels()
        tintOverlayView.setTint(color, tintDensity)
        val bmp = currentBitmap
        val face = lastDetectedFace
        if (bmp != null && face != null) {
            updateDiagnosisText(bmp, face, playSound = false)
        }
    }

    private fun updateTintLabels() {
        tvSelectedTint.text = "틴트 렌즈 색상: $selectedTintName"
        tvDensityLabel.text = "렌즈 농도 조절: ${tintDensity}% (자연광 최대 50%)"
    }

    private fun playKaraokeScoreSound(score: Int) {
        runCatching {
            val toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 85)
            if (score >= 88) {
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 110)
                soundHandler.postDelayed({
                    runCatching { toneGen.startTone(ToneGenerator.TONE_PROP_BEEP2, 130) }
                }, 130)
                soundHandler.postDelayed({
                    runCatching { toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 200) }
                    soundHandler.postDelayed({
                        runCatching { toneGen.release() }
                    }, 240)
                }, 280)
            } else if (score >= 75) {
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 160)
                soundHandler.postDelayed({
                    runCatching { toneGen.release() }
                }, 200)
            } else {
                toneGen.startTone(ToneGenerator.TONE_PROP_NACK, 260)
                soundHandler.postDelayed({
                    runCatching { toneGen.release() }
                }, 300)
            }
        }
    }

    // 눈 주변 림(테) 밝기 대비를 대략 살펴 안경 착용 여부를 가늠
    private fun looksLikeWearingGlasses(bitmap: Bitmap, face: Face): Boolean {
        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position ?: return false
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position ?: return false
        val eyeSpan = hypot(rightEye.x - leftEye.x, rightEye.y - leftEye.y)
        if (eyeSpan < 16f) return false

        fun sampleEyeRimContrast(eye: PointF): Float {
            val r = (eyeSpan * 0.34f).toInt().coerceAtLeast(6)
            val cx = eye.x.toInt().coerceIn(r, bitmap.width - r - 1)
            val cy = eye.y.toInt().coerceIn(r, bitmap.height - r - 1)
            if (cx <= r || cy <= r) return 0f

            fun luma(x: Int, y: Int): Float {
                val c = bitmap.getPixel(x, y)
                return 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
            }

            val topLuma = luma(cx, (cy - r).coerceAtLeast(0))
            val bottomLuma = luma(cx, (cy + r).coerceAtMost(bitmap.height - 1))
            val innerLuma = luma(cx, cy)
            return maxOf(abs(topLuma - innerLuma), abs(bottomLuma - innerLuma))
        }

        val avgContrast = (sampleEyeRimContrast(leftEye) + sampleEyeRimContrast(rightEye)) / 2f
        return avgContrast >= 36f
    }

    private fun detectFaceAndPlaceTint(bitmap: Bitmap) {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .build()

        val detector = FaceDetection.getClient(options)
        val inputImage = InputImage.fromBitmap(bitmap, 0)

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                if (face == null) {
                    tvTopScoreBanner.visibility = View.INVISIBLE
                    tvDiagnosisResult.text = "얼굴을 찾지 못했습니다. 정면 사진으로 다시 시도해 주세요."
                    return@addOnSuccessListener
                }
                lastDetectedFace = face
                applyFaceLandmarksToOverlay(bitmap, face)
                updateDiagnosisText(bitmap, face, playSound = true)
            }
            .addOnFailureListener {
                if (!isFinishing && !isDestroyed) {
                    tvTopScoreBanner.visibility = View.INVISIBLE
                    tvDiagnosisResult.text = "얼굴 분석 중 문제가 발생했습니다. 다시 시도해 주세요."
                }
            }
            .addOnCompleteListener {
                runCatching { detector.close() }
            }
    }

    private fun applyFaceLandmarksToOverlay(bitmap: Bitmap, face: Face) {
        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        if (leftEye == null || rightEye == null) return
        if (ivFacePhoto.width <= 0 || ivFacePhoto.height <= 0) return

        val rect = computeFitCenterRect(
            bitmap.width,
            bitmap.height,
            ivFacePhoto.width,
            ivFacePhoto.height
        )
        val scale = rect.width() / bitmap.width.toFloat()

        val p1 = PointF(rect.left + leftEye.x * scale, rect.top + leftEye.y * scale)
        val p2 = PointF(rect.left + rightEye.x * scale, rect.top + rightEye.y * scale)
        val firstEye = if (p1.x <= p2.x) p1 else p2
        val secondEye = if (p1.x <= p2.x) p2 else p1

        val eyeDistance = hypot(secondEye.x - firstEye.x, secondEye.y - firstEye.y)
        val lensWidth = eyeDistance * 0.84f
        val lensHeight = when (selectedShape) {
            FrameShape.SQUARE -> lensWidth * 0.72f
            FrameShape.BOSTON -> lensWidth * 0.80f
            FrameShape.ROUND -> lensWidth * 0.88f
        }
        val tiltAngle = -face.headEulerAngleZ

        tintOverlayView.setEyes(firstEye, secondEye, lensWidth, lensHeight, tiltAngle)
    }

    private fun updateDiagnosisText(bitmap: Bitmap, face: Face, playSound: Boolean) {
        val tilt = abs(face.headEulerAngleZ)
        val faceW = face.boundingBox.width().toFloat().coerceAtLeast(1f)
        val faceH = face.boundingBox.height().toFloat().coerceAtLeast(1f)
        val ratio = faceH / faceW

        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        val eyeSpan = if (leftEye != null && rightEye != null) {
            hypot(rightEye.x - leftEye.x, rightEye.y - leftEye.y)
        } else {
            faceW * 0.36f
        }
        val eyeToFaceRatio = eyeSpan / faceW

        val faceShape = when {
            ratio > 1.32f -> "세로가 다소 긴 계란·긴 얼굴형"
            ratio < 1.14f -> "가로 볼륨이 안정적인 둥근·각진 얼굴형"
            else -> "가로·세로 균형이 고른 계란형"
        }

        val hasGlasses = looksLikeWearingGlasses(bitmap, face)
        val dp = resources.displayMetrics.density

        if (!hasGlasses) {
            // 안경 미착용(맨얼굴)일 때는 어울림 점수를 띄우지 않음
            tvTopScoreBanner.text = "맨얼굴 · 안경 미착용"
            tvTopScoreBanner.background = GradientDrawable().apply {
                setColor(Color.argb(220, 68, 72, 86))
                cornerRadius = 20f * dp
            }
            tvTopScoreBanner.visibility = View.VISIBLE

            val recommendedShape = when {
                ratio > 1.32f -> "보스턴·라운드 프레임 (세로 비율 완화)"
                ratio < 1.14f -> "스퀘어·하금 프레임 (윤곽 정리 및 또렷한 인상)"
                else -> "보스턴·스퀘어 데일리 프레임 (균형감 유지)"
            }

            tvDiagnosisResult.text = buildString {
                appendLine("현재 안경 미착용 상태 ($faceShape)")
                appendLine("• 안경테 조화 평가: 안경을 착용하지 않은 사진이라 착용 테 어울림 점수는 표시하지 않았습니다.")
                appendLine("• 추천 프레임 스타일: $recommendedShape")
                appendLine("")
                appendLine("용도별 추천 틴트 색상 및 장점")
                appendLine("• 주간 운전·야외 활동 — 브라운 (25~35%): 청색광 산란을 줄여 도로·표지판 대비가 선명해지고 인상이 따뜻하고 부드러워 보입니다.")
                appendLine("• 장시간 외출·산책 — 그린 (20~30%): 빛을 고르게 걸러 색 왜곡이 적고 장시간 착용해도 눈 피로가 덜합니다.")
                appendLine("• 야간 운전·흐린 날 — 옐로우 (15~25%): 어둡고 흐린 환경에서 윤곽 대비감을 끌어올려 사물 구분이 또렷해집니다.")
                append("• 실내 조명·데일리 포인트 — 블루 (15~25%): 형광등·실내 눈부심을 가볍게 완화하면서 깔끔하고 세련된 인상을 줍니다.")
            }
            return
        }

        val proportionDetail = when {
            ratio > 1.32f ->
                "중안부 세로 비중이 있는 편이라 현재 착용 중인 안경테의 상하 폭이 시선을 자연스럽게 가로로 나눠 주어 얼굴이 길어 보이지 않게 잡아줍니다."
            ratio < 1.14f ->
                "얼굴 가로 폭에 비해 현재 프레임의 상단 라인이 눈썹 아래를 또렷하게 정리해 주어 윤곽이 흐려지지 않고 단정한 인상을 만들어 줍니다."
            else ->
                "이마·광대·턱선으로 이어지는 비율이 고른 편이라 현재 착용한 안경테가 광대 바깥으로 과하게 튀어나오지 않고 얼굴 중심에 안정적으로 안착해 있습니다."
        }

        val eyeBalanceDetail = when {
            eyeToFaceRatio > 0.40f ->
                "얼굴 폭 대비 양쪽 눈 간격이 시원하게 트여 있어 미간 브릿지가 답답해 보이지 않고 동공이 렌즈 중앙 부근에 편안하게 놓입니다."
            eyeToFaceRatio < 0.32f ->
                "양쪽 눈 간격이 비교적 오밀조밀한 편이라 안경테 바깥쪽 여백이 인상을 넓어 보이게 보완해 주며 시선이 가운데로 자연스럽게 모입니다."
            else ->
                "양쪽 눈 간격과 얼굴 폭 비율이 표준에 가까워 현재 안경테의 렌즈 가로 폭과 브릿지 간격이 무리 없이 조화를 이룹니다."
        }

        val tiltDetail = if (tilt < 4f) {
            "좌우 수평 기울기가 ${"%.1f".format(tilt)}°로 안정적이라 프레임 상단 라인이 눈썹 흐름과 나란히 정돈되어 보입니다."
        } else {
            "촬영 각도상 고개가 ${"%.1f".format(tilt)}° 기울어져 있으나, 좌우 눈높이 축을 따라 테 중심이 자연스럽게 유지되고 있습니다."
        }

        val score = (97 - (tilt * 0.9f) - (abs(ratio - 1.23f) * 18f)).toInt().coerceIn(62, 98)

        val verdictLabel = when {
            score >= 90 -> "완전 어울림!"
            score >= 80 -> "잘 어울림"
            score >= 70 -> "무난한 편"
            else -> "안어울리는 편 · 다른 테 추천"
        }

        val bannerColor = when {
            score >= 85 -> Color.argb(230, 38, 128, 76)
            score >= 75 -> Color.argb(230, 148, 102, 24)
            else -> Color.argb(230, 168, 44, 52)
        }

        tvTopScoreBanner.text = "${score}점 · $verdictLabel"
        tvTopScoreBanner.background = GradientDrawable().apply {
            setColor(bannerColor)
            cornerRadius = 20f * dp
        }
        tvTopScoreBanner.visibility = View.VISIBLE

        if (playSound) {
            playKaraokeScoreSound(score)
        }

        val currentTintBenefit = when {
            selectedTintName.startsWith("브라운") -> "인상이 부드러워지며 야외·운전 시 눈부심 완화에 적합"
            selectedTintName.startsWith("옐로우") -> "흐린 날이나 저조도 환경에서 시야 대비감을 살리는 톤"
            selectedTintName.startsWith("그린") -> "눈 피로를 줄이고 자연광 색감을 편안하게 유지하는 톤"
            selectedTintName.startsWith("블루") -> "시원하고 세련된 인상을 주며 실내·포인트 스타일에 활용 가능"
            else -> "프레임 자체의 라인과 얼굴 윤곽 조화를 투명 상태로 확인 중"
        }

        tvDiagnosisResult.text = buildString {
            appendLine("현재 안경테 어울림 평가: ${score}점 ($verdictLabel · $faceShape)")
            appendLine("• 비율 조화: $proportionDetail")
            appendLine("• 눈 간격·중심: $eyeBalanceDetail")
            appendLine("• 수평 정렬: $tiltDetail")
            appendLine("• 현재 적용 틴트: $selectedTintName (${tintDensity}%) — $currentTintBenefit")
            appendLine("")
            appendLine("용도별 추천 틴트 색상 및 장점")
            appendLine("• 주간 운전·야외 활동 — 브라운 (25~35%): 청색광 산란을 줄여 도로·표지판 대비가 선명해지고 인상이 따뜻하고 부드러워 보입니다.")
            appendLine("• 장시간 외출·산책 — 그린 (20~30%): 빛을 고르게 걸러 색 왜곡이 적고 장시간 착용해도 눈 피로가 덜합니다.")
            appendLine("• 야간 운전·흐린 날 — 옐로우 (15~25%): 어둡고 흐린 환경에서 윤곽 대비감을 끌어올려 사물 구분이 또렷해집니다.")
            append("• 실내 조명·데일리 포인트 — 블루 (15~25%): 형광등·실내 눈부심을 가볍게 완화하면서 깔끔하고 세련된 인상을 줍니다.")
        }
    }

    private fun computeFitCenterRect(srcW: Int, srcH: Int, dstW: Int, dstH: Int): RectF {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0) {
            return RectF(0f, 0f, dstW.toFloat(), dstH.toFloat())
        }
        val scale = minOf(dstW.toFloat() / srcW, dstH.toFloat() / srcH)
        val drawnW = srcW * scale
        val drawnH = srcH * scale
        val left = (dstW - drawnW) / 2f
        val top = (dstH - drawnH) / 2f
        return RectF(left, top, left + drawnW, top + drawnH)
    }

    private fun decodeOrientedBitmap(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > 1600 || bounds.outHeight / sampleSize > 1600) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val raw = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val orientation = runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        }
        return if (matrix.isIdentity) {
            raw
        } else {
            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (rotated != raw) raw.recycle()
            rotated
        }
    }
}

class TintOverlayView(context: Context) : View(context) {

    private var leftEyeCenter: PointF? = null
    private var rightEyeCenter: PointF? = null
    private var baseLensW = 0f
    private var baseLensH = 0f
    private var tiltDeg = 0f

    private var offsetX = 0f
    private var offsetY = 0f
    private var userScale = 1f
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private var tintColor = Color.rgb(54, 102, 74)
    private var densityPercent = 26
    private var lensShape = FrameShape.BOSTON

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                userScale = (userScale * detector.scaleFactor).coerceIn(0.60f, 1.65f)
                invalidate()
                return true
            }
        }
    )

    fun setTint(color: Int, density: Int) {
        tintColor = color
        densityPercent = density.coerceIn(0, 50)
        invalidate()
    }

    fun setLensShape(shape: FrameShape) {
        lensShape = shape
        invalidate()
    }

    fun setEyes(left: PointF, right: PointF, lensW: Float, lensH: Float, angleDeg: Float) {
        leftEyeCenter = PointF(left.x, left.y)
        rightEyeCenter = PointF(right.x, right.y)
        baseLensW = lensW
        baseLensH = lensH
        tiltDeg = angleDeg
        invalidate()
    }

    fun resetAdjustment() {
        offsetX = 0f
        offsetY = 0f
        userScale = 1f
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    offsetX += event.x - lastTouchX
                    offsetY += event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y
                    invalidate()
                }
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = leftEyeCenter ?: return
        val right = rightEyeCenter ?: return
        if (densityPercent <= 0 || tintColor == Color.TRANSPARENT) return

        val lx = left.x + offsetX
        val ly = left.y + offsetY
        val rx = right.x + offsetX
        val ry = right.y + offsetY
        val w = baseLensW * userScale
        val h = baseLensH * userScale

        val alpha = ((densityPercent / 100f) * 230f).toInt().coerceIn(0, 120)
        fillPaint.color = Color.argb(
            alpha,
            Color.red(tintColor),
            Color.green(tintColor),
            Color.blue(tintColor)
        )
        drawLensShape(canvas, lx, ly, w, h, tiltDeg, fillPaint)
        drawLensShape(canvas, rx, ry, w, h, tiltDeg, fillPaint)
    }

    private fun drawLensShape(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        angleDeg: Float,
        paint: Paint
    ) {
        val hw = w / 2f
        val hh = h / 2f

        val path = when (lensShape) {
            FrameShape.SQUARE -> Path().apply {
                addRoundRect(RectF(-hw, -hh, hw, hh), hw * 0.16f, hh * 0.16f, Path.Direction.CW)
            }
            FrameShape.ROUND -> Path().apply {
                addOval(RectF(-hw, -hh, hw, hh), Path.Direction.CW)
            }
            FrameShape.BOSTON -> Path().apply {
                moveTo(-hw * 0.92f, -hh * 0.76f)
                quadTo(0f, -hh * 0.94f, hw * 0.92f, -hh * 0.76f)
                cubicTo(hw * 1.05f, -hh * 0.15f, hw * 0.92f, hh * 0.90f, 0f, hh * 0.96f)
                cubicTo(-hw * 0.92f, hh * 0.90f, -hw * 1.05f, -hh * 0.15f, -hw * 0.92f, -hh * 0.76f)
                close()
            }
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}
