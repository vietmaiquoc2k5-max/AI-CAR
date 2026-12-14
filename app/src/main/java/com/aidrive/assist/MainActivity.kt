package com.aidrive.assist

import android.Manifest
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.PixelCopy
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView
import android.widget.ImageView
import android.widget.CompoundButton
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.view.transform.CoordinateTransform
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.aidrive.assist.ai.ObjectTracker
import com.aidrive.assist.ai.TrackedDetection
import com.aidrive.assist.ai.Yolo26nDetector
import com.aidrive.assist.ai.MotionAnalyzer
import com.aidrive.assist.ai.ImageMotion
import com.aidrive.assist.ai.LeadVehicleMotionMonitor
import com.aidrive.assist.ai.LeadVehicleMotionState
import com.aidrive.assist.ai.LeadVehicleMotionUpdate
import com.aidrive.assist.ai.VehicleImageSample
import com.aidrive.assist.ai.TrafficDetection
import com.aidrive.assist.ai.TrafficFrameInput
import com.aidrive.assist.ai.TrafficInferenceCoordinator
import com.aidrive.assist.ai.CocoTrafficDemo
import com.aidrive.assist.ai.TrafficModelLoader
import com.aidrive.assist.ai.TrafficModelLoadResult
import com.aidrive.assist.ai.TrafficModelState
import com.aidrive.assist.ai.TrafficModelStatus
import com.aidrive.assist.ai.VtsrImageSignRecognizer
import com.aidrive.assist.ai.VietnamTrafficSignDetector
import com.aidrive.assist.ai.VietnamSignFrame
import com.aidrive.assist.ai.VietnamSignFreshness
import com.aidrive.assist.location.GpsSpeedIssue
import com.aidrive.assist.location.GpsSpeedMonitor
import com.aidrive.assist.location.GpsSpeedReading
import java.util.Locale
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream
import java.io.OutputStreamWriter
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.math.min

private var BG = Color.rgb(9, 14, 23)
private var PANEL = Color.rgb(23, 34, 49)
private val ACCENT = Color.rgb(56, 189, 248)
private val MUTED = Color.rgb(157, 174, 187)
private val SUCCESS = Color.rgb(74, 222, 128)

class MainActivity : ComponentActivity() {
    private lateinit var root: LinearLayout
    private lateinit var videoFrame: FrameLayout
    private lateinit var preview: PreviewView
    private lateinit var overlay: DetectionOverlayView
    private lateinit var status: TextView
    private lateinit var cameraFpsText: TextView
    private lateinit var aiFpsText: TextView
    private lateinit var latencyText: TextView
    private lateinit var stageTimingText: TextView
    private lateinit var objectCountText: TextView
    private lateinit var trackingDebugText: TextView
    private lateinit var motionDebugText: TextView
    private lateinit var modelStatusText: TextView
    private lateinit var signSpeech: com.aidrive.assist.ai.OfflineSignSpeech
    private var signVoiceStatusView: TextView?=null
    private var signTracks=com.aidrive.assist.ai.VietnamSignTracks()
    private var debugRawSigns=false
    @Volatile private var signTargetFps=5
    @Volatile private var signCpuThreads=4
    private var signVariant="fp32"
    private var signBackend="auto"
    @Volatile private var lastVehicleWorkMs=Long.MIN_VALUE
    private lateinit var cameraButton: Button
    private lateinit var aiButton: Button
    private lateinit var soundButton: Button
    private lateinit var boxesButton: Button
    private lateinit var videoConfidenceButton: Button
    private lateinit var videoReplayButton: Button
    private lateinit var motionButton: Button
    private lateinit var trafficAiButton: Button
    private lateinit var trafficModelStatusText: TextView
    private lateinit var trafficMetricsText: TextView
    private lateinit var leadVehicleStatusText: TextView
    private lateinit var leadVehicleDistanceText: TextView
    private lateinit var gpsSpeedText: TextView
    private var hudControls: LinearLayout? = null
    private var hudOptionsPanel: LinearLayout? = null
    private var hudDebugPanel: LinearLayout? = null
    private var hudOptionsVisible = false
    private var hudControlsVisible = true

    // CameraX and LiteRT share a single worker so model calls never overlap and native handles stay thread-confined.
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val signExecutor = Executors.newSingleThreadExecutor()
    private val signInFlight = AtomicBoolean(false)
    private val signCameraSnapshots=com.aidrive.assist.ai.SignYuvSnapshotCache()
    private var videoSignBitmap: android.graphics.Bitmap? = null // copied on cameraExecutor while idle
    @Volatile private var lastSignStartedMs = Long.MIN_VALUE
    private val mainHandler = Handler(Looper.getMainLooper())
    private val framesSinceUpdate = AtomicInteger(0)
    private val aiFramesSinceUpdate = AtomicInteger(0)
    private val videoFramesSinceUpdate = AtomicInteger(0)
    private val trafficAiFramesSinceUpdate = AtomicInteger(0)
    private val videoFrameInFlight = AtomicBoolean(false)
    private val objectTracker = ObjectTracker()
    private val motionAnalyzer = MotionAnalyzer()
    private val leadVehicleMotionMonitor = LeadVehicleMotionMonitor()
    private val trafficInferenceCoordinator = TrafficInferenceCoordinator()
    private val trafficModelLoader = TrafficModelLoader()
    private val exportExecutor = Executors.newSingleThreadExecutor()
    // Detector returns boxes in the original unrotated full ImageProxy buffer coordinate system.
    private val transformFactory = ImageProxyTransformFactory().apply {
        setUsingCropRect(false)
        setUsingRotationDegrees(false)
    }

    @Volatile private var cameraEnabled = false
    @Volatile private var cameraRequested = false
    @Volatile private var aiEnabled = false
    @Volatile private var destroyed = false
    private var soundEnabled = true
    private var activeVideoPlayer: android.media.MediaPlayer? = null
    private var showBoxes = true
    private var cocoTrafficDemoEnabled = false
    @Volatile private var motionDebugEnabled = false
    @Volatile private var leadVehicleAlertsEnabled = true
    private var demoMode = false
    private var videoCompleted = false
    private var resumeCameraAfterPause = false
    @Volatile private var modelReady = false
    @Volatile private var trafficAiEnabled = false
    @Volatile private var trafficModelReady = false
    @Volatile private var vtsrImageModelReady = false
    @Volatile private var trafficModelStatus = TrafficModelStatus(TrafficModelState.LOADING, "Loading traffic models")
    private var modelError: String? = null
    private var debugStaticTestRequested = false
    private var confidenceThreshold = Yolo26nDetector.DEFAULT_CONFIDENCE_THRESHOLD
    private var videoConfidenceThreshold = Yolo26nDetector.DEFAULT_CONFIDENCE_THRESHOLD
    private var debugFrameLogCount = 0
    private var detector: Yolo26nDetector? = null // Accessed on cameraExecutor only.
    private var latestInferenceMs = 0.0
    @Volatile private var latestPreprocessingMs = 0.0
    @Volatile private var latestPostprocessingMs = 0.0
    @Volatile private var latestTrackingMs = 0.0
    @Volatile private var latestTransformMs = 0.0
    @Volatile private var latestAiFps = 0.0
    @Volatile private var latestMotionSummary = "Image motion: unavailable"
    @Volatile private var latestLeadVehicleStatus = "Xe phía trước: chưa nhận diện"
    private val leadVehicleDistanceStatus = "Khoảng cách thật: chưa khả dụng · cần hiệu chuẩn"
    @Volatile private var latestTrafficInferenceMs = 0.0
    @Volatile private var latestTrafficFps = 0.0
    @Volatile private var lastTrafficInferenceWallMs = 0L
    @Volatile private var videoAnalysisActive = false
    @Volatile private var videoSessionId = 0
    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null
    private var boundCamera: Camera? = null
    private var cameraStateObserver: androidx.lifecycle.Observer<androidx.camera.core.CameraState>? = null
    private var demoVideo: VideoView? = null
    private var activeVideoUri: Uri? = null
    private var videoFrameBitmap: android.graphics.Bitmap? = null // Reused; written by PixelCopy, read by cameraExecutor.
    private var lastRequestedVideoPositionMs = -1L
    private var lastAnalyzedVideoPositionMs = -1L
    private var lastVideoAnalysisWallMs = 0L
    private var videoLoopIndex = 0
    private var videoFrameIndex = 0L
    private var lastVideoFps = 0.0
    private val videoLatencySamplesMs = ArrayList<Double>(4096)
    private var videoStartedWallMs = 0L
    private var csvWriter: BufferedWriter? = null // Accessed on cameraExecutor only.
    @Volatile private var lastCsvFile: File? = null
    @Volatile private var pendingCsvExportFile: File? = null
    private var videoWasPlayingBeforePause = false
    private var currentScreen = "home"
    private var imageAnalysisRequestId = 0
    private var vtsrImageRecognizer: VtsrImageSignRecognizer? = null // cameraExecutor only
    private var recognitionMode = "camera"
    private var showAiMetrics = false
    private var darkTheme = true
    private var vehicleRecognitionEnabled = true
    @Volatile private var signExperimentEnabled = false
    private var vietnamSignDetector: com.aidrive.assist.ai.VietnamSignModel? = null // signExecutor only
    private val signGeneration = AtomicInteger(0)
    @Volatile private var signReady = false
    @Volatile private var signStatus = "OFF · internal personal testing"
    private var latestSignCount = 0 // main thread only
    private var latestSignCapturedMs = -1L
    private var latestSignVideoPositionMs: Long? = null
    private var lastObservedSignVideoPositionMs = -1L
    private val signFramesSinceUpdate = AtomicInteger(0)
    private var latestSignMetrics = ""
    private val internalSignAssetsAvailable by lazy {
        applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
            assets.list("").orEmpty().contains(VietnamTrafficSignDetector.MODEL_ASSET)
    }
    private var gpsSpeedMonitor: GpsSpeedMonitor? = null
    private var latestGpsStatus = "Tốc độ GPS: chưa xác định"
    private var gpsLocationPermissionLaunched = false

    private val hudAutoHideRunnable = Runnable { hideHudControls() }

    private val fpsTicker = object : Runnable {
        override fun run() {
            if (!::cameraFpsText.isInitialized) return
            val active = if (demoMode) videoAnalysisActive else cameraEnabled
            val frameCount = if (demoMode) videoFramesSinceUpdate.getAndSet(0) else framesSinceUpdate.getAndSet(0)
            val aiCount = aiFramesSinceUpdate.getAndSet(0)
            cameraFpsText.text = "${if (demoMode) "Video" else "Camera"} FPS  ${if (active) frameCount else 0}"
            aiFpsText.text = "AI FPS  ${if (active && aiEnabled && modelReady) aiCount else 0}"
            latencyText.text = if (active && aiEnabled && modelReady && latestInferenceMs > 0.0) {
                "Inference  ${String.format(Locale.US, "%.1f", latestInferenceMs)} ms"
            } else "Inference  N/A"
            stageTimingText.text = if (active && aiEnabled && latestInferenceMs > 0.0) {
                "P ${latestPreprocessingMs.oneDecimal()} I ${latestInferenceMs.oneDecimal()} " +
                    "D ${latestPostprocessingMs.oneDecimal()} T ${latestTrackingMs.oneDecimal()} " +
                    "R ${(latestTransformMs + overlay.lastDrawMs).oneDecimal()} ms"
            } else "P / I / D / T / R  N/A"
            trackingDebugText.text = "Lost ${objectTracker.lostTrackCount} · ID candidates ${objectTracker.suspectedIdSwitchCount}"
            motionDebugText.text = if (motionDebugEnabled) latestMotionSummary else "MOTION DEBUG OFF"
            val trafficCount = trafficAiFramesSinceUpdate.getAndSet(0)
            val signFps = signFramesSinceUpdate.getAndSet(0)
            trafficMetricsText.text = if (signExperimentEnabled) "Sign FPS $signFps · ${latestSignMetrics.ifEmpty { signStatus }}" else if (trafficAiEnabled && trafficModelReady) {
                "Traffic AI FPS  $trafficCount · ${latestTrafficInferenceMs.oneDecimal()} ms"
            } else "Traffic AI FPS  N/A · latency N/A"
            if (cameraRequested || videoAnalysisActive) mainHandler.postDelayed(this, 1000)
        }
    }

