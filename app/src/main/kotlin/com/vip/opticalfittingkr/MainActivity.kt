package com.vip.opticalfittingkr

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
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
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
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
    private lateinit var tvSelectedTint: TextView
    private lateinit var tvDensityLabel: TextView
    private lateinit var tvDiagnosisResult: TextView
    private lateinit var seekDensity: SeekBar

    private var currentBitmap: Bitmap? = null
    private var lastDetectedFace: Face? = null

    private var selectedTintName = "브라운 (Brown)"
    private var selectedTintColor = Color.rgb(138, 86, 46)
    private var tintDensity = 28
    private var selectedShape = FrameShape.BOSTON
    private var showVirtualFrame = true

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            runCatching {
                val bitmap = decodeOrientedBitmap(uri) ?: return@registerForActivityResult
                setAnalyzedPhoto(bitmap)
            }.onFailure {
                tvDiagnosisResult.text = "사진을 불러오는 중 문제가 발생했습니다. 다른 사진으로 시도해 주세요."
            }
        }

    private val takePhotoLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            runCatching {
                val data = result.data
                val uri = data?.data
                val bitmap = when {
                    uri != null -> decodeOrientedBitmap(uri)
                    else -> {
                        @Suppress("DEPRECATION")
                        (data?.extras?.get("data") as? Bitmap)?.let { cap ->
                            Bitmap.createScaledBitmap(cap, cap.width * 2, cap.height * 2, true)
                        }
                    }
                }
                if (bitmap != null) {
                    setAnalyzedPhoto(bitmap)
                } else {
                    tvDiagnosisResult.text = "촬영된 사진을 가져오지 못했습니다. '사진 선택'을 이용해 주세요."
                }
            }.onFailure {
                tvDiagnosisResult.text = "카메라 사진 처리 중 오류가 발생했습니다. '사진 선택'을 이용해 주세요."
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

        findViewById<Button>(R.id.btnTintPurple).apply {
            text = "테:${selectedShape.label}"
            setOnClickListener {
                selectedShape = when (selectedShape) {
                    FrameShape.BOSTON -> FrameShape.SQUARE
                    FrameShape.SQUARE -> FrameShape.ROUND
                    FrameShape.ROUND -> FrameShape.BOSTON
                }
                showVirtualFrame = true
                text = "테:${selectedShape.label}"
                tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
                currentBitmap?.let { bmp ->
                    lastDetectedFace?.let { face ->
                        applyFaceLandmarksToOverlay(bmp, face)
                        updateDiagnosisText(face)
                    }
                }
            }
        }

        seekDensity.progress = tintDensity
        updateTintLabels()
        tintOverlayView.setTint(selectedTintColor, tintDensity)
        tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)

        bindTintButtons()
        bindControls()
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
            showVirtualFrame = !showVirtualFrame
            tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
            updateTint("투명 (Clear)", Color.TRANSPARENT, 0)
        }
        findViewById<Button>(R.id.btnTintBrown).setOnClickListener {
            showVirtualFrame = true
            tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
            updateTint("브라운 (Brown)", Color.rgb(138, 86, 46), tintDensity.coerceIn(18, 45).takeIf { it > 0 } ?: 28)
        }
        findViewById<Button>(R.id.btnTintGreen).setOnClickListener {
            showVirtualFrame = true
            tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
            updateTint("그린 (Green)", Color.rgb(54, 102, 74), tintDensity.coerceIn(18, 45).takeIf { it > 0 } ?: 26)
        }
        findViewById<Button>(R.id.btnTintBlue).setOnClickListener {
            showVirtualFrame = true
            tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
            updateTint("블루 (Blue)", Color.rgb(58, 104, 158), tintDensity.coerceIn(15, 40).takeIf { it > 0 } ?: 22)
        }
        findViewById<Button>(R.id.btnTintYellow).setOnClickListener {
            showVirtualFrame = true
            tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
            updateTint("옐로우 (Yellow)", Color.rgb(212, 168, 44), tintDensity.coerceIn(15, 40).takeIf { it > 0 } ?: 24)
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
                lastDetectedFace?.let { updateDiagnosisText(it) }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        findViewById<Button>(R.id.btnResetTint).apply {
            text = "사진 촬영"
            setOnClickListener {
                runCatching {
                    val cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    takePhotoLauncher.launch(cameraIntent)
                }.onFailure {
                    pickImageLauncher.launch("image/*")
                }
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
                    tvDiagnosisResult.text = "먼저 '사진 촬영' 또는 '사진 선택'으로 얼굴/착용샷을 불러와 주세요."
                } else {
                    showVirtualFrame = true
                    tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)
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
        lastDetectedFace?.let { updateDiagnosisText(it) }
    }

    private fun updateTintLabels() {
        tvSelectedTint.text = "틴트 렌즈 색상: $selectedTintName"
        tvDensityLabel.text = "렌즈 농도 조절: ${tintDensity}% (자연광 최대 50%)"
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
                    tvDiagnosisResult.text = "얼굴을 찾지 못했습니다. 정면 사진으로 다시 시도해 주세요."
                    return@addOnSuccessListener
                }

                // 맨얼굴 비율에 맞춰 추천 안경테 모양 자동 제안
                val faceW = face.boundingBox.width().toFloat().coerceAtLeast(1f)
                val faceH = face.boundingBox.height().toFloat().coerceAtLeast(1f)
                val ratio = faceH / faceW
                selectedShape = when {
                    ratio > 1.32f -> FrameShape.BOSTON
                    ratio < 1.14f -> FrameShape.SQUARE
                    else -> FrameShape.BOSTON
                }
                findViewById<Button>(R.id.btnTintPurple).text = "테:${selectedShape.label}"
                showVirtualFrame = true
                tintOverlayView.setFrameShape(selectedShape, showVirtualFrame)

                lastDetectedFace = face
                applyFaceLandmarksToOverlay(bitmap, face)
                updateDiagnosisText(face)
            }
            .addOnFailureListener {
                if (!isFinishing && !isDestroyed) {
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
        val lensWidth = eyeDistance * 0.86f
        val lensHeight = when (selectedShape) {
            FrameShape.SQUARE -> lensWidth * 0.72f
            FrameShape.BOSTON -> lensWidth * 0.80f
            FrameShape.ROUND -> lensWidth * 0.88f
        }
        val tiltAngle = -face.headEulerAngleZ

        tintOverlayView.setEyes(firstEye, secondEye, lensWidth, lensHeight, tiltAngle)
    }

    private fun updateDiagnosisText(face: Face) {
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
            ratio > 1.32f -> "긴 얼굴형"
            ratio < 1.14f -> "둥근/각진 얼굴형"
            else -> "균형 잡힌 계란형"
        }

        val recommendedFrame = when {
            ratio > 1.32f -> "보스턴·라운드 아세테이트 추천 (세로 길이 완화)"
            ratio < 1.14f -> "스퀘어·하금/각진 프레임 추천 (인상 또렷함 강조)"
            eyeToFaceRatio > 0.40f -> "미디엄 사이즈 보스턴·메탈 콤비 추천"
            else -> "보스턴·스퀘어 데일리 프레임 추천"
        }

        val fitScore = (97 - (tilt * 0.9f) - (abs(ratio - 1.23f) * 18f)).toInt().coerceIn(80, 96)
        val balanceText = if (tilt < 4f) {
            "정면 수평 밸런스 양호 (${"%.1f".format(tilt)}°)"
        } else {
            "고개 기울기 ${"%.1f".format(tilt)}° 보정 반영"
        }

        val tintAdvice = when {
            selectedTintName.startsWith("브라운") -> "인상이 부드러워지며 야외·운전 시 눈부심 완화에 적합"
            selectedTintName.startsWith("옐로우") -> "흐린 날이나 저조도 환경에서 시야 대비감을 살리는 톤"
            selectedTintName.startsWith("그린") -> "눈 피로를 줄이고 자연광 색감을 편안하게 유지하는 톤"
            selectedTintName.startsWith("블루") -> "시원하고 세련된 인상을 주며 실내·포인트 스타일에 활용 가능"
            else -> "추천 안경테와 틴트 조합 확인 중"
        }

        tvDiagnosisResult.text = buildString {
            appendLine("어울림 점수 ${fitScore}점 · $faceShape · 현재 씌운 테: ${selectedShape.label}")
            appendLine("• 추천 안경테: $recommendedFrame")
            appendLine("• 정렬 상태: $balanceText")
            appendLine("• 틴트 추천: $selectedTintName (${tintDensity}%) — $tintAdvice")
            append("• 가상 안경테/틴트는 한 손가락 드래그로 이동, 두 손가락 핀치로 크기 조절하세요.")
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

    private var tintColor = Color.rgb(138, 86, 46)
    private var densityPercent = 28
    private var frameShape = FrameShape.BOSTON
    private var showFrame = true

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(175, 35, 38, 46)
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

    fun setFrameShape(shape: FrameShape, drawFrame: Boolean) {
        frameShape = shape
        showFrame = drawFrame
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

        val lx = left.x + offsetX
        val ly = left.y + offsetY
        val rx = right.x + offsetX
        val ry = right.y + offsetY
        val w = baseLensW * userScale
        val h = baseLensH * userScale

        val hasTint = densityPercent > 0 && tintColor != Color.TRANSPARENT
        if (hasTint) {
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

        // 맨얼굴일 때 추천 안경테(좌우 프레임 + 브릿지)를 얹어 미리보기
        if (showFrame) {
            framePaint.strokeWidth = (w * 0.065f).coerceIn(4f, 11f)
            drawLensShape(canvas, lx, ly, w, h, tiltDeg, framePaint)
            drawLensShape(canvas, rx, ry, w, h, tiltDeg, framePaint)

            val bridgeStartX = lx + (w * 0.45f)
            val bridgeEndX = rx - (w * 0.45f)
            if (bridgeEndX > bridgeStartX) {
                val midX = (bridgeStartX + bridgeEndX) / 2f
                val midY = ((ly + ry) / 2f) - (h * 0.14f)
                val bridgePath = Path().apply {
                    moveTo(bridgeStartX, ly - h * 0.14f)
                    quadTo(midX, midY - h * 0.08f, bridgeEndX, ry - h * 0.14f)
                }
                canvas.drawPath(bridgePath, framePaint)
            }
        }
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

        val path = when (frameShape) {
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
