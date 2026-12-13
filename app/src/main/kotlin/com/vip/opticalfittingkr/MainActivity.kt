package com.vip.opticalfittingkr

import android.content.Context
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
    private var tintDensity = 30

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val bitmap = decodeOrientedBitmap(uri) ?: return@registerForActivityResult
            currentBitmap = bitmap
            ivFacePhoto.setImageBitmap(bitmap)
            ivFacePhoto.post { detectFaceAndPlaceTint(bitmap) }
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
        overlayContainer.addView(
            tintOverlayView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        tintOverlayView.setTint(selectedTintColor, tintDensity)

        bindTintButtons()
        bindControls()
    }

    private fun bindTintButtons() {
        findViewById<Button>(R.id.btnTintClear).setOnClickListener {
            updateTint("투명 (Clear)", Color.TRANSPARENT, 0)
        }
        findViewById<Button>(R.id.btnTintBrown).setOnClickListener {
            updateTint("브라운 (Brown)", Color.rgb(138, 86, 46), tintDensity.coerceAtLeast(25))
        }
        findViewById<Button>(R.id.btnTintGreen).setOnClickListener {
            updateTint("그린 (Green)", Color.rgb(54, 102, 74), tintDensity.coerceAtLeast(25))
        }
        findViewById<Button>(R.id.btnTintBlue).setOnClickListener {
            updateTint("블루 (Blue)", Color.rgb(58, 104, 158), tintDensity.coerceAtLeast(20))
        }
        findViewById<Button>(R.id.btnTintYellow).setOnClickListener {
            updateTint("옐로우 (Yellow)", Color.rgb(212, 168, 44), tintDensity.coerceAtLeast(20))
        }
        findViewById<Button>(R.id.btnTintPurple).setOnClickListener {
            updateTint("퍼플 (Purple)", Color.rgb(122, 82, 148), tintDensity.coerceAtLeast(25))
        }
    }

    private fun bindControls() {
        seekDensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tintDensity = progress
                tvDensityLabel.text = "렌즈 농도 조절: ${progress}%"
                tintOverlayView.setTint(selectedTintColor, progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        findViewById<Button>(R.id.btnPickPhoto).setOnClickListener {
            pickImageLauncher.launch("image/*")
        }

        findViewById<Button>(R.id.btnResetTint).setOnClickListener {
            tintOverlayView.resetAdjustment()
            val bitmap = currentBitmap
            if (bitmap != null) {
                detectFaceAndPlaceTint(bitmap)
            }
        }

        findViewById<Button>(R.id.btnAnalyze).setOnClickListener {
            val bitmap = currentBitmap
            if (bitmap == null) {
                tvDiagnosisResult.text = "먼저 '사진 선택'으로 착용샷을 불러와 주세요."
            } else {
                detectFaceAndPlaceTint(bitmap)
            }
        }
    }

    private fun updateTint(name: String, color: Int, density: Int) {
        selectedTintName = name
        selectedTintColor = color
        tintDensity = density
        seekDensity.progress = density
        tvSelectedTint.text = "틴트 렌즈 색상: $name"
        tvDensityLabel.text = "렌즈 농도 조절: ${density}%"
        tintOverlayView.setTint(color, density)
    }

    private fun detectFaceAndPlaceTint(bitmap: Bitmap) {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .build()

        val detector = FaceDetection.getClient(options)
        val inputImage = InputImage.fromBitmap(bitmap, 0)

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                if (face == null) {
                    tvDiagnosisResult.text = "얼굴을 찾지 못했습니다. 정면 착용샷으로 다시 시도해 주세요."
                    return@addOnSuccessListener
                }
                lastDetectedFace = face
                applyFaceLandmarksToOverlay(bitmap, face)
                updateDiagnosisText(face)
            }
            .addOnFailureListener {
                tvDiagnosisResult.text = "얼굴 분석 중 오류가 발생했습니다. 다시 시도해 주세요."
            }
            .addOnCompleteListener {
                detector.close()
            }
    }

    private fun applyFaceLandmarksToOverlay(bitmap: Bitmap, face: Face) {
        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        if (leftEye == null || rightEye == null) return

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
        val lensWidth = eyeDistance * 0.78f
        val lensHeight = lensWidth * 0.76f
        val tiltAngle = -face.headEulerAngleZ

        tintOverlayView.setEyes(firstEye, secondEye, lensWidth, lensHeight, tiltAngle)
    }

    private fun updateDiagnosisText(face: Face) {
        val tilt = abs(face.headEulerAngleZ)
        val balanceText = if (tilt < 4f) "정면 수평 밸런스 안정적" else "고개 기울기 ${"%.1f".format(tilt)}° 보정 반영"
        tvDiagnosisResult.text = buildString {
            appendLine("피팅 진단 완료")
            appendLine("• $balanceText")
            appendLine("• 현재 틴트: $selectedTintName / 농도 ${tintDensity}%")
            append("• 렌즈가 테와 살짝 어긋나면 사진 위를 드래그·핀치해 미세 조정하세요.")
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
        val raw = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it)
        } ?: return null

        val orientation = contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        }
        return if (matrix.isIdentity) {
            raw
        } else {
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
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
    private var densityPercent = 30

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(70, 255, 255, 255)
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                userScale = (userScale * detector.scaleFactor).coerceIn(0.65f, 1.55f)
                invalidate()
                return true
            }
        }
    )

    fun setTint(color: Int, density: Int) {
        tintColor = color
        densityPercent = density.coerceIn(0, 80)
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

        val alpha = ((densityPercent / 100f) * 185f).toInt().coerceIn(0, 185)
        fillPaint.color = Color.argb(
            alpha,
            Color.red(tintColor),
            Color.green(tintColor),
            Color.blue(tintColor)
        )

        val w = baseLensW * userScale
        val h = baseLensH * userScale

        drawBostonLens(canvas, left.x + offsetX, left.y + offsetY, w, h, tiltDeg)
        drawBostonLens(canvas, right.x + offsetX, right.y + offsetY, w, h, tiltDeg)
    }

    private fun drawBostonLens(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        angleDeg: Float
    ) {
        val hw = w / 2f
        val hh = h / 2f
        val path = Path().apply {
            // 상단은 완만하게, 하단은 보스턴형처럼 둥글게 내려오는 렌즈 윤곽
            moveTo(-hw * 0.88f, -hh * 0.78f)
            quadTo(0f, -hh * 0.96f, hw * 0.88f, -hh * 0.78f)
            cubicTo(hw * 1.06f, -hh * 0.2f, hw * 0.96f, hh * 0.88f, 0f, hh * 0.96f)
            cubicTo(-hw * 0.96f, hh * 0.88f, -hw * 1.06f, -hh * 0.2f, -hw * 0.88f, -hh * 0.78f)
            close()
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, rimPaint)
        canvas.restore()
    }
}