    private val videoFrameTicker = object : Runnable {
        override fun run() {
            if (!videoAnalysisActive || !demoMode || destroyed) return
            if ((!aiEnabled || !modelReady) && (!trafficAiEnabled || !trafficModelReady) && !signExperimentEnabled) {
                mainHandler.postDelayed(this, if(signExperimentEnabled && signReady) 33L else VIDEO_SAMPLE_INTERVAL_MS)
                return
            }
            val video = demoVideo ?: return
            if (video.width <= 0 || video.height <= 0) {
                mainHandler.postDelayed(this, if(signExperimentEnabled && signReady) 33L else VIDEO_SAMPLE_INTERVAL_MS)
                return
            }
            val positionMs = video.currentPosition.toLong()
            if (lastObservedSignVideoPositionMs >= 0 &&
                (positionMs < lastObservedSignVideoPositionMs || positionMs-lastObservedSignVideoPositionMs > SEEK_RESET_THRESHOLD_MS)) {
                invalidateVietnamSigns()
            }
            lastObservedSignVideoPositionMs = positionMs
            latestSignVideoPositionMs?.let { sourcePosition ->
                if (!VietnamSignFreshness.accepts(latestSignCapturedMs, SystemClock.elapsedRealtime(),
                        signGeneration.get(), signGeneration.get(), sourcePosition, positionMs)) {
                    overlay.setSignDetections(emptyList())
                    latestSignCount = 0
                }
            }
            val isRewind = lastRequestedVideoPositionMs >= 0 && positionMs < lastRequestedVideoPositionMs
            val isSeek = lastRequestedVideoPositionMs >= 0 && positionMs - lastRequestedVideoPositionMs > SEEK_RESET_THRESHOLD_MS
            if (isRewind || isSeek) {
                overlay.setDetections(emptyList())
                objectCountText.text = "Đối tượng: 0" + if (signExperimentEnabled) " · Biển báo: $latestSignCount" else ""
                trackingDebugText.text = "Tracking reset · video seek"
            }
            val now=SystemClock.elapsedRealtime()
            val vehicleDue=aiEnabled && modelReady && (lastVehicleWorkMs==Long.MIN_VALUE || now-lastVehicleWorkMs>=200)
            if(!vehicleDue && !signWorkDue(now) && !trafficAiEnabled) {
                mainHandler.postDelayed(this,33)
                return
            }
            if ((isRewind || isSeek || positionMs > lastRequestedVideoPositionMs) && videoFrameInFlight.compareAndSet(false, true)) {
                val session = videoSessionId
                lastRequestedVideoPositionMs = positionMs
                val bitmap = videoFrameBitmap?.takeIf { it.width == video.width && it.height == video.height }
                    ?: android.graphics.Bitmap.createBitmap(video.width, video.height, android.graphics.Bitmap.Config.ARGB_8888).also { videoFrameBitmap = it }
                val copyStartedAtNs = System.nanoTime()
                val requestedSignGeneration = signGeneration.get()
                try {
                    PixelCopy.request(video, bitmap, { copyResult ->
                        if (copyResult != PixelCopy.SUCCESS || !videoAnalysisActive || session != videoSessionId) {
                            if (copyResult != PixelCopy.SUCCESS) Log.w("VideoAI", "PixelCopy failed result=$copyResult")
                            videoFrameInFlight.set(false)
                        } else {
                            runCatching { cameraExecutor.execute { analyzeVideoFrame(session, requestedSignGeneration, positionMs, bitmap, copyStartedAtNs) } }
                                .onFailure { videoFrameInFlight.set(false); Log.e("VideoAI", "Could not enqueue copied video frame", it) }
                        }
                    }, mainHandler)
                } catch (error: Exception) {
                    videoFrameInFlight.set(false)
                    Log.e("VideoAI", "Could not copy displayed video frame", error)
                }
            }
            mainHandler.postDelayed(this, if(signExperimentEnabled && signReady) 33L else VIDEO_SAMPLE_INTERVAL_MS)
        }
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else {
            cameraEnabled = false
            cameraRequested = false
            setStatus("CAMERA ERROR · Permission denied")
        }
    }
    private val gpsLocationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        gpsLocationPermissionLaunched = false
        if (permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true && currentScreen == "camera" && !demoMode) startGpsMonitoring()
        else if (currentScreen == "camera" && !demoMode) publishGpsStatus("Tốc độ GPS: chưa xác định · chưa cấp quyền vị trí")
    }
    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            playDemo(uri)
        } else if (currentScreen == "video") {
            setStatus("Chưa chọn video")
        }
    }
    private val imagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && ::analysisImageView.isInitialized && currentScreen == "image") {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val requestId = ++imageAnalysisRequestId
            analysisImageView.visibility = View.VISIBLE
            analysisImageView.clearResult()
            imageEmptyText.visibility = View.GONE
            signImageStatusText.text = "Đang chuẩn bị model VTSR thử nghiệm…"
            runCatching {
                cameraExecutor.execute { analyzeSignImage(uri, requestId) }
            }.onFailure { error ->
                signImageStatusText.text = "Không thể bắt đầu phân tích ảnh: ${error.message ?: "lỗi không xác định"}"
            }
        }
    }
    private lateinit var analysisImageView: VtsrSignResultView
    private lateinit var imageEmptyText: TextView
    private lateinit var signImageStatusText: TextView
    private var dashboardModelText: TextView? = null
    private val csvExportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) exportTrackingCsv(uri, pendingCsvExportFile)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        signSpeech = com.aidrive.assist.ai.OfflineSignSpeech(this) { message ->
            signVoiceStatusView?.text=message
            if(::signSpeech.isInitialized && signSpeech.enabled) android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
        }
        val speechPrefs=getSharedPreferences("sign_voice",MODE_PRIVATE)
        signSpeech.volume=speechPrefs.getFloat("volume",0.7f)
        signSpeech.rate=speechPrefs.getFloat("rate",1f)
        if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            signTargetFps=intent.getIntExtra("debug_sign_fps",5).takeIf {it in listOf(1,2,3,5)} ?: 5
            signVariant=intent.getStringExtra("debug_sign_variant")?.takeIf {it in listOf("fp32","fp16","onnx")} ?: "fp32"
            signCpuThreads=intent.getIntExtra("debug_sign_threads",4).takeIf {it in listOf(1,2,4)} ?: 4
            signBackend=intent.getStringExtra("debug_sign_backend")?.takeIf {it in listOf("auto","cpu","gpu")} ?: "auto"
        }
        if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            val gate=intent.getFloatExtra("debug_sign_confidence",0.55f).takeIf {it in listOf(0.35f,0.40f,0.45f,0.55f)} ?: 0.55f
            val hits=intent.getIntExtra("debug_sign_hits",2).takeIf {it in 2..3} ?: 2
            val mean=intent.getFloatExtra("debug_sign_mean",0.70f).coerceIn(0f,1f)
            val peak=intent.getFloatExtra("debug_sign_peak",0f).coerceIn(0f,1f)
            signTracks=com.aidrive.assist.ai.VietnamSignTracks(gate,hits,if(hits==2) 200 else 350,mean,peak)
            debugRawSigns=intent.getBooleanExtra("debug_sign_raw",false)
        }
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable) {
            debugStaticTestRequested = intent.getBooleanExtra("debug_static_yolo_test", false)
            if (intent.hasExtra("debug_yolo_confidence")) {
                confidenceThreshold = intent.getFloatExtra("debug_yolo_confidence", Yolo26nDetector.DEFAULT_CONFIDENCE_THRESHOLD).coerceIn(0.05f, 0.95f)
            }
        }
        showDashboard()
        setModelStatus("MODEL LOADING")
        setTrafficModelStatus(TrafficModelStatus(TrafficModelState.LOADING, "Loading traffic models"))
        cameraExecutor.execute {
            val status = when (val result = trafficModelLoader.load(applicationContext)) {
                is TrafficModelLoadResult.Loaded -> {
                    trafficInferenceCoordinator.install(result.detectors.signDetector, result.detectors.lightDetector)
                    trafficModelReady = true
                    TrafficModelStatus(
                        TrafficModelState.LOADED,
                        "Traffic model bundle loaded",
                        result.detectors.signDetector.status.backend,
                    )
                }
                is TrafficModelLoadResult.Unavailable -> {
                    trafficModelReady = false
                    TrafficModelStatus(TrafficModelState.UNAVAILABLE, result.message)
                }
                is TrafficModelLoadResult.Error -> {
                    trafficModelReady = false
                    TrafficModelStatus(TrafficModelState.ERROR, result.message)
                }
            }
            trafficModelStatus = status
            mainHandler.post {
                setTrafficModelStatus(status)
                refreshTrafficAiButton()
            }
        }
        cameraExecutor.execute {
            try {
                val loaded = if(debuggable && intent.getStringExtra("debug_yolo_backend")=="CPU")
                    Yolo26nDetector.createForDebug(applicationContext,"CPU") else Yolo26nDetector.create(applicationContext)
                if (destroyed) loaded.close() else {
                    detector = loaded
                    modelReady = true
                    Log.i("YOLO", "MODEL_LOADED asset=${Yolo26nDetector.MODEL_ASSET} backend=${loaded.accelerator} cameraThreshold=$confidenceThreshold")
                    if (debugStaticTestRequested) runStaticInferenceCheck(loaded)
                    mainHandler.post {
                        setModelStatus("MODEL LOADED · ${loaded.accelerator}")
                        refreshAiButton()
                        dashboardModelText?.text = "Mô hình phương tiện đã sẵn sàng"
                    }
                }
            } catch (error: Exception) {
                modelError = error.message ?: error.javaClass.simpleName
                Log.e("YOLO", "Model initialization failed", error)
                mainHandler.post {
                    setModelStatus("MODEL ERROR")
                    refreshAiButton()
                    dashboardModelText?.text = "Mô hình phương tiện chưa khả dụng"
                }
            }
        }
        if (debuggable && internalSignAssetsAvailable && intent.getBooleanExtra("debug_vietnam_signs", false)) {
            setVietnamSignsEnabled(true)
            cameraExecutor.execute {
                mainHandler.post {
                    if (destroyed) return@post
                    vehicleRecognitionEnabled = intent.getBooleanExtra("debug_signs_with_vehicles", true)
                    signSpeech.setEnabled(intent.getBooleanExtra("debug_sign_voice",false))
                    startSignDebugActions()
                    val videoName = intent.getStringExtra("debug_signs_video")
                    if (videoName == "phase643.mp4") {
                        recognitionMode = "video"
                        aiEnabled = vehicleRecognitionEnabled && modelReady
                        showRecognition()
                        playDemo(Uri.fromFile(File(getExternalFilesDir(null), videoName)))
                    } else if (intent.getBooleanExtra("debug_signs_camera", false)) openCameraScreen()
                }
            }
        }
        if(debuggable && intent.getBooleanExtra("debug_sign_settings",false)) showSettings()
    }

    private fun showDashboard() {
        stopGpsMonitoring()
        currentScreen = "home"
        mainHandler.removeCallbacks(hudAutoHideRunnable)
        imageAnalysisRequestId++
        if (::analysisImageView.isInitialized) analysisImageView.clearResult()
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (cameraRequested) stopCamera()
        if (demoMode) leaveVideoMode()
        setSystemBarsHidden(false)
        hudControls = null
        hudOptionsPanel = null
        hudDebugPanel = null

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(16))
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_camera)
            setImageTintList(android.content.res.ColorStateList.valueOf(ACCENT))
            contentDescription = "Biểu trưng AI Drive Assist"
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)))
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        brand.addView(label("AI DRIVE ASSIST", 20, Color.WHITE, true))
        brand.addView(label("TRỢ LÝ LÁI XE · BẢN THỬ NGHIỆM", 10, MUTED, true))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(header)
        content.addView(gap(18))

        val statusCard = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            setCardBackgroundColor(PANEL)
            strokeWidth = dp(1)
            setStrokeColor(android.content.res.ColorStateList.valueOf(Color.rgb(37, 52, 70)))
            setContentPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val statusContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusContent.addView(label("TRẠNG THÁI HỆ THỐNG AI", 11, MUTED, true))
        dashboardModelText = label(if (modelReady) "Mô hình phương tiện đã sẵn sàng" else "Đang khởi tạo mô hình phương tiện", 15, Color.WHITE, true)
        statusContent.addView(dashboardModelText)
        statusContent.addView(label("Bản thử nghiệm · Không sử dụng khi lái xe", 12, Color.rgb(251, 191, 36)))
        statusCard.addView(statusContent)
        content.addView(statusCard, LinearLayout.LayoutParams(-1, -2))
        content.addView(gap(18))
        content.addView(label("BẮT ĐẦU", 12, MUTED, true))
        content.addView(gap(8))
        content.addView(homeCard(R.drawable.ic_camera, "Camera trực tiếp", "Theo dõi phương tiện · thông báo xe trước thử nghiệm") { openCameraScreen() })
        content.addView(gap(10))
        content.addView(homeCard(R.drawable.ic_video, "Phân tích video", "Chọn video MP4 trên thiết bị") { openVideoScreen() })
        content.addView(gap(10))
        content.addView(homeCard(R.drawable.ic_sign, "Kiểm tra biển báo", "Phân tích ảnh thử nghiệm · VTSR 56 lớp") { showImageCheck() })
        content.addView(gap(18))
        val note = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            setCardBackgroundColor(Color.rgb(39, 34, 24))
            setContentPadding(dp(14), dp(10), dp(14), dp(10))
        }
        note.addView(label("Đây là ứng dụng thử nghiệm. Không đưa ra chỉ dẫn giao thông hoặc cảnh báo va chạm.", 12, Color.rgb(255, 213, 128)))
        content.addView(note, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottomNavigation("home"), LinearLayout.LayoutParams(-1, dp(76)))
        setContentViewWithInsets(root, 0, 0, 0, 0)
    }

    private fun showRecognition() {
        currentScreen = if (recognitionMode == "video") "video" else "camera"
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        setSystemBarsHidden(true)
        mainHandler.removeCallbacks(hudAutoHideRunnable)
        hudOptionsVisible = false
        hudControlsVisible = true

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        videoFrame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        overlay = DetectionOverlayView(this)
        videoFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        videoFrame.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        val statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = pillBackground()
        }
        status = label("THỬ NGHIỆM · Camera đang dừng", 12, Color.WHITE, true)
        statusPanel.addView(status)
        gpsSpeedText = label(latestGpsStatus, 12, Color.WHITE, true).apply { maxLines = 2 }
        statusPanel.addView(gpsSpeedText)
        if (recognitionMode == "camera") {
            leadVehicleStatusText = label(latestLeadVehicleStatus, 12, Color.WHITE, true).apply { maxLines = 2 }
            leadVehicleDistanceText = label("Khoảng cách: Chưa xác định", 11, MUTED).apply { maxLines = 1 }
            statusPanel.addView(leadVehicleStatusText)
            statusPanel.addView(leadVehicleDistanceText)
        }
        videoFrame.addView(statusPanel, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(12), dp(12), dp(12), 0)
        })

        objectCountText = label("Đối tượng: 0", 12, Color.WHITE, true).apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = pillBackground()
        }
        videoFrame.addView(objectCountText, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(12), dp(12), 0)
        })

        cameraFpsText = label("Camera FPS  N/A", 12, Color.WHITE)
        aiFpsText = label("AI FPS  N/A", 12, Color.WHITE)
        latencyText = label("Inference  N/A", 12, Color.WHITE)
        stageTimingText = label("P / I / D / T / R  N/A", 11, MUTED)
        modelStatusText = label(if (modelReady) "Mô hình đã tải" else "Mô hình chưa sẵn sàng", 12, MUTED)
        trafficModelStatusText = label(trafficModelStatus.message, 12, MUTED)
        trafficMetricsText = label("", 11, MUTED)
        trackingDebugText = label("", 11, MUTED)
        motionDebugText = label(latestMotionSummary, 11, MUTED)
        hudDebugPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = pillBackground()
            visibility = View.GONE
            addView(cameraFpsText)
            addView(aiFpsText)
            addView(latencyText)
            addView(stageTimingText)
            addView(trafficMetricsText)
        }
        videoFrame.addView(hudDebugPanel, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(56), dp(12), 0)
        })

        val optionsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = pillBackground()
            visibility = View.GONE
        }
        aiButton = MaterialButton(this).apply {
            text = if (aiEnabled) "AI bật" else "AI tắt"
            isEnabled = modelReady
            setOnClickListener { toggleAi(); refreshAiButton(); scheduleHudAutoHide() }
        }
        optionsPanel.addView(aiButton, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(5) })
        val debugButton = hudButton("DBG", "Bật hoặc tắt số liệu gỡ lỗi") {
            val enabled = hudDebugPanel?.visibility != View.VISIBLE
            hudDebugPanel?.visibility = if (enabled) View.VISIBLE else View.GONE
            scheduleHudAutoHide()
        }
        optionsPanel.addView(debugButton, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(5) })
        if (recognitionMode == "video") {
            optionsPanel.addView(hudButton("MP4", "Chọn video MP4") {
                videoPicker.launch(arrayOf("video/mp4"))
                scheduleHudAutoHide()
            }, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(5) })
            videoReplayButton = hudButton("Phát lại", "Phát lại video đã chọn", ::replaySelectedVideo)
            videoReplayButton.isEnabled = activeVideoUri != null
            optionsPanel.addView(videoReplayButton, LinearLayout.LayoutParams(-2, dp(42)).apply { marginEnd = dp(5) })
        }
        optionsPanel.addView(hudButton("Thông tin", "Mở thông tin nâng cao") { showAdvanced() }, LinearLayout.LayoutParams(-2, dp(42)))
        hudOptionsPanel = optionsPanel
        videoFrame.addView(optionsPanel, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(dp(12), 0, dp(12), dp(72))
        })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(4), dp(5), dp(4))
            background = pillBackground()
        }
        cameraButton = hudButton(
            if (cameraRequested || demoMode) "■" else "▶",
            if (recognitionMode == "camera") "Dừng camera" else "Dừng phân tích video",
        ) {
            if (recognitionMode == "camera") {
                toggleCamera()
            } else {
                demoVideo?.pause()
                stopVideoAnalysis()
                setStatus("VIDEO PAUSED")
            }
            scheduleHudAutoHide()
        }
        controls.addView(cameraButton, LinearLayout.LayoutParams(dp(72), dp(44)).apply { marginEnd = dp(5) })
        soundButton = hudButton("♫", "Bật hoặc tắt âm thanh") {
            soundEnabled = !soundEnabled
            activeVideoPlayer?.setVolume(if (soundEnabled) 1f else 0f, if (soundEnabled) 1f else 0f)
            soundButton.contentDescription = if (soundEnabled) "Tắt âm thanh" else "Bật âm thanh"
            setStatus(if (soundEnabled) "SOUND ON" else "SOUND OFF")
            scheduleHudAutoHide()
        }
        controls.addView(soundButton, LinearLayout.LayoutParams(dp(54), dp(44)).apply { marginEnd = dp(5) })
        val settingsButton = hudButton("⚙", "Mở cài đặt HUD") {
            hudOptionsVisible = !hudOptionsVisible
            hudOptionsPanel?.visibility = if (hudOptionsVisible) View.VISIBLE else View.GONE
            scheduleHudAutoHide()
        }
        controls.addView(settingsButton, LinearLayout.LayoutParams(dp(54), dp(44)))
        hudControls = controls
        videoFrame.addView(controls, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(12), 0, dp(12), dp(14))
        })
        videoFrame.isClickable = true
        videoFrame.setOnClickListener { toggleHudControls() }
        root.addView(videoFrame, LinearLayout.LayoutParams(-1, -1))
        setContentViewWithInsets(root, 0, 0, 0, 0)
        refreshAiButton()
        scheduleHudAutoHide()
        if (recognitionMode == "video" && activeVideoUri == null) setStatus("Chọn video MP4 để bắt đầu")
    }

    private fun hudButton(text: String, description: String, onClick: () -> Unit): MaterialButton = MaterialButton(this).apply {
        this.text = text
        contentDescription = description
        setTextColor(Color.WHITE)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        insetTop = 0
        insetBottom = 0
        setPadding(dp(7), 0, dp(7), 0)
        textSize = 12f
        setOnClickListener { onClick() }
    }

    private fun toggleHudControls() {
        if (hudControlsVisible) hideHudControls() else showHudControls()
    }

    private fun showHudControls() {
        hudControlsVisible = true
        hudControls?.visibility = View.VISIBLE
        hudOptionsPanel?.visibility = if (hudOptionsVisible) View.VISIBLE else View.GONE
        scheduleHudAutoHide()
    }

    private fun hideHudControls() {
        hudControlsVisible = false
        hudControls?.visibility = View.GONE
        hudOptionsPanel?.visibility = View.GONE
    }

    private fun scheduleHudAutoHide() {
        mainHandler.removeCallbacks(hudAutoHideRunnable)
        hudControlsVisible = true
        hudControls?.visibility = View.VISIBLE
        hudOptionsPanel?.visibility = if (hudOptionsVisible) View.VISIBLE else View.GONE
        mainHandler.postDelayed(hudAutoHideRunnable, HUD_CONTROLS_TIMEOUT_MS)
    }

    private fun setSystemBarsHidden(hidden: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun openCameraScreen() {
        if (demoMode) leaveVideoMode()
        recognitionMode = "camera"
        aiEnabled = vehicleRecognitionEnabled && modelReady
        showRecognition()
        toggleCamera()
    }

    private fun openVideoScreen() {
        stopGpsMonitoring()
        if (cameraRequested) stopCamera()
        if (demoMode) leaveVideoMode()
        activeVideoUri = null
        recognitionMode = "video"
        showRecognition()
        publishGpsStatus(VIDEO_GPS_STATUS)
        videoPicker.launch(arrayOf("video/mp4"))
    }

    private fun showImageCheck() {
        stopGpsMonitoring()
        currentScreen = "image"
        imageAnalysisRequestId++
        if (::analysisImageView.isInitialized) analysisImageView.clearResult()
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (cameraRequested) stopCamera()
        if (demoMode) leaveVideoMode()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        val toolbar = screenHeader("Kiểm tra biển báo") { showDashboard() }
        root.addView(toolbar)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(16)) }
        val imageCard = MaterialCardView(this).apply { radius = dp(18).toFloat(); setCardBackgroundColor(PANEL) }
        val imageContent = FrameLayout(this)
        imageEmptyText = label("Chọn ảnh để xem trước", 15, MUTED).apply { gravity = Gravity.CENTER }
        analysisImageView = VtsrSignResultView(this).apply { visibility = View.GONE; contentDescription = "Ảnh và kết quả nhận diện biển báo từ model VTSR" }
        imageContent.addView(imageEmptyText, FrameLayout.LayoutParams(-1, -1))
        imageContent.addView(analysisImageView, FrameLayout.LayoutParams(-1, -1))
        imageCard.addView(imageContent, FrameLayout.LayoutParams(-1, -1))
        imageCard.minimumHeight = dp(230)
        body.addView(imageCard, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(gap(8))
        signImageStatusText = label(
            if (vtsrImageModelReady) "Model VTSR đã tải · CPU · 56 lớp" else "Model VTSR thử nghiệm đã đóng gói; sẽ tải khi chọn ảnh.",
            14,
            MUTED,
        ).apply { maxLines = 12 }
        val resultScroll = ScrollView(this).apply { isFillViewport = false; clipToPadding = true }
        resultScroll.addView(signImageStatusText)
        body.addView(resultScroll, LinearLayout.LayoutParams(-1, dp(104)))
        body.addView(gap(6))
        body.addView(label("VTSR là model thử nghiệm 56 lớp; không có biển STOP và không đọc riêng các mức 40/50/60/80. Không dùng kết quả để chỉ dẫn giao thông.", 12, Color.rgb(251, 191, 36)).apply { maxLines = 3 })
        body.addView(gap(8))
        body.addView(MaterialButton(this).apply { text = "Chọn ảnh"; minHeight = dp(48); setOnClickListener { imagePicker.launch(arrayOf("image/*")) } })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentViewWithInsets(root, 0, 0, 0, 0)
    }

    private fun analyzeSignImage(uri: Uri, requestId: Int) {
        var bitmap: Bitmap? = null
        try {
            val decodedBitmap = decodePickedImage(uri)
            bitmap = decodedBitmap
            val recognizer = vtsrImageRecognizer ?: VtsrImageSignRecognizer(applicationContext).also {
                it.load()
                vtsrImageRecognizer = it
                vtsrImageModelReady = true
                Log.i("VTSR_IMAGE", "Experimental image model loaded; backend=CPU; classes=56")
            }
            val result = recognizer.recognize(decodedBitmap)
            mainHandler.post {
                if (!destroyed && currentScreen == "image" && requestId == imageAnalysisRequestId && ::analysisImageView.isInitialized) {
                    analysisImageView.setResult(decodedBitmap, result.detections)
                    val details = if (result.detections.isEmpty()) {
                        "Không tìm thấy biển báo trên ngưỡng confidence 0,25."
                    } else {
                        result.detections.joinToString("\n") { detection ->
                            "${detection.classCode} — ${detection.label} · ${String.format(Locale.forLanguageTag("vi-VN"), "%.1f", detection.confidence * 100f)}%"
                        }
                    }
                    signImageStatusText.text = "${result.detections.size} kết quả từ model VTSR thử nghiệm\n$details"
                } else {
                    decodedBitmap.recycle()
                }
            }
            bitmap = null // The result view owns the bitmap if the page is still visible.
        } catch (error: Exception) {
            bitmap?.recycle()
            Log.e("VTSR_IMAGE", "Image recognition failed", error)
            mainHandler.post {
                if (!destroyed && currentScreen == "image" && requestId == imageAnalysisRequestId && ::signImageStatusText.isInitialized) {
                    signImageStatusText.text = "Model biển báo chưa khả dụng: ${error.message ?: error.javaClass.simpleName}"
                }
            }
        }
    }

    private fun decodePickedImage(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Không đọc được kích thước ảnh" }

        var sampleSize = 1
        val largestDimension = maxOf(bounds.outWidth, bounds.outHeight)
        while (largestDimension / sampleSize > MAX_SIGN_IMAGE_DIMENSION) sampleSize *= 2
        val decoded = contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } ?: error("Không giải mã được ảnh đã chọn")

        val orientation = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val exifOrientation = ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED,
                )
                when (exifOrientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0 to true
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180 to false
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180 to true
                    ExifInterface.ORIENTATION_TRANSPOSE -> 90 to true
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90 to false
                    ExifInterface.ORIENTATION_TRANSVERSE -> 270 to true
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270 to false
                    else -> 0 to false
                }
            }
        }.getOrNull() ?: (0 to false)
        if (orientation.first == 0 && !orientation.second) return decoded

        val transform = Matrix().apply {
            if (orientation.second) postScale(-1f, 1f)
            if (orientation.first != 0) postRotate(orientation.first.toFloat())
        }
        val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true)
        if (upright !== decoded) decoded.recycle()
        return upright
    }

    private fun showHistory() {
        stopGpsMonitoring()
        currentScreen = "history"
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (cameraRequested) stopCamera()
        if (demoMode) leaveVideoMode()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        root.addView(screenHeader("Lịch sử phân tích") { showDashboard() })
        val empty = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(28), dp(24), dp(28), dp(24)) }
        empty.addView(label("Chưa có phiên phân tích đã lưu", 18, Color.WHITE, true).apply { gravity = Gravity.CENTER })
        empty.addView(label("Các lần phân tích chưa được lưu vào lịch sử trên thiết bị.", 14, MUTED).apply { gravity = Gravity.CENTER })
        root.addView(empty, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottomNavigation("history"), LinearLayout.LayoutParams(-1, dp(76)))
        setContentViewWithInsets(root, 0, 0, 0, 0)
    }

    private fun showSettings() {
        stopGpsMonitoring()
        currentScreen = "settings"
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (cameraRequested) stopCamera()
        if (demoMode) leaveVideoMode()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        root.addView(screenHeader("Cài đặt") { showDashboard() })
        val scroll = ScrollView(this).apply { clipToPadding = false }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(20)) }
        body.addView(label("TÍNH NĂNG", 12, MUTED, true)); body.addView(gap(8))
        body.addView(preferenceSwitch("Nhận diện phương tiện", "Cho phép chạy YOLO26n trong phiên camera", vehicleRecognitionEnabled) { enabled ->
            vehicleRecognitionEnabled = enabled
        })
        body.addView(preferenceSwitch(
            "Thông báo xe trước có dấu hiệu di chuyển",
            "Thử nghiệm từ chuyển động hình ảnh; rung lắc hoặc camera dịch chuyển có thể ảnh hưởng",
            leadVehicleAlertsEnabled,
        ) { enabled ->
            leadVehicleAlertsEnabled = enabled
            if (!enabled) leadVehicleMotionMonitor.reset()
            latestLeadVehicleStatus = if (enabled) "Xe phía trước: chưa nhận diện" else "Theo dõi xe phía trước đang tắt"
        })
        body.addView(label("Khoảng cách thật tới xe trước chưa khả dụng; cần hiệu chuẩn camera hoặc cảm biến chiều sâu.", 12, Color.rgb(251, 191, 36)).apply { maxLines = 3 })
        body.addView(preferenceSwitch("Nhận diện biển báo trực tiếp", if (internalSignAssetsAvailable) "Thử nghiệm nội bộ · 82 lớp · $signStatus" else "Cần bản debug nội bộ có model riêng", signExperimentEnabled, internalSignAssetsAvailable, ::setVietnamSignsEnabled))
        body.addView(preferenceSwitch("Đọc tên biển báo tiếng Việt", "Chỉ đọc biển đã xác nhận · giọng trên thiết bị", signSpeech.enabled, internalSignAssetsAvailable) { enabled ->
            signSpeech.setEnabled(enabled)
        })
        signVoiceStatusView=label(signSpeech.status,12,MUTED).also {body.addView(it)}
        val voiceVolume=label("Âm lượng giọng đọc: ${(signSpeech.volume*100).roundToInt()}%",13,MUTED)
        body.addView(voiceVolume)
        body.addView(android.widget.SeekBar(this).apply {
            max=100;progress=(signSpeech.volume*100).roundToInt()
            setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:android.widget.SeekBar?, value:Int, fromUser:Boolean) {
                    if(fromUser){signSpeech.volume=value/100f;getSharedPreferences("sign_voice",MODE_PRIVATE).edit().putFloat("volume",signSpeech.volume).apply();voiceVolume.text="Âm lượng giọng đọc: $value%"}
                }
                override fun onStartTrackingTouch(bar:android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(bar:android.widget.SeekBar?) {}
            })
        })
        val voiceRate=label("Tốc độ đọc: ${signSpeech.rate}×",13,MUTED)
        body.addView(voiceRate)
        body.addView(android.widget.SeekBar(this).apply {
            max=100;progress=((signSpeech.rate-0.5f)*100).roundToInt()
            setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:android.widget.SeekBar?, value:Int, fromUser:Boolean) {
                    if(fromUser){signSpeech.rate=0.5f+value/100f;getSharedPreferences("sign_voice",MODE_PRIVATE).edit().putFloat("rate",signSpeech.rate).apply();voiceRate.text="Tốc độ đọc: ${signSpeech.rate}×"}
                }
                override fun onStartTrackingTouch(bar:android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(bar:android.widget.SeekBar?) {}
            })
        })
        body.addView(MaterialButton(this).apply {
            text="Cài đặt giọng nói Android"
            setOnClickListener {runCatching {startActivity(Intent("com.android.settings.TTS_SETTINGS"))}
                .onFailure {android.widget.Toast.makeText(this@MainActivity,"Mở cài đặt Android để cài giọng tiếng Việt trên thiết bị",android.widget.Toast.LENGTH_LONG).show()}}
        })
        body.addView(MaterialButton(this).apply {
            text="Tần suất biển báo: $signTargetFps FPS"
            setOnClickListener {
                val values=listOf(1,2,3,5);signTargetFps=values[(values.indexOf(signTargetFps)+1)%values.size]
                invalidateVietnamSigns();text="Tần suất biển báo: $signTargetFps FPS"
            }
        })
        body.addView(preferenceSwitch("Âm thanh video", "Giọng đọc biển báo có công tắc riêng ở trên", soundEnabled) { soundEnabled = it })
        body.addView(gap(14)); body.addView(label("MÔ HÌNH TRÊN THIẾT BỊ", 12, MUTED, true))
        body.addView(label("YOLO26n · ${if (modelReady) "Đã tải" else "Chưa sẵn sàng"}", 15, Color.WHITE, true))
        body.addView(label("Backend: ${if (modelReady) detector?.accelerator ?: "LiteRT" else "Chưa xác định"}", 13, MUTED))
        body.addView(label("Mô hình biển báo 82 lớp: $signStatus", 13, MUTED))
        body.addView(label("VTSR kiểm tra ảnh: ${if (vtsrImageModelReady) "Đã tải · CPU · 56 lớp" else "Đã đóng gói · tải theo yêu cầu · CPU"}", 13, MUTED))
        body.addView(label("Phiên bản ứng dụng 1.2 · Bản thử nghiệm", 13, MUTED))
        body.addView(gap(12))
        body.addView(MaterialButton(this).apply { text = "Thông tin nâng cao"; setOnClickListener { showAdvanced() } })
        body.addView(MaterialButton(this).apply { text = "Xuất dữ liệu theo dõi CSV"; setOnClickListener { pendingCsvExportFile = lastCsvFile; csvExportPicker.launch("ai_drive_assist_tracking.csv") } })
        body.addView(label("Không phát chỉ dẫn giao thông từ mô hình thử nghiệm.", 12, MUTED))
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottomNavigation("settings"), LinearLayout.LayoutParams(-1, dp(76)))
        setContentViewWithInsets(root, 0, 0, 0, 0)
    }

    private fun showAdvanced() {
        stopGpsMonitoring()
        currentScreen = "advanced"
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setSystemBarsHidden(false)
        if (cameraRequested) stopCamera()
        if (demoMode) stopVideoAnalysis()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        root.addView(screenHeader("Thông tin nâng cao") { showSettings() })
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(20)) }
        body.addView(label("THÔNG SỐ PHIÊN GẦN NHẤT", 12, MUTED, true))
        body.addView(label("FPS camera: ${if (cameraEnabled) framesSinceUpdate.get() else "Chưa chạy"}", 14, Color.WHITE))
        body.addView(label("FPS AI: ${latestAiFps.oneDecimal()}", 14, Color.WHITE))
        body.addView(label("Độ trễ inference: ${if (latestInferenceMs > 0) "${latestInferenceMs.oneDecimal()} ms" else "Chưa có dữ liệu"}", 14, Color.WHITE))
        body.addView(label("Backend: ${if (modelReady) detector?.accelerator ?: "LiteRT" else "Chưa sẵn sàng"}", 14, Color.WHITE))
        body.addView(label("YOLO26n: ${if (modelReady) "Đã tải" else "Chưa tải"}", 14, Color.WHITE))
        body.addView(gap(12))
        body.addView(MaterialButton(this).apply {
            text = "Ngưỡng video: ${String.format(Locale.US, "%.2f", videoConfidenceThreshold)}"
            setOnClickListener {
                videoConfidenceThreshold = when {
                    videoConfidenceThreshold < 0.40f -> 0.50f
                    videoConfidenceThreshold < 0.60f -> 0.65f
                    else -> 0.35f
                }
                text = "Ngưỡng video: ${String.format(Locale.US, "%.2f", videoConfidenceThreshold)}"
            }
        })
        body.addView(preferenceSwitch("Phân tích chuyển động thử nghiệm", "Chỉ số pixel, không phải vận tốc xe", motionDebugEnabled) { enabled ->
            motionDebugEnabled = enabled
            if (!enabled) { motionAnalyzer.reset(); latestMotionSummary = "Chưa có dữ liệu chuyển động" }
        })
        body.addView(label("Không dùng các thông số này để đưa ra quyết định khi lái xe.", 12, MUTED))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentViewWithInsets(root, 0, 0, 0, 0)
    }

    private fun bottomNavigation(selected: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setBackgroundColor(PANEL)
        fun item(title: String, icon: Int, key: String, click: () -> Unit) {
            val color = if (selected == key) ACCENT else MUTED
            val column = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                background = android.util.TypedValue().let { value ->
                    theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
                    getDrawable(value.resourceId)
                }
                setOnClickListener { click() }
            }
            val image = ImageView(this@MainActivity).apply {
                setImageResource(icon)
                setImageTintList(android.content.res.ColorStateList.valueOf(color))
                contentDescription = title
            }
            column.addView(image, LinearLayout.LayoutParams(dp(22), dp(22)))
            column.addView(label(title, 11, color, selected == key).apply { gravity = Gravity.CENTER })
            addView(column, LinearLayout.LayoutParams(0, -1, 1f))
        }
        item("Trang chủ", R.drawable.ic_home, "home") { showDashboard() }
        item("Lịch sử", R.drawable.ic_history, "history") { showHistory() }
        item("Cài đặt", R.drawable.ic_settings, "settings") { showSettings() }
    }

    private fun screenHeader(title: String, onBack: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), dp(4), dp(18), dp(4)); setBackgroundColor(BG)
        addView(MaterialButton(this@MainActivity).apply { text = "Quay lại"; setOnClickListener { onBack() } }, LinearLayout.LayoutParams(-2, dp(48)))
        addView(label(title, 20, Color.WHITE, true), LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(12) })
    }

    private fun homeCard(icon: Int, title: String, subtitle: String, onClick: () -> Unit) = MaterialCardView(this).apply {
        radius = dp(18).toFloat(); setCardBackgroundColor(PANEL); strokeWidth = dp(1); setStrokeColor(android.content.res.ColorStateList.valueOf(Color.rgb(37, 52, 70)))
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val iconView = ImageView(this@MainActivity).apply { setImageResource(icon); setImageTintList(android.content.res.ColorStateList.valueOf(ACCENT)); contentDescription = null }
        row.addView(iconView, LinearLayout.LayoutParams(dp(28), dp(28)))
        val copy = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        copy.addView(label(title, 16, Color.WHITE, true)); copy.addView(label(subtitle, 12, MUTED))
        row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        addView(row, FrameLayout.LayoutParams(-1, dp(76)))
    }

    private fun preferenceSwitch(title: String, subtitle: String, checked: Boolean, available: Boolean = true, onChange: (Boolean) -> Unit) =
        MaterialCardView(this).apply {
            radius = dp(16).toFloat(); setCardBackgroundColor(PANEL); strokeWidth = dp(1); setStrokeColor(android.content.res.ColorStateList.valueOf(Color.rgb(37, 52, 70)))
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(12), dp(8)) }
            val copy = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(label(title, 15, Color.WHITE, true)); copy.addView(label(if (available) subtitle else "$subtitle · Chưa khả dụng", 12, MUTED))
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val toggle = MaterialSwitch(this@MainActivity).apply {
                isChecked = checked; isEnabled = available; contentDescription = title
                setOnCheckedChangeListener { _: CompoundButton, value -> onChange(value) }
            }
            row.addView(toggle)
            addView(row, FrameLayout.LayoutParams(-1, dp(76)))
        }

    private fun pillBackground() = android.graphics.drawable.GradientDrawable().apply {
        setColor(0xCC090E17.toInt()); cornerRadius = dp(18).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun trafficModelSummary(): String = when (trafficModelStatus.state) {
        TrafficModelState.LOADING -> "Đang tải"
        TrafficModelState.LOADED -> "Đã tải mô hình thử nghiệm"
        TrafficModelState.UNAVAILABLE -> "Chưa có mô hình biển báo khả dụng"
        TrafficModelState.ERROR -> "Không tải được mô hình biển báo"
    }

    private fun toggleCamera() {
        if (cameraRequested) {
            stopCamera()
        } else {
            if (demoMode) leaveVideoMode()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        if (cameraRequested || destroyed) return
        if (::preview.isInitialized) preview.visibility = View.VISIBLE
        if (demoMode) leaveVideoMode()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            setStatus("CAMERA ERROR · Permission denied")
            cameraPermission.launch(Manifest.permission.CAMERA)
            return
        }
        ensureGpsMonitoring()
        cameraRequested = true
        cameraEnabled = false
        if (::cameraButton.isInitialized) {
            cameraButton.text = "■"
            cameraButton.contentDescription = "Dừng camera"
        }
        setStatus("CAMERA CONNECTING")
        cameraButton.isEnabled = false
        ProcessCameraProvider.getInstance(this).also { future ->
            future.addListener({
                try {
                    if (isFinishing || isDestroyed || !cameraRequested || !::preview.isInitialized) return@addListener
                    val provider = future.get()
                    cameraProvider = provider
                    // Wait until PreviewView has a real viewport; group binding gives Preview and Analysis identical crop.
                    preview.post { bindCamera(provider) }
                } catch (error: Exception) {
                    Log.e("CameraX", "Failed to acquire ProcessCameraProvider", error)
                    failCamera("Provider unavailable")
                }
            }, ContextCompat.getMainExecutor(this))
        }
    }

    private fun bindCamera(provider: ProcessCameraProvider) {
        if (!cameraRequested || isFinishing || isDestroyed) return
        try {
            val viewport = preview.viewPort
            if (viewport == null) {
                preview.postDelayed({ bindCamera(provider) }, 32)
                return
            }
            listOfNotNull(previewUseCase, analysisUseCase).takeIf { it.isNotEmpty() }
                ?.let { provider.unbind(*it.toTypedArray()) }

            val previewCase = Preview.Builder().setTargetRotation(preview.display.rotation).build().also {
                it.setSurfaceProvider(preview.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setTargetRotation(preview.display.rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(cameraExecutor) { image -> analyzeFrame(image) }
            val group = UseCaseGroup.Builder()
                .setViewPort(viewport)
                .addUseCase(previewCase)
                .addUseCase(analysis)
                .build()
            previewUseCase = previewCase
            analysisUseCase = analysis
            val camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group)
            boundCamera = camera
            val observer = androidx.lifecycle.Observer<androidx.camera.core.CameraState> { state ->
                if (!cameraRequested) return@Observer
                if (state.error != null) {
                    failCamera("Open failed (${state.error?.code ?: "unknown"})")
                    return@Observer
                }
                when (state.type) {
                    androidx.camera.core.CameraState.Type.OPEN -> {
                        cameraEnabled = true
                        framesSinceUpdate.set(0)
                        aiFramesSinceUpdate.set(0)
                        setStatus("CAMERA ON")
                        cameraButton.text = "Dừng camera"
                        cameraButton.isEnabled = true
                        mainHandler.removeCallbacks(fpsTicker)
                        mainHandler.post(fpsTicker)
                        Log.i("CameraX", "Back camera opened; preview=${preview.width}x${preview.height}")
                    }
                    else -> {
                        cameraEnabled = false
                        setStatus("CAMERA CONNECTING")
                    }
                }
            }
            cameraStateObserver = observer
            camera.cameraInfo.cameraState.observe(this, observer)
        } catch (error: Exception) {
            Log.e("CameraX", "Failed to bind back camera", error)
            failCamera("Bind failed")
        }
    }

    private fun analyzeFrame(image: androidx.camera.core.ImageProxy) {
        val signSession = signGeneration.get()
        val signCapturedMs = SystemClock.elapsedRealtime()
        try {
            framesSinceUpdate.incrementAndGet()
            if (!cameraEnabled || destroyed) return
            val vehicleDue=aiEnabled && modelReady && (lastVehicleWorkMs==Long.MIN_VALUE || signCapturedMs-lastVehicleWorkMs>=200)
            val signDue=signWorkDue(signCapturedMs)
            if(!vehicleDue && !signDue && !trafficAiEnabled) return
            if(vehicleDue) lastVehicleWorkMs=signCapturedMs
            val logFrame = aiEnabled && modelReady && applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && ++debugFrameLogCount % 10 == 0
            val sourceTransform = transformFactory.getOutputTransform(image)
            val frameTimestampNs = image.imageInfo.timestamp
            if(signDue) submitCameraSigns(image,signCapturedMs,signSession,frameTimestampNs,sourceTransform)
            if(!vehicleDue && !trafficAiEnabled) return
            // Keep full 80-class diagnostics off the hot path; they are available on static debug checks.
            val result = if (vehicleDue && aiEnabled && modelReady) detector?.detect(image, confidenceThreshold, collectDiagnostics = false) else null
            if (!cameraRequested || !cameraEnabled || destroyed) return
            val timestampMs = image.imageInfo.timestamp / 1_000_000L
            val tracked = if (result != null) {
                latestPreprocessingMs = result.preprocessingMs
                latestInferenceMs = result.inferenceMs
                latestPostprocessingMs = result.postprocessingMs
                aiFramesSinceUpdate.incrementAndGet()
                val trackingStarted = System.nanoTime()
                objectTracker.update(result.detections, timestampMs).also {
                    latestTrackingMs = (System.nanoTime() - trackingStarted) / 1_000_000.0
                }
            } else emptyList()
            when {
                !leadVehicleAlertsEnabled -> publishLeadVehicleStatus("Theo dõi xe phía trước đang tắt")
                !aiEnabled || result == null -> publishLeadVehicleStatus("Bật nhận diện để theo dõi xe trước")
                else -> {
                    val samples = tracked.toVehicleImageSamples(image.width, image.height, image.imageInfo.rotationDegrees)
                    publishLeadVehicleUpdate(leadVehicleMotionMonitor.update(samples, timestampMs))
                }
            }
            val trafficResult = if (trafficAiEnabled && trafficModelReady) {
                trafficInferenceCoordinator.analyzeIfDue(TrafficFrameInput.Camera(image), SystemClock.elapsedRealtime())
            } else null
            trafficResult?.let {
                latestTrafficInferenceMs = it.totalInferenceMs
                val now = SystemClock.elapsedRealtime()
                latestTrafficFps = if (lastTrafficInferenceWallMs > 0L) 1000.0 / (now - lastTrafficInferenceWallMs).coerceAtLeast(1) else 0.0
                lastTrafficInferenceWallMs = now
                trafficAiFramesSinceUpdate.incrementAndGet()
            }
            if (result != null) logBoxAudit("CAMERA", timestampMs, result.detections, tracked, image.width, image.height)
            if (motionDebugEnabled && tracked.isNotEmpty()) {
                val motion = motionAnalyzer.update(tracked, timestampMs, image.width, image.height)
                latestMotionSummary = summarizeMotion(motion)
            } else if (motionDebugEnabled) motionAnalyzer.update(emptyList(), timestampMs, image.width, image.height)
            if (logFrame && result != null) {
                val found = tracked.joinToString { item ->
                    val detection = item.detection
                    val id = item.trackId?.let { " #$it" }.orEmpty()
                    "${detection.label}$id:${String.format(Locale.US, "%.2f", detection.confidence)}" +
                        "(missed=${item.missedFramesBeforeMatch})"
                }
                Log.i(
                    "YOLO_TIMING",
                    "camera pre=${result.preprocessingMs.oneDecimal()}ms inference=${result.inferenceMs.oneDecimal()}ms " +
                    "post=${result.postprocessingMs.oneDecimal()}ms tracking=${latestTrackingMs.oneDecimal()}ms " +
                        "detections=${result.detections.size} tracks=${objectTracker.activeTrackCount} [$found]",
                )
            }
            publishDetections(tracked, sourceTransform, image.imageInfo.rotationDegrees, image.width, image.height, trafficResult?.detections.orEmpty(), CocoTrafficDemo.visible(result?.detections.orEmpty(), cocoTrafficDemoEnabled))
        } catch (error: Exception) {
            Log.e("Perception", "Camera frame processing failed", error)
            mainHandler.post {
                setStatus("FRAME ERROR · ${error.message ?: error.javaClass.simpleName}")
                overlay.clear()
            }
        } finally {
            image.close()
        }
    }

    private fun runStaticInferenceCheck(loaded: Yolo26nDetector) {
        try {
            val bitmap = assets.open("ultralytics_bus.jpg").use { stream ->
                BitmapFactory.decodeStream(stream) ?: error("Failed to decode debug test image")
            }
            Log.i("YOLO_STATIC", "START image=ultralytics_bus.jpg size=${bitmap.width}x${bitmap.height} confidence=0.35,0.20")
            listOf(0.35f, 0.20f).forEach { threshold ->
                val result = loaded.detect(bitmap, threshold)
                Log.i("YOLO_STATIC", formatDiagnostics("${loaded.accelerator} threshold=$threshold", result, threshold))
            }
            val alternate = if (loaded.accelerator == "GPU") "CPU" else "GPU"
            try {
                Yolo26nDetector.createForDebug(applicationContext, alternate).use { comparison ->
                    val result = comparison.detect(bitmap, 0.20f)
                    Log.i("YOLO_STATIC", formatDiagnostics("$alternate threshold=0.20", result, 0.20f))
                }
            } catch (error: Exception) {
                Log.w("YOLO_STATIC", "$alternate backend unavailable for comparison", error)
            }
            bitmap.recycle()
            Log.i("YOLO_STATIC", "END")
        } catch (error: Exception) {
            Log.e("YOLO_STATIC", "Static inference check failed", error)
        }
    }

    private fun formatDiagnostics(stage: String, result: com.aidrive.assist.ai.DetectionFrame, threshold: Float): String {
        val d = checkNotNull(result.diagnostics)
        val detections = result.detections.joinToString(prefix = "[", postfix = "]") {
            "${it.label}:${String.format(Locale.US, "%.3f", it.confidence)}@${it.bounds}"
        }
        return "$stage pre=${String.format(Locale.US, "%.2f", result.preprocessingMs)}ms " +
            "inference=${String.format(Locale.US, "%.2f", result.inferenceMs)}ms " +
            "post=${String.format(Locale.US, "%.2f", result.postprocessingMs)}ms " +
            "maxAny=${String.format(Locale.US, "%.4f", d.maxScoreAnyClass)}(class=${d.maxScoreAnyClassId}) " +
            "maxTarget=${String.format(Locale.US, "%.4f", d.maxTargetScore)}(class=${d.maxTargetClassId}) " +
            "anchor=${d.topTargetAnchor} rawXYWH=${d.topTargetBoxValues} anchors=${d.anchorsBeforeThreshold} above$threshold=${d.targetCandidatesAboveThreshold} " +
            "validBeforeNms=${d.validBoxesBeforeNms} invalid=${d.nonFiniteOrInvalidBoxes} outside=${d.outsideImageBoxes} " +
            "afterNms=${d.boxesAfterNms} classMax=${d.targetClassMaxScores} detections=$detections"
    }

    private fun publishDetections(
        detections: List<TrackedDetection>,
        source: androidx.camera.view.transform.OutputTransform?,
        rotationDegrees: Int,
        rawWidth: Int,
        rawHeight: Int,
        trafficDetections: List<TrafficDetection>,
        cocoDetections: List<com.aidrive.assist.ai.Detection>,
    ) {
        mainHandler.post {
            if (destroyed || !::overlay.isInitialized) return@post
            if (!cameraRequested || !cameraEnabled) {
                overlay.clear()
                return@post
            }
            objectCountText.text = "Đối tượng: ${detections.size} · Theo dõi: ${objectTracker.activeTrackCount}" + if (signExperimentEnabled) " \u00b7 Bi\u1ec3n b\u00e1o: $latestSignCount" else ""
            val (lights, stops) = CocoTrafficDemo.counts(cocoDetections, cocoTrafficDemoEnabled)
            objectCountText.text = "Đối tượng: ${detections.size} · Theo dõi: ${objectTracker.activeTrackCount}" + if (signExperimentEnabled) " \u00b7 Bi\u1ec3n b\u00e1o: $latestSignCount" else ""
            val mappingStarted = System.nanoTime()
            val mappedVehicles = if (showBoxes && source != null && preview.outputTransform != null) {
                val coordinateTransform = CoordinateTransform(source, preview.outputTransform!!)
                detections.mapIndexedNotNull { index, tracked ->
                    runCatching {
                        val detection = tracked.detection
                        val rect = RectF(detection.bounds)
                        coordinateTransform.mapRect(rect)
                        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                            Log.d("BOX_PREVIEW_MAP", "index=$index id=${tracked.trackId} source=${detection.bounds} target=$rect raw=${rawWidth}x$rawHeight rotation=$rotationDegrees preview=${overlay.width}x${overlay.height}")
                        }
                        val missed = if (tracked.missedFramesBeforeMatch > 0) " M${tracked.missedFramesBeforeMatch}" else ""
                        val label = if (tracked.trackId != null) "${detection.label} #${tracked.trackId}$missed" else detection.label
                        val key = tracked.trackId?.let { "vehicle:$it" } ?: "vehicle:${detection.classId}:$index"
                        OverlayDetection(rect, label, detection.confidence, key = key)
                    }.getOrNull()
                }
            } else emptyList()
            val mappedTraffic = if (showBoxes && source != null && preview.outputTransform != null) {
                val coordinateTransform = CoordinateTransform(source, preview.outputTransform!!)
                trafficDetections.mapIndexedNotNull { index, detection ->
                    runCatching {
                        val rect = RectF(detection.bounds)
                        coordinateTransform.mapRect(rect)
                        OverlayDetection(rect, detection.vietnameseLabel, detection.confidence, key = "traffic:${detection.type}:$index")
                    }.getOrNull()
                }
            } else emptyList()
            val mappedCocoTraffic = if (showBoxes && cocoTrafficDemoEnabled && source != null && preview.outputTransform != null) {
                val coordinateTransform = CoordinateTransform(source, preview.outputTransform!!)
                CocoTrafficDemo.visible(cocoDetections, true).mapIndexedNotNull { index, detection -> runCatching {
                    val rect = RectF(detection.bounds); coordinateTransform.mapRect(rect)
                    OverlayDetection(rect, detection.label, detection.confidence, key = "coco:${detection.classId}:$index")
                }.getOrNull() }
            } else emptyList()
            latestTransformMs = (System.nanoTime() - mappingStarted) / 1_000_000.0
            overlay.setDetections(mappedVehicles + mappedTraffic + mappedCocoTraffic)
        }
    }

    private fun summarizeMotion(motion: List<ImageMotion>): String {
        if (motion.isEmpty()) return "IMAGE MOTION · waiting for matched tracks"
        val entries = motion.take(2).joinToString(" | ") {
            "#${it.trackId} Δ(${it.deltaCenterXpx.roundToInt()},${it.deltaCenterYpx.roundToInt()})px " +
                "size ${it.boxScalePercentPerSecond.toDouble().oneDecimal()}%/s"
        }
        return "IMAGE PX ONLY · $entries"
    }

    private fun List<TrackedDetection>.toVehicleImageSamples(width: Int, height: Int, rotationDegrees: Int): List<VehicleImageSample> {
        if (width <= 0 || height <= 0) return emptyList()
        val rotation = ((rotationDegrees % 360) + 360) % 360
        val frameArea = width.toFloat() * height
        return mapNotNull { tracked ->
            val id = tracked.trackId ?: return@mapNotNull null
            val detection = tracked.detection
            if (detection.classId !in VEHICLE_CLASSES) return@mapNotNull null
            val bounds = detection.bounds
            val rawX = bounds.centerX() / width
            val rawY = bounds.centerY() / height
            val uprightX: Float
            val uprightY: Float
            when (rotation) {
                90 -> { uprightX = 1f - rawY; uprightY = rawX }
                180 -> { uprightX = 1f - rawX; uprightY = 1f - rawY }
                270 -> { uprightX = rawY; uprightY = 1f - rawX }
                else -> { uprightX = rawX; uprightY = rawY }
            }
            val areaFraction = bounds.width().coerceAtLeast(0f) * bounds.height().coerceAtLeast(0f) / frameArea
            if (!uprightX.isFinite() || !uprightY.isFinite() || !areaFraction.isFinite()) return@mapNotNull null
            VehicleImageSample(id, detection.classId, uprightX, uprightY, areaFraction)
        }
    }

    private fun publishLeadVehicleUpdate(update: LeadVehicleMotionUpdate) {
        val message = when (update.state) {
            LeadVehicleMotionState.SEARCHING -> "Xe phía trước: chưa nhận diện"
            LeadVehicleMotionState.STATIONARY -> "Xe phía trước: đứng yên theo hình ảnh"
            LeadVehicleMotionState.MOVING -> "Có thể xe phía trước đang di chuyển · theo hình ảnh"
        }
        publishLeadVehicleStatus(message, update.movementStarted)
        if (update.movementStarted) Log.i("LeadVehicle", "Visual movement cue track=${update.trackId}")
    }

    private fun publishLeadVehicleStatus(message: String, announceMovement: Boolean = false) {
        if (message == latestLeadVehicleStatus && !announceMovement) return
        latestLeadVehicleStatus = message
        mainHandler.post {
            if (!::leadVehicleStatusText.isInitialized || currentScreen != "camera") return@post
            leadVehicleStatusText.text = message
            leadVehicleStatusText.setTextColor(if (announceMovement) Color.rgb(251, 191, 36) else Color.WHITE)

        }
    }

    private fun toggleAi() {
        if (!modelReady) {
            setStatus(if (modelError == null) "MODEL LOADING" else "MODEL ERROR")
            return
        }
        aiEnabled = !aiEnabled
        latestInferenceMs = 0.0
        latestPreprocessingMs = 0.0
        latestPostprocessingMs = 0.0
        latestTrackingMs = 0.0
        latestTransformMs = 0.0
        aiFramesSinceUpdate.set(0)
        if (!aiEnabled) {
            objectTracker.reset()
            motionAnalyzer.reset()
            leadVehicleMotionMonitor.reset()
            latestMotionSummary = "IMAGE MOTION · waiting for matched tracks"
            objectCountText.text = "Đối tượng: 0"
            overlay.setDetections(emptyList())
            publishLeadVehicleStatus("Bật nhận diện để theo dõi xe trước")
        }
        refreshAiButton()
    }

    private fun toggleTrafficAi() {
        if (!trafficModelReady || !trafficInferenceCoordinator.isReady) {
            trafficAiEnabled = false
            setStatus("TRAFFIC MODEL UNAVAILABLE")
            refreshTrafficAiButton()
            return
        }
        trafficAiEnabled = !trafficAiEnabled
        latestTrafficInferenceMs = 0.0
        latestTrafficFps = 0.0
        lastTrafficInferenceWallMs = 0L
        trafficAiFramesSinceUpdate.set(0)
        if (!trafficAiEnabled) overlay.setDetections(emptyList())
        refreshTrafficAiButton()
    }

    private fun invalidateVietnamSigns() {
        val generation=signGeneration.incrementAndGet()
        lastSignStartedMs=Long.MIN_VALUE
        signTracks.reset(generation)
        if(::signSpeech.isInitialized) signSpeech.reset(generation)
        latestSignCount = 0
        latestSignVideoPositionMs = null
        if (::overlay.isInitialized) {overlay.setSignDetections(emptyList());overlay.setRawSignDetections(emptyList())}
    }

    private fun setVietnamSignsEnabled(enabled: Boolean) {
        if(destroyed) return
        signExperimentEnabled = enabled && internalSignAssetsAvailable
        invalidateVietnamSigns()
        if (!signExperimentEnabled) {
            signStatus = "OFF · internal personal testing"
            Log.i("VietnamSigns", "TOGGLE OFF")
            return
        }
        signStatus = "Loading · 82 lớp"
        cameraExecutor.execute {
            signExecutor.execute {
                try {
                    if (vietnamSignDetector == null && !destroyed) {
                        vietnamSignDetector = if(signVariant=="onnx") com.aidrive.assist.ai.OnnxVietnamSignDetector(applicationContext)
                        else VietnamTrafficSignDetector.create(applicationContext,signVariant,signBackend,signCpuThreads)
                    }
                    signReady = vietnamSignDetector != null
                    signStatus = "$signVariant 640 · ${vietnamSignDetector?.backend} · 82 lớp"
                    Log.i("VietnamSigns", "TOGGLE ON ready=$signReady")
                } catch (error: Exception) {
                    signReady = false
                    signExperimentEnabled = false
                    signStatus = "Model unavailable: ${error.message}"
                    Log.e("VietnamSigns", "Model initialization failed", error)
                }
            }
        }
    }


    /** Executes synchronously on cameraExecutor; no frame queue or borrowed bitmap escapes the call. */
    private fun startSignDebugActions() {
        val interval=intent.getIntExtra("debug_sign_toggle_seconds",0)
        val seek=intent.getIntExtra("debug_sign_seek_seconds",0)
        if(interval>0) mainHandler.postDelayed(object:Runnable {
            override fun run() {
                if(destroyed)return
                setVietnamSignsEnabled(!signExperimentEnabled)
                signSpeech.setEnabled(signExperimentEnabled && intent.getBooleanExtra("debug_sign_voice",false))
                mainHandler.postDelayed(this,interval.coerceAtLeast(3)*1000L)
            }
        },interval.coerceAtLeast(3)*1000L)
        if(seek>0) mainHandler.postDelayed(object:Runnable {
            override fun run() {
                if(destroyed)return
                demoVideo?.let {video->if(video.duration>0) {
                    invalidateVietnamSigns()
                    video.seekTo((video.currentPosition+15000)%video.duration)
                    Log.i("VietnamSigns","DEBUG_SEEK session=${signGeneration.get()}")
                }}
                mainHandler.postDelayed(this,seek.coerceAtLeast(3)*1000L)
            }
        },seek.coerceAtLeast(3)*1000L)
    }

    private fun runVietnamSigns(
        capturedMs: Long, generation: Int, source: String, sourceTimestampNs: Long,
        width: Int, height: Int, cameraTransform: androidx.camera.view.transform.OutputTransform?,
        videoPositionMs: Long?,
        infer: (com.aidrive.assist.ai.VietnamSignModel) -> VietnamSignFrame,
    ) {
        val model = vietnamSignDetector ?: return
        if (!signExperimentEnabled || !signReady || destroyed) return
        val now = SystemClock.elapsedRealtime()
        if (!VietnamSignFreshness.accepts(capturedMs, now, generation, signGeneration.get())) {
            Log.i("VietnamSigns", "INPUT_DROPPED source=$source ageMs=${now-capturedMs}")
            return
        }
        val lastStarted = lastSignStartedMs
        if (lastStarted != Long.MIN_VALUE && now-lastStarted < 1000L/signTargetFps) return
        lastSignStartedMs=now
        try {
            val result = infer(model)
            signFramesSinceUpdate.incrementAndGet()
            val completedMs = SystemClock.elapsedRealtime()
            val report = org.json.JSONObject()
                .put("worker",if(source=="video") "video-sign" else "camera-sign")
                .put("source", source).put("source_timestamp_ns", sourceTimestampNs)
                .put("video_position_ms", videoPositionMs).put("session", generation)
                .put("width", width).put("height", height).put("backend", model.backend)
                .put("preprocess_ms", result.preprocessingMs).put("inference_ms", result.inferenceMs)
                .put("postprocess_ms", result.postprocessingMs)
                .put("pipeline_ms", completedMs-capturedMs).put("completed_elapsed_ms", completedMs)
                .put("raw_detections",org.json.JSONArray(result.detections.map { b ->
                    org.json.JSONObject().put("class",b.classId).put("confidence",b.confidence)
                        .put("xyxy",org.json.JSONArray(listOf(b.left,b.top,b.right,b.bottom))) }))
                .put("captured_elapsed_ms",capturedMs)
                .put("count", result.detections.size).put("requested_fps",signTargetFps).put("variant",signVariant)
            mainHandler.post {
                val active = if (source == "video") demoMode && videoAnalysisActive else cameraEnabled && cameraRequested && !demoMode
                val displayedPosition = if (videoPositionMs != null) demoVideo?.currentPosition?.toLong() else null
                val fresh = active && signExperimentEnabled && !destroyed &&
                    VietnamSignFreshness.accepts(capturedMs, SystemClock.elapsedRealtime(), generation,
                        signGeneration.get(), videoPositionMs, displayedPosition)
                report.put("published", fresh).put("publication_age_ms", SystemClock.elapsedRealtime()-capturedMs)
                    .put("displayed_position_ms", displayedPosition)
                if (!fresh) {report.put("confirmed_count",0);Log.i("VietnamSigns", "FRAME $report");return@post}
                val confirmed=signTracks.update(result.detections,capturedMs,SystemClock.elapsedRealtime(),generation,sourceTimestampNs)
                val gates=signTracks.metrics
                report.put("confidence_rejected",gates.confidenceRejected).put("consensus_rejected",gates.consensusRejected).put("invalid_rejected",gates.invalidRejected)
                    .put("tracking_rejected",gates.waitingConfirmation).put("duplicate_rejected",gates.duplicateRejected)
                    .put("new_tracks",gates.newTracks).put("matched_tracks",gates.matched).put("expired_tracks",gates.expired)
                    .put("confirmation_latency_ms",org.json.JSONArray(confirmed.map {SystemClock.elapsedRealtime()-it.firstSeenMs}))
                report.put("confirmed",org.json.JSONArray(confirmed.map {t -> org.json.JSONObject()
                    .put("track",t.trackId).put("class",t.box.classId).put("first_detected_elapsed_ms",t.firstSeenMs)
                    .put("first_confirmed_elapsed_ms",t.confirmedMs) }))
                report.put("confirmed_count",confirmed.size).put("track_ids",org.json.JSONArray(confirmed.map {it.trackId}))
                Log.i("VietnamSigns", "FRAME $report")
                signSpeech.update(confirmed,model.labels,generation)
                fun mapSigns(items: List<com.aidrive.assist.ai.ConfirmedSign>, raw: Boolean): List<OverlayDetection> {
                    return items.mapNotNull { track ->
                        val box=track.box
                        val bounds=RectF(box.left,box.top,box.right,box.bottom)
                        if(source=="camera") {
                            val target=preview.outputTransform
                            if(cameraTransform==null || target==null) return@mapNotNull null
                            CoordinateTransform(cameraTransform,target).mapRect(bounds)
                        } else {
                            val video=demoVideo ?: return@mapNotNull null
                            val fit=min(video.width.toFloat()/width,video.height.toFloat()/height)
                            val x=video.left+(video.width-width*fit)/2f
                            val y=video.top+(video.height-height*fit)/2f
                            bounds.set(box.left*fit+x,box.top*fit+y,box.right*fit+x,box.bottom*fit+y)
                        }
                        OverlayDetection(bounds,(if(raw) "RAW ? " else "")+model.labels[box.classId].vietnamese,
                            box.confidence,(if(raw) "raw:" else "sign:")+track.trackId,
                            capturedMs+VietnamSignFreshness.MAX_AGE_MS)
                    }
                }
                val mapped=mapSigns(confirmed,false)
                overlay.setRawSignDetections(if(debugRawSigns && showBoxes) mapSigns(result.detections.mapIndexed { index,box ->
                    com.aidrive.assist.ai.ConfirmedSign(-1L-index,box,capturedMs)
                },true) else emptyList())
                latestSignCount = confirmed.size
                latestSignCapturedMs = capturedMs
                latestSignVideoPositionMs = videoPositionMs
                overlay.setSignDetections(if(showBoxes) mapped else emptyList())
                latestSignMetrics = "Biển báo: $latestSignCount · I ${result.inferenceMs.oneDecimal()} ms · P ${completedMs-capturedMs} ms"
                trafficMetricsText.text = latestSignMetrics
                objectCountText.text = objectCountText.text.toString().substringBefore(" · Biển báo:") + " · Biển báo: $latestSignCount"
                mainHandler.postDelayed({
                    if (!destroyed && signGeneration.get() == generation && latestSignCapturedMs == capturedMs &&
                        SystemClock.elapsedRealtime() >= capturedMs+VietnamSignFreshness.MAX_AGE_MS &&
                        ::overlay.isInitialized) {
                        // Overlay itself applies per-box expiry even if a newer result has arrived.
                        latestSignCount = overlay.visibleSignCount()
                        objectCountText.text = objectCountText.text.toString().substringBefore(" · Biển báo:") + " · Biển báo: $latestSignCount"
                    }
                }, (capturedMs+VietnamSignFreshness.MAX_AGE_MS-SystemClock.elapsedRealtime()).coerceAtLeast(1))
            }
        } catch(error: Exception) {
            if(model is VietnamTrafficSignDetector && model.backend=="GPU") {
                Log.w("VietnamSigns","GPU frame failed; switching sign model to CPU",error)
                runCatching {model.close()}
                signReady=false
                vietnamSignDetector=null
                mainHandler.post {invalidateVietnamSigns()}
                runCatching {VietnamTrafficSignDetector.create(applicationContext,signVariant,"cpu",signCpuThreads)}
                    .onSuccess {
                        vietnamSignDetector=it
                        signReady=true;signStatus="$signVariant 640 · CPU fallback · 82 lớp"
                    }
                    .onFailure {failure->Log.e("VietnamSigns","CPU recovery failed",failure)}
            } else {
                Log.e("VietnamSigns", "Frame failed source=$source ts=$sourceTimestampNs", error)
                mainHandler.post {invalidateVietnamSigns()}
            }
        }
    }

    private fun refreshAiButton() {
        if (!::aiButton.isInitialized) return
        aiButton.text = if (aiEnabled) "AI đang bật" else "Bật nhận diện"
        aiButton.isEnabled = modelReady
    }

    private fun refreshTrafficAiButton() {
        if (!::trafficAiButton.isInitialized) return
        trafficAiButton.text = if (trafficAiEnabled) "Biển báo đang bật" else "Bật biển báo thử nghiệm"
        trafficAiButton.isEnabled = trafficModelReady && trafficInferenceCoordinator.isReady
    }

    private fun refreshBoxesButton() {
        if (::boxesButton.isInitialized) boxesButton.text = if (showBoxes) "BOXES: ON" else "BOXES: OFF"
    }

    private fun videoConfidenceLabel(): String = "VIDEO CONF  ${String.format(Locale.US, "%.2f", videoConfidenceThreshold)}"

    private fun setModelStatus(value: String) {
        if (::modelStatusText.isInitialized) modelStatusText.text = value
    }

    private fun setTrafficModelStatus(value: TrafficModelStatus) {
        trafficModelStatus = value
        if (::trafficModelStatusText.isInitialized) {
            val state = when (value.state) {
                TrafficModelState.LOADING -> "TRAFFIC MODEL LOADING"
                TrafficModelState.LOADED -> "TRAFFIC MODEL LOADED · ${value.backend}"
                TrafficModelState.UNAVAILABLE -> "TRAFFIC MODEL UNAVAILABLE · ${value.message}"
                TrafficModelState.ERROR -> "TRAFFIC MODEL ERROR · ${value.message}"
            }
            trafficModelStatusText.text = state
            trafficModelStatusText.setTextColor(
                when (value.state) {
                    TrafficModelState.ERROR -> Color.rgb(255, 166, 120)
                    TrafficModelState.UNAVAILABLE -> MUTED
                    else -> ACCENT
                },
            )
        }
    }

    private fun stopCamera() {
        invalidateVietnamSigns()
        stopGpsMonitoring()
        cameraRequested = false
        cameraEnabled = false
        mainHandler.removeCallbacks(fpsTicker)
        framesSinceUpdate.set(0)
        aiFramesSinceUpdate.set(0)
        boundCamera?.let { camera -> cameraStateObserver?.let { camera.cameraInfo.cameraState.removeObserver(it) } }
        cameraStateObserver = null
        analysisUseCase?.clearAnalyzer()
        cameraProvider?.let { provider ->
            listOfNotNull(previewUseCase, analysisUseCase).takeIf { it.isNotEmpty() }
                ?.let { provider.unbind(*it.toTypedArray()) }
        }
        boundCamera = null
        previewUseCase = null
        analysisUseCase = null
        if (::cameraFpsText.isInitialized) cameraFpsText.text = "Camera FPS  0"
        if (::aiFpsText.isInitialized) aiFpsText.text = "AI FPS  0"
        if (::latencyText.isInitialized) latencyText.text = "Inference  N/A"
        if (::stageTimingText.isInitialized) stageTimingText.text = "P / I / D / T / R  N/A"
        if (::objectCountText.isInitialized) objectCountText.text = "Đối tượng: 0"
        if (::overlay.isInitialized) overlay.clear()
        if (::preview.isInitialized) preview.visibility = View.GONE
        objectTracker.reset()
        motionAnalyzer.reset()
        leadVehicleMotionMonitor.reset()
        latestMotionSummary = "IMAGE MOTION · waiting for matched tracks"
        latestLeadVehicleStatus = "Xe phía trước: chưa nhận diện"
        publishLeadVehicleStatus(latestLeadVehicleStatus)
        latestPreprocessingMs = 0.0
        latestInferenceMs = 0.0
        latestPostprocessingMs = 0.0
        latestTrackingMs = 0.0
        latestTransformMs = 0.0
        if (::cameraButton.isInitialized) {
            cameraButton.text = "▶"
            cameraButton.contentDescription = "Bắt đầu camera"
            cameraButton.isEnabled = true
        }
        setStatus("CAMERA OFF")
    }

    private fun failCamera(message: String) {
        stopCamera()
        setStatus("CAMERA ERROR · $message")
        if (::cameraButton.isInitialized) {
            cameraButton.text = "▶"
            cameraButton.contentDescription = "Thử lại camera"
        }
    }

    private fun playDemo(uri: Uri) {
        if (cameraRequested) stopCamera()
        stopVideoAnalysis()
        overlay.clear()
        demoVideo?.stopPlayback()
        activeVideoPlayer = null
        demoMode = true
        stopGpsMonitoring()
        cameraEnabled = false
        activeVideoUri = uri
        aiEnabled = vehicleRecognitionEnabled && modelReady
        refreshAiButton()
        val video = VideoView(this).apply {
            setVideoURI(uri)
            setOnClickListener { toggleHudControls() }
            setOnPreparedListener { player ->
                activeVideoPlayer = player
                player.setVolume(if (soundEnabled) 1f else 0f, if (soundEnabled) 1f else 0f)
                start()
                startVideoAnalysis(uri)
            }
            setOnCompletionListener {
                finishVideoPlayback()
                if(applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && internalSignAssetsAvailable && intent.getBooleanExtra("debug_sign_loop",false)) {
                    mainHandler.postDelayed({if(!destroyed && demoMode) replaySelectedVideo()},100)
                }
            }
            setOnErrorListener { _, what, extra ->
                Log.e("VideoAI", "Video playback failed what=$what extra=$extra uri=$uri")
                stopVideoAnalysis()
                setStatus("VIDEO ERROR")
                true
            }
        }
        demoVideo = video
        videoCompleted = false
        if (::videoReplayButton.isInitialized) videoReplayButton.isEnabled = true
        videoFrame.removeView(preview)
        videoFrame.removeView(demoVideo)
        videoFrame.addView(video, 0, FrameLayout.LayoutParams(-1, -1))
        setStatus("TEST VIDEO")
        cameraFpsText.text = "Video FPS  0"
        aiFpsText.text = "AI FPS  N/A"
        latencyText.text = "Inference  N/A"
    }

    private fun startVideoAnalysis(uri: Uri) {
        lastObservedSignVideoPositionMs = -1L
        val session = ++videoSessionId
        videoAnalysisActive = true
        lastRequestedVideoPositionMs = -1L
        lastAnalyzedVideoPositionMs = -1L
        videoFrameIndex = 0L
        videoLoopIndex = 0
        lastVideoAnalysisWallMs = 0L
        latestAiFps = 0.0
        latestInferenceMs = 0.0
        videoLatencySamplesMs.clear()
        videoStartedWallMs = SystemClock.elapsedRealtime()
        videoCompleted = false
        if (::videoReplayButton.isInitialized) videoReplayButton.isEnabled = true
        videoFramesSinceUpdate.set(0)
        aiFramesSinceUpdate.set(0)
        mainHandler.removeCallbacks(fpsTicker)
        cameraExecutor.execute {
            try {
                val csv = File(cacheDir, "tracking_${System.currentTimeMillis()}.csv")
                val writer = BufferedWriter(OutputStreamWriter(FileOutputStream(csv), Charsets.UTF_8), 32 * 1024)
                writer.write("timestamp_ms,loop_index,frame_index,class,confidence,track_id,missed_frames,bbox_left,bbox_top,bbox_right,bbox_bottom,video_fps,ai_fps,preprocess_ms,inference_ms,postprocess_ms,tracking_ms,id_switch_candidates\n")
                if (session != videoSessionId || !videoAnalysisActive) { writer.close(); return@execute }
                csvWriter = writer; lastCsvFile = csv; objectTracker.reset(); motionAnalyzer.reset()
                Log.i("VideoAI", "START session=$session source=VideoView-PixelCopy uri=$uri")
                mainHandler.post { if (session == videoSessionId && !destroyed) { setStatus("VIDEO AI ON"); mainHandler.post(videoFrameTicker); mainHandler.post(fpsTicker) } }
            } catch (error: Exception) {
                videoAnalysisActive = false
                Log.e("VideoAI", "Could not open selected video", error)
                mainHandler.post { if (session == videoSessionId) setStatus("VIDEO ERROR") }
            }
        }
    }

    private fun finishVideoPlayback() {
        stopVideoAnalysis()
        videoCompleted = true
        setStatus("VIDEO COMPLETE")
        if (::videoReplayButton.isInitialized) videoReplayButton.isEnabled = activeVideoUri != null
    }

    private fun replaySelectedVideo() {
        val video = demoVideo ?: return
        val uri = activeVideoUri ?: return
        stopVideoAnalysis()
        videoCompleted = false
        video.seekTo(0)
        video.start()
        startVideoAnalysis(uri)
        setStatus("VIDEO REPLAY")
    }

    private fun signWorkDue(now: Long): Boolean = signExperimentEnabled && signReady &&
        !signInFlight.get() && (lastSignStartedMs==Long.MIN_VALUE || now-lastSignStartedMs>=1000L/signTargetFps)

    /** Exactly one owned input across camera/video; no borrowed proxy/bitmap crosses workers. */
    private fun enqueueSignFrame(capturedMs: Long, generation: Int, source: String, timestampNs: Long,
                                 width: Int, height: Int,
                                 transform: androidx.camera.view.transform.OutputTransform?, positionMs: Long?,
                                 release: () -> Unit = {},
                                 infer: (com.aidrive.assist.ai.VietnamSignModel) -> VietnamSignFrame) {
        try {
            signExecutor.execute {
                try {
                    runVietnamSigns(capturedMs,generation,source,timestampNs,width,height,transform,positionMs,infer=infer)
                } catch(error: Exception) {
                    if(!destroyed) Log.e("VietnamSigns","Frame failed source=$source-worker",error)
                } finally {release();signInFlight.set(false)}
            }
        } catch(error: Exception) {
            release();signInFlight.set(false)
            if(!destroyed) Log.e("VietnamSigns","Frame failed source=$source-submit",error)
        }
    }

    private fun submitCameraSigns(image: androidx.camera.core.ImageProxy, capturedMs: Long, generation: Int,
                                  timestampNs: Long, transform: androidx.camera.view.transform.OutputTransform) {
        if(!signInFlight.compareAndSet(false,true)) return
        var release: () -> Unit = {}
        try {
            val width=image.width;val height=image.height;val rotation=image.imageInfo.rotationDegrees
            if(signVariant=="onnx") {
                // Preserve the existing ONNX camera conversion/rotation, with an owned bitmap.
                val buffers=image.planes.map {it.buffer}
                val positions=buffers.map {it.position() to it.limit()}
                val raw=try {image.toBitmap()} finally {
                    buffers.forEachIndexed { index,buffer ->
                        buffer.limit(positions[index].second);buffer.position(positions[index].first)
                    }
                }
                val upright=if(rotation==0) raw else android.graphics.Bitmap.createBitmap(raw,0,0,raw.width,raw.height,
                    android.graphics.Matrix().apply {postRotate(rotation.toFloat())},true)
                if(upright!==raw) raw.recycle()
                release={upright.recycle()}
                enqueueSignFrame(capturedMs,generation,"camera",timestampNs,width,height,transform,null,release) { model ->
                    val result=model.detect(upright)
                    result.copy(detections=result.detections.map { box ->
                        val corners=listOf(
                            com.aidrive.assist.ai.VietnamSignGeometry.rawPoint(box.left,box.top,width,height,rotation),
                            com.aidrive.assist.ai.VietnamSignGeometry.rawPoint(box.right,box.bottom,width,height,rotation))
                        box.copy(left=corners.minOf {it.first},top=corners.minOf {it.second},
                            right=corners.maxOf {it.first},bottom=corners.maxOf {it.second})
                    })
                }
            } else {
                val owned=signCameraSnapshots.copy(image)
                enqueueSignFrame(capturedMs,generation,"camera",timestampNs,width,height,transform,null) { model ->
                    check(model is VietnamTrafficSignDetector)
                    model.detect(owned)
                }
            }
        } catch(error: Exception) {
            release();signInFlight.set(false)
            if(!destroyed) Log.e("VietnamSigns","Frame failed source=camera-snapshot",error)
        }
    }

    private fun submitVideoSigns(bitmap: android.graphics.Bitmap, capturedMs: Long, generation: Int,
                                 session: Int, positionMs: Long) {
        if(destroyed || session!=videoSessionId || generation!=signGeneration.get()) return
        if(!signInFlight.compareAndSet(false,true)) return
        try {
            val previous=videoSignBitmap
            val snapshot=if(previous!=null && previous.width==bitmap.width && previous.height==bitmap.height) previous
                else {
                    previous?.recycle()
                    android.graphics.Bitmap.createBitmap(bitmap.width,bitmap.height,android.graphics.Bitmap.Config.ARGB_8888)
                        .also {videoSignBitmap=it}
                }
            Canvas(snapshot).drawBitmap(bitmap,0f,0f,null)
            enqueueSignFrame(capturedMs,generation,"video",positionMs*1_000_000L,snapshot.width,snapshot.height,null,positionMs) { model ->
                model.detect(snapshot)
            }
        } catch(error: Exception) {
            signInFlight.set(false)
            if(!destroyed) Log.e("VietnamSigns","Frame failed source=video-snapshot",error)
        }
    }

    private fun analyzeVideoFrame(session: Int, signSession: Int, positionMs: Long, bitmap: android.graphics.Bitmap, copyStartedAtNs: Long) {
        val signCapturedMs = SystemClock.elapsedRealtime() - (System.nanoTime()-copyStartedAtNs)/1_000_000L
        try {
            if (!videoAnalysisActive || session != videoSessionId || destroyed) return
            val admissionNow=SystemClock.elapsedRealtime()
            val vehicleDue=aiEnabled && modelReady && (lastVehicleWorkMs==Long.MIN_VALUE || admissionNow-lastVehicleWorkMs>=200)
            val signDue=signWorkDue(admissionNow)
            if(!vehicleDue && !signDue && !trafficAiEnabled) return
            if(vehicleDue) lastVehicleWorkMs=admissionNow
            if ((!aiEnabled || !modelReady) && (!trafficAiEnabled || !trafficModelReady) && !signExperimentEnabled) return
            val previousPosition = lastAnalyzedVideoPositionMs
            if (previousPosition >= 0 && (positionMs < previousPosition || positionMs - previousPosition > SEEK_RESET_THRESHOLD_MS)) {
                if (positionMs < previousPosition) videoLoopIndex++
                objectTracker.reset()
                motionAnalyzer.reset()
                Log.i("VideoAI", "TRACK_RESET from=$previousPosition to=$positionMs loop=$videoLoopIndex")
            }
            // Dispatch an owned sign snapshot before YOLO work; independent native owners may overlap.
            if(signDue) submitVideoSigns(bitmap,signCapturedMs,signSession,session,positionMs)
            val copyMs = (System.nanoTime() - copyStartedAtNs) / 1_000_000.0
            // PixelCopy captures the already-oriented frame currently displayed by VideoView.
            val result = if (vehicleDue && aiEnabled && modelReady) detector?.detect(bitmap, videoConfidenceThreshold, rotationDegrees = 0, collectDiagnostics = false) else null
            val trafficResult = if (trafficAiEnabled && trafficModelReady) {
                trafficInferenceCoordinator.analyzeIfDue(TrafficFrameInput.Video(bitmap), SystemClock.elapsedRealtime())
            } else null
            if (result == null && trafficResult == null) {
                videoFramesSinceUpdate.incrementAndGet()
                lastAnalyzedVideoPositionMs = positionMs
                return
            }
            if (!videoAnalysisActive || session != videoSessionId || destroyed) return
            val uprightWidth = bitmap.width
            val uprightHeight = bitmap.height
            val detections = result?.detections.orEmpty()
            var trackingMs = 0.0
            val tracked = if (result != null) {
                val trackStarted = System.nanoTime()
                objectTracker.update(detections, positionMs).also { trackingMs = (System.nanoTime() - trackStarted) / 1_000_000.0 }
            } else emptyList()
            if (result != null) {
                latestPreprocessingMs = result.preprocessingMs
                latestInferenceMs = result.inferenceMs
                latestPostprocessingMs = result.postprocessingMs
                latestTrackingMs = trackingMs
            }
            trafficResult?.let {
                latestTrafficInferenceMs = it.totalInferenceMs
                val trafficNow = SystemClock.elapsedRealtime()
                latestTrafficFps = if (lastTrafficInferenceWallMs > 0L) 1000.0 / (trafficNow - lastTrafficInferenceWallMs).coerceAtLeast(1) else 0.0
                lastTrafficInferenceWallMs = trafficNow
                trafficAiFramesSinceUpdate.incrementAndGet()
            }
            if (motionDebugEnabled) latestMotionSummary = summarizeMotion(motionAnalyzer.update(tracked, positionMs, uprightWidth, uprightHeight))
            val now = SystemClock.elapsedRealtime()
            if (result != null) {
                latestAiFps = if (lastVideoAnalysisWallMs > 0) 1000.0 / (now - lastVideoAnalysisWallMs).coerceAtLeast(1) else 0.0
                lastVideoAnalysisWallMs = now
            }
            lastVideoFps = if (previousPosition >= 0 && positionMs > previousPosition) 1000.0 / (positionMs - previousPosition).coerceAtLeast(1) else 0.0
            lastAnalyzedVideoPositionMs = positionMs
            videoFrameIndex++
            videoFramesSinceUpdate.incrementAndGet()
            val totalMs = if (result != null) {
                aiFramesSinceUpdate.incrementAndGet()
                (copyMs + result.preprocessingMs + result.inferenceMs + result.postprocessingMs + trackingMs).also { total ->
                    if (videoLatencySamplesMs.size < MAX_VIDEO_LATENCY_SAMPLES) videoLatencySamplesMs += total
                }
            } else 0.0
            if (result != null) {
                appendVideoCsv(positionMs, tracked, result, trackingMs)
                val found = tracked.joinToString { "${it.detection.label}#${it.trackId}:${String.format(Locale.US, "%.2f", it.detection.confidence)}" }
                logBoxAudit("VIDEO", positionMs, detections, tracked, bitmap.width, bitmap.height)
                Log.d("VideoAI_TIMING", "frame=$videoFrameIndex ts=$positionMs size=${bitmap.width}x${bitmap.height} pre=${result.preprocessingMs.oneDecimal()} inf=${result.inferenceMs.oneDecimal()} post=${result.postprocessingMs.oneDecimal()} track=${trackingMs.oneDecimal()} total=${totalMs.oneDecimal()} objects=${tracked.size} tracks=${objectTracker.activeTrackCount} lost=${objectTracker.lostTrackCount} idCandidates=${objectTracker.suspectedIdSwitchCount} detections=[$found]")
            }
            mainHandler.post {
                if (!demoMode || session != videoSessionId || destroyed) return@post
                objectCountText.text = "Đối tượng: ${tracked.size} · Theo dõi: ${objectTracker.activeTrackCount}" + if (signExperimentEnabled) " \u00b7 Bi\u1ec3n b\u00e1o: $latestSignCount" else ""
                val (cocoLights, cocoStops) = CocoTrafficDemo.counts(result?.detections.orEmpty(), cocoTrafficDemoEnabled)
                objectCountText.text = "Đối tượng: ${tracked.size} · Theo dõi: ${objectTracker.activeTrackCount}" + if (signExperimentEnabled) " \u00b7 Bi\u1ec3n b\u00e1o: $latestSignCount" else ""
                trackingDebugText.text = "Lost ${objectTracker.lostTrackCount} · ID candidates ${objectTracker.suspectedIdSwitchCount} · ${totalMs.oneDecimal()} ms"
                motionDebugText.text = if (motionDebugEnabled) latestMotionSummary else "MOTION DEBUG OFF"
                val displayedVideo = demoVideo ?: return@post
                val overlayAgeMs = kotlin.math.abs(displayedVideo.currentPosition.toLong() - positionMs)
                if (overlayAgeMs > MAX_VIDEO_OVERLAY_AGE_MS) {
                    overlay.setDetections(emptyList())
                    trackingDebugText.text = "Overlay skipped · frame age ${overlayAgeMs} ms"
                    return@post
                }
                val fit = min(displayedVideo.width.toFloat() / uprightWidth, displayedVideo.height.toFloat() / uprightHeight)
                // VideoView measures itself to the source aspect ratio and is top-left aligned
                // inside the larger landscape frame; use its actual position instead of centering.
                val ox = displayedVideo.left + (displayedVideo.width - uprightWidth * fit) / 2f
                val oy = displayedVideo.top + (displayedVideo.height - uprightHeight * fit) / 2f
                val vehicleOverlays = if (showBoxes) tracked.mapIndexed { index, item ->
                    val box = RectF(item.detection.bounds)
                    box.left = box.left * fit + ox; box.right = box.right * fit + ox
                    box.top = box.top * fit + oy; box.bottom = box.bottom * fit + oy
                    val rawDetection = result?.detections?.getOrNull(index)
                    if (rawDetection != null) {
                        Log.d("BOX_VIEW_MAP", "ts=$positionMs id=${item.trackId} class=${item.detection.label} yolo=${rawDetection.bounds} tracked=${item.detection.bounds} view=$box fit=$fit offset=($ox,$oy) frame=${uprightWidth}x$uprightHeight view=${displayedVideo.width}x${displayedVideo.height}")
                    }
                    val missed = if (item.missedFramesBeforeMatch > 0) " M${item.missedFramesBeforeMatch}" else ""
                    val trackSuffix = item.trackId?.let { " #$it" }.orEmpty()
                    val key = item.trackId?.let { "vehicle:$it" } ?: "vehicle:${item.detection.classId}:$index"
                    OverlayDetection(box, "${item.detection.label}$trackSuffix$missed", item.detection.confidence, key)
                } else emptyList()
                val trafficOverlays = if (showBoxes) trafficResult?.detections.orEmpty().mapIndexed { index, detection ->
                    val box = RectF(detection.bounds)
                    box.left = box.left * fit + ox; box.right = box.right * fit + ox
                    box.top = box.top * fit + oy; box.bottom = box.bottom * fit + oy
                    OverlayDetection(box, detection.vietnameseLabel, detection.confidence, "traffic:${detection.type}:$index")
                } else emptyList()
                val cocoOverlays = if (showBoxes && cocoTrafficDemoEnabled) CocoTrafficDemo.visible(result?.detections.orEmpty(), true).mapIndexed { index, detection ->
                    val box = RectF(detection.bounds)
                    box.left = box.left * fit + ox; box.right = box.right * fit + ox
                    box.top = box.top * fit + oy; box.bottom = box.bottom * fit + oy
                    OverlayDetection(box, detection.label, detection.confidence, "coco:${detection.classId}:$index")
                } else emptyList()
                overlay.setDetections(vehicleOverlays + trafficOverlays + cocoOverlays)
            }
        } catch (error: Exception) { Log.e("VideoAI", "Frame processing failed at $positionMs ms", error) }
        finally { videoFrameInFlight.set(false) }
    }

    private fun appendVideoCsv(timestampMs: Long, detections: List<TrackedDetection>, result: com.aidrive.assist.ai.DetectionFrame, trackingMs: Double) {
        val writer = csvWriter ?: return
        val rows: List<TrackedDetection?> = if (detections.isEmpty()) listOf(null) else detections
        rows.forEach { item ->
            val b = item?.detection?.bounds
            val values = listOf(timestampMs, videoLoopIndex, videoFrameIndex, item?.detection?.label.orEmpty(), item?.detection?.confidence?.toString().orEmpty(), item?.trackId?.toString().orEmpty(), item?.missedFramesBeforeMatch?.toString().orEmpty(), b?.left?.toString().orEmpty(), b?.top?.toString().orEmpty(), b?.right?.toString().orEmpty(), b?.bottom?.toString().orEmpty(), lastVideoFps.toString(), latestAiFps.toString(), result.preprocessingMs.toString(), result.inferenceMs.toString(), result.postprocessingMs.toString(), trackingMs.toString(), objectTracker.suspectedIdSwitchCount.toString())
            writer.write(values.joinToString(",") + "\n")
        }
        if (videoFrameIndex % 30L == 0L) writer.flush()
    }

    private fun logBoxAudit(
        source: String,
        timestampMs: Long,
        yoloBoxes: List<com.aidrive.assist.ai.Detection>,
        trackedBoxes: List<TrackedDetection>,
        frameWidth: Int,
        frameHeight: Int,
    ) {
        yoloBoxes.forEachIndexed { index, yolo ->
            val tracked = trackedBoxes.getOrNull(index)
            val before = yolo.bounds
            val after = tracked?.detection?.bounds
            fun reasons(box: RectF): String {
                val findings = ArrayList<String>(4)
                if (!box.left.isFinite() || !box.top.isFinite() || !box.right.isFinite() || !box.bottom.isFinite()) findings += "non-finite"
                if (box.width() <= 0f || box.height() <= 0f) findings += "non-positive-size"
                if (box.left < 0f || box.top < 0f || box.right > frameWidth || box.bottom > frameHeight) findings += "outside-frame"
                return findings.joinToString("|").ifEmpty { "coordinate-valid" }
            }
            val boxAfter = after ?: before
            val beforeAreaPct = before.width() * before.height() * 100.0 / (frameWidth.toDouble() * frameHeight).coerceAtLeast(1.0)
            val afterAreaPct = boxAfter.width() * boxAfter.height() * 100.0 / (frameWidth.toDouble() * frameHeight).coerceAtLeast(1.0)
            val line = "source=$source ts=$timestampMs index=$index class=${yolo.label} conf=${yolo.confidence} id=${tracked?.trackId} " +
                "frame=${frameWidth}x$frameHeight yolo=$before(${beforeAreaPct.oneDecimal()}% area) " +
                "tracker=$boxAfter(${afterAreaPct.oneDecimal()}% area) yoloCheck=${reasons(before)} trackerCheck=${reasons(boxAfter)}"
            if (reasons(before) != "coordinate-valid" || reasons(boxAfter) != "coordinate-valid") Log.w("BOX_AUDIT", line)
            else Log.d("BOX_AUDIT", line)
        }
        if (yoloBoxes.isEmpty()) Log.d("BOX_AUDIT", "source=$source ts=$timestampMs no current detections; tracker returns no boxes for missed tracks")
    }

    private fun stopVideoAnalysis() {
        invalidateVietnamSigns()
        videoAnalysisActive = false; videoSessionId++
        mainHandler.removeCallbacks(videoFrameTicker)
        if (Looper.myLooper() == Looper.getMainLooper()) mainHandler.removeCallbacks(fpsTicker)
        if (::overlay.isInitialized) mainHandler.post {
            overlay.setDetections(emptyList())
            if (::objectCountText.isInitialized) objectCountText.text = "Đối tượng: 0"
            if (::trackingDebugText.isInitialized) trackingDebugText.text = "Tracking results expired"
            if (::cameraFpsText.isInitialized) cameraFpsText.text = "Video FPS  0"
            if (::aiFpsText.isInitialized) aiFpsText.text = "AI FPS  0"
            if (::latencyText.isInitialized) latencyText.text = "Inference  N/A"
        }
        runCatching { cameraExecutor.execute {
            runCatching { csvWriter?.flush(); csvWriter?.close() }; csvWriter = null
            val elapsedMs = (SystemClock.elapsedRealtime() - videoStartedWallMs).coerceAtLeast(1)
            if (videoFrameIndex > 0) {
                val sorted = videoLatencySamplesMs.sorted()
                val p95Index = ((sorted.size * 0.95).roundToInt() - 1).coerceIn(0, sorted.lastIndex)
                val p95 = sorted.getOrNull(p95Index) ?: 0.0
                Log.i("VideoAI_SUMMARY", "frames=$videoFrameIndex wallAverageAiFps=${(videoFrameIndex * 1000.0 / elapsedMs).oneDecimal()} p95ProcessingMs=${p95.oneDecimal()} idSwitchCandidates=${objectTracker.suspectedIdSwitchCount}")
            }
            objectTracker.reset(); motionAnalyzer.reset()
        } }
    }

    private fun exportTrackingCsv(uri: Uri, file: File?) {
        cameraExecutor.execute {
            runCatching { csvWriter?.flush() }
            if (file == null || !file.exists()) { Log.w("VideoAI", "CSV export requested before any video analysis"); return@execute }
            exportExecutor.execute {
                try { contentResolver.openOutputStream(uri, "w")!!.use { out -> FileInputStream(file).use { it.copyTo(out) } }; Log.i("VideoAI", "CSV_EXPORTED uri=$uri bytes=${file.length()}") }
                catch (error: Exception) { Log.e("VideoAI", "CSV export failed", error) }
            }
        }
    }

    private fun leaveVideoMode() {
        val previousVideo = demoVideo
        stopVideoAnalysis(); previousVideo?.stopPlayback(); demoVideo = null; activeVideoPlayer = null; activeVideoUri = null; demoMode = false
        if (::videoFrame.isInitialized && ::preview.isInitialized && ::overlay.isInitialized) {
            videoFrame.removeView(previousVideo)
            videoFrame.removeView(preview)
            videoFrame.addView(preview, 0, FrameLayout.LayoutParams(-1, -1))
        }
        objectTracker.reset(); motionAnalyzer.reset(); overlay.clear()
    }

    private fun ensureGpsMonitoring() {
        if (currentScreen != "camera" || demoMode || destroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startGpsMonitoring()
        } else if (!gpsLocationPermissionLaunched) {
            gpsLocationPermissionLaunched = true
            gpsLocationPermission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
    }

    private fun startGpsMonitoring() {
        if (currentScreen != "camera" || demoMode || destroyed) return
        gpsLocationPermissionLaunched = false
        if (gpsSpeedMonitor == null) {
            gpsSpeedMonitor = GpsSpeedMonitor(applicationContext, ::publishGpsReading)
        }
        gpsSpeedMonitor?.start()
    }

    private fun stopGpsMonitoring() {
        gpsLocationPermissionLaunched = false
        gpsSpeedMonitor?.stop()
        gpsSpeedMonitor = null
        publishGpsStatus(if (currentScreen == "video" || demoMode) VIDEO_GPS_STATUS else "Tốc độ GPS: chưa xác định")
    }

    private fun publishGpsReading(reading: GpsSpeedReading) {
        if (currentScreen != "camera" || demoMode) return
        val message = if (reading.speedKmh == null) {
            val reason = when (reading.issue) {
                GpsSpeedIssue.NO_SIGNAL -> "chờ tín hiệu GPS"
                GpsSpeedIssue.NO_SPEED -> "chưa có vận tốc GPS"
                GpsSpeedIssue.POOR_ACCURACY -> "độ chính xác thấp"
                GpsSpeedIssue.STALE -> "dữ liệu GPS cũ"
                null -> "chưa xác định"
            }
            "Tốc độ GPS: chưa xác định · $reason"
        } else {
            val accuracy = reading.horizontalAccuracyMeters?.let { " · vị trí ±${it.roundToInt()} m" }.orEmpty()
            val speedAccuracy = reading.speedAccuracyKmh?.let { " · vận tốc ±${it.roundToInt()} km/h" }.orEmpty()
            val age = reading.ageMillis?.let { " · dữ liệu ${String.format(Locale.US, "%.1f", it / 1000.0)} s" }.orEmpty()
            "Tốc độ GPS: ${String.format(Locale.US, "%.1f", reading.speedKmh)} km/h$accuracy$speedAccuracy$age"
        }
        publishGpsStatus(message)
    }

    private fun publishGpsStatus(message: String) {
        latestGpsStatus = message
        mainHandler.post {
            if (::gpsSpeedText.isInitialized && currentScreen in setOf("camera", "video")) {
                gpsSpeedText.text = message
            }
        }
    }

    private fun setStatus(value: String) {
        if (::status.isInitialized) {
            val translated = when {
                value == "CAMERA OFF" -> "Camera đang dừng"
                value == "CAMERA ON" -> "Camera đang hoạt động"
                value == "CAMERA CONNECTING" -> "Đang kết nối camera…"
                value.startsWith("CAMERA ERROR") -> "Không thể mở camera"
                value == "MODEL LOADING" -> "Mô hình đang tải"
                value == "MODEL ERROR" -> "Không tải được mô hình"
                value == "TRAFFIC MODEL UNAVAILABLE" -> "Mô hình biển báo chưa khả dụng"
                value.startsWith("FRAME ERROR") -> "Lỗi xử lý khung hình"
                value == "VIDEO ERROR" -> "Không thể phân tích video"
                value == "VIDEO AI ON" || value == "TEST VIDEO" -> "Đang phân tích video"
                value == "VIDEO COMPLETE" -> "Đã phân tích xong video"
                value == "VIDEO PAUSED" -> "Đã tạm dừng phân tích video"
                value == "VIDEO REPLAY" -> "Đang phát lại video"
                value == "SOUND OFF" -> "Âm thanh đang tắt"
                value == "SOUND ON" -> "Âm thanh đang bật"
                value == "VIETNAMESE VOICE UNAVAILABLE" -> "Giọng tiếng Việt chưa khả dụng"
                else -> value
            }
            status.text = if (currentScreen == "camera" || currentScreen == "video") "THỬ NGHIỆM · $translated" else translated
            status.setTextColor(if (translated.contains("lỗi", true) || translated.contains("không thể", true)) Color.rgb(239, 68, 68) else if (translated.contains("hoạt động")) SUCCESS else MUTED)
        }
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(8, 3, 8, 3)
        maxLines = 2
    }

    private fun setContentViewWithInsets(view: View, left: Int, top: Int, right: Int, bottom: Int) {
        val density = resources.displayMetrics.density
        val baseLeft = (left * density).roundToInt()
        val baseTop = (top * density).roundToInt()
        val baseRight = (right * density).roundToInt()
        val baseBottom = (bottom * density).roundToInt()
        ViewCompat.setOnApplyWindowInsetsListener(view) { target, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            target.setPadding(baseLeft + safe.left, baseTop + safe.top, baseRight + safe.right, baseBottom + safe.bottom)
            insets
        }
        setContentView(view)
        ViewCompat.requestApplyInsets(view)
    }

    private fun gap(height: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, height) }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (currentScreen != "home") showDashboard() else super.onBackPressed()
    }

    override fun onPause() {
        invalidateVietnamSigns()
        stopGpsMonitoring()
        resumeCameraAfterPause = cameraRequested
        if (cameraRequested) stopCamera()
        videoWasPlayingBeforePause = demoMode && (demoVideo?.isPlaying == true)
        if (videoWasPlayingBeforePause) {
            demoVideo?.pause()
            stopVideoAnalysis()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if(::signSpeech.isInitialized) signSpeech.refreshIfUnavailable()
        if (resumeCameraAfterPause && !demoMode) {
            resumeCameraAfterPause = false
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        }
        if (videoWasPlayingBeforePause && demoMode && activeVideoUri != null) {
            videoWasPlayingBeforePause = false
            demoVideo?.start()
            startVideoAnalysis(activeVideoUri!!)
        }
        if (currentScreen == "camera" && !demoMode && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startGpsMonitoring()
        }
    }

    override fun onDestroy() {
        destroyed = true
        imageAnalysisRequestId++
        if (::analysisImageView.isInitialized) analysisImageView.clearResult()
        stopCamera()
        stopGpsMonitoring()
        stopVideoAnalysis()
        if (::signSpeech.isInitialized) signSpeech.close()
        cameraExecutor.execute {
            try {
                detector?.close()
                detector = null
                trafficInferenceCoordinator.close()
                vtsrImageRecognizer?.close()
                vtsrImageRecognizer = null
            } finally {
                // All snapshot writes have drained before the sign owner closes/recycles them.
                signExecutor.execute {
                    try {vietnamSignDetector?.close()}
                    finally {
                        vietnamSignDetector=null
                        videoSignBitmap?.recycle();videoSignBitmap=null
                    }
                }
                signExecutor.shutdown()
            }
        }
        cameraExecutor.shutdown()
        exportExecutor.shutdown()
        demoVideo?.stopPlayback()
        super.onDestroy()
    }
}

private data class OverlayDetection(
    val bounds: RectF,
    val label: String,
    val confidence: Float,
    val key: String = label,
    val expiresAtMs: Long = Long.MAX_VALUE,
)

private class DetectionOverlayView(context: android.content.Context) : View(context) {
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ACCENT
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.scaledDensity
        style = Paint.Style.FILL
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
    }
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6091822.toInt(); style = Paint.Style.FILL }
    private var detections: List<OverlayDetection> = emptyList()
    private var signDetections: List<OverlayDetection> = emptyList()
    private var rawSignDetections: List<OverlayDetection> = emptyList()
    private val displayedBounds = HashMap<String, RectF>()
    private var overlaysVisible = true
    @Volatile var lastDrawMs = 0.0
        private set

    fun setVisible(visible: Boolean) { overlaysVisible = visible; invalidate() }
    fun setDetections(value: List<OverlayDetection>) {
        detections = value.map { it.copy(bounds = RectF(it.bounds)) }
        if (value.isEmpty()) displayedBounds.clear()
        invalidate()
    }
    fun setSignDetections(value: List<OverlayDetection>) {
        signDetections = value.map { it.copy(bounds = RectF(it.bounds)) }
        value.minOfOrNull { it.expiresAtMs }?.let { expiry ->
            postInvalidateDelayed((expiry-SystemClock.elapsedRealtime()).coerceAtLeast(1))
        }
        invalidate()
    }
    fun setRawSignDetections(value: List<OverlayDetection>) {
        rawSignDetections=value.map {it.copy(bounds=RectF(it.bounds))}
        value.minOfOrNull {it.expiresAtMs}?.let { postInvalidateDelayed((it-SystemClock.elapsedRealtime()).coerceAtLeast(1)) }
        invalidate()
    }
    fun visibleSignCount(): Int = signDetections.count { !it.label.startsWith("RAW ? ") && it.expiresAtMs > SystemClock.elapsedRealtime() }
    fun clear() { setDetections(emptyList()); setSignDetections(emptyList());setRawSignDetections(emptyList()) }

    override fun onDraw(canvas: Canvas) {
        val started = System.nanoTime()
        super.onDraw(canvas)
        if (!overlaysVisible) {
            lastDrawMs = (System.nanoTime() - started) / 1_000_000.0
            return
        }
        val density = resources.displayMetrics.density
        val margin = 6f * density
        val visible = detections + (signDetections+rawSignDetections).filter { it.expiresAtMs > SystemClock.elapsedRealtime() }
        val activeKeys = visible.mapTo(HashSet(visible.size)) { it.key }
        displayedBounds.keys.retainAll(activeKeys)
        val captionRects = ArrayList<RectF>(visible.size)
        var continueInterpolation = false
        visible.sortedByDescending { it.confidence }.forEach { detection ->
            val target = RectF(detection.bounds)
            val from = displayedBounds[detection.key]
            val rect = if (from == null) {
                RectF(target)
            } else {
                val next = RectF(
                    from.left + (target.left - from.left) * INTERPOLATION_ALPHA,
                    from.top + (target.top - from.top) * INTERPOLATION_ALPHA,
                    from.right + (target.right - from.right) * INTERPOLATION_ALPHA,
                    from.bottom + (target.bottom - from.bottom) * INTERPOLATION_ALPHA,
                )
                if (maxOf(
                        kotlin.math.abs(target.left - next.left),
                        kotlin.math.abs(target.top - next.top),
                        kotlin.math.abs(target.right - next.right),
                        kotlin.math.abs(target.bottom - next.bottom),
                    ) > 0.7f
                ) continueInterpolation = true
                else next.set(target)
                next
            }
            displayedBounds[detection.key] = RectF(rect)
            rect.intersect(0f, 0f, width.toFloat(), height.toFloat())
            if (rect.isEmpty) return@forEach
            val fontMetrics = textPaint.fontMetrics
            val captionHeight = fontMetrics.descent - fontMetrics.ascent + margin * 2
            val maxTextWidth = (width - margin * 2).coerceAtLeast(0f)
            val rawCaption = "${detection.label} ${(detection.confidence * 100).roundToInt()}%"
            var caption = rawCaption
            while (caption.isNotEmpty() && textPaint.measureText(caption) > maxTextWidth) {
                caption = caption.dropLast(1)
            }
            if (caption.length < rawCaption.length && caption.isNotEmpty()) caption = "${caption.dropLast(1)}…"
            val captionWidth = (textPaint.measureText(caption) + margin * 2).coerceAtMost(width.toFloat())
            val left = rect.left.coerceIn(0f, (width - captionWidth).coerceAtLeast(0f))
            val maxTop = (height - captionHeight).coerceAtLeast(0f)
            val preferredTop = rect.top - captionHeight - 2f * density
            val options = floatArrayOf(preferredTop, rect.bottom + 2f * density, rect.top + margin)
            var captionTop = options.first().coerceIn(0f, maxTop)
            for (option in options) {
                val top = option.coerceIn(0f, maxTop)
                val candidate = RectF(left, top, left + captionWidth, top + captionHeight)
                if (captionRects.none { RectF.intersects(it, candidate) }) {
                    captionTop = top
                    break
                }
            }
            val captionRect = RectF(left, captionTop, left + captionWidth, captionTop + captionHeight)
            captionRects += captionRect
            val corner = minOf(rect.width(), rect.height(), 60f * density) / 2f
            boxPaint.color=if(detection.key.startsWith("raw:")) Color.YELLOW else ACCENT
            drawCornerFrame(canvas, rect, corner)
            canvas.drawRoundRect(captionRect, 5f * density, 5f * density, backgroundPaint)
            canvas.drawText(caption, left + margin, captionTop + margin - fontMetrics.ascent, textPaint)
        }
        if (continueInterpolation) postInvalidateOnAnimation()
        lastDrawMs = (System.nanoTime() - started) / 1_000_000.0
    }

    private fun drawCornerFrame(canvas: Canvas, rect: RectF, corner: Float) {
        canvas.drawLine(rect.left, rect.top, rect.left + corner, rect.top, boxPaint)
        canvas.drawLine(rect.left, rect.top, rect.left, rect.top + corner, boxPaint)
        canvas.drawLine(rect.right - corner, rect.top, rect.right, rect.top, boxPaint)
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + corner, boxPaint)
        canvas.drawLine(rect.left, rect.bottom - corner, rect.left, rect.bottom, boxPaint)
        canvas.drawLine(rect.left, rect.bottom, rect.left + corner, rect.bottom, boxPaint)
        canvas.drawLine(rect.right - corner, rect.bottom, rect.right, rect.bottom, boxPaint)
        canvas.drawLine(rect.right, rect.bottom - corner, rect.right, rect.bottom, boxPaint)
    }

    private companion object {
        const val INTERPOLATION_ALPHA = 0.38f
    }
}

private fun Double.oneDecimal(): String = String.format(Locale.US, "%.1f", this)

private val VEHICLE_CLASSES = setOf(1, 2, 3, 5, 7)
private const val MAX_SIGN_IMAGE_DIMENSION = 2048
private const val VIDEO_SAMPLE_INTERVAL_MS = 100L
private const val SEEK_RESET_THRESHOLD_MS = 1200L
private const val MAX_VIDEO_LATENCY_SAMPLES = 10000
private const val MAX_VIDEO_OVERLAY_AGE_MS = 250L
private const val VIDEO_GPS_STATUS = "Tốc độ GPS: không áp dụng cho video MP4 đã quay"
private const val HUD_CONTROLS_TIMEOUT_MS = 4500L
