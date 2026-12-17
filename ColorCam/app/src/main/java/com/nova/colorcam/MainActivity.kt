package com.nova.colorcam

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.CaptureRequest
import android.location.Location
import android.location.LocationManager
import android.media.MediaActionSound
import android.net.Uri
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.*
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    enum class Mode { PHOTO, VIDEO, PRO, NIGHT }
    data class Lens(val id: String, val equiv: Float, val area: Long)
    data class VidOpt(val label: String, val q: Quality, val fps: Int)

    private val YELLOW = 0xFFFFC83D.toInt()
    private val WHITE = 0xFFFFFFFF.toInt()

    // views
    private lateinit var preview: PreviewView
    private lateinit var frozen: ImageView
    private lateinit var grid: View
    private lateinit var thumb: ImageView
    private lateinit var shutter: View
    private lateinit var tFlash: TextView
    private lateinit var tTimer: TextView
    private lateinit var tRatio: TextView
    private lateinit var tRes: TextView
    private lateinit var tGrid: TextView
    private lateinit var tExt: TextView
    private lateinit var tLook: TextView
    private lateinit var tNight: TextView
    private lateinit var recTime: TextView
    private lateinit var countdown: TextView
    private lateinit var cUw: TextView
    private lateinit var cMain: TextView
    private lateinit var cTele: TextView
    private lateinit var mVideo: TextView
    private lateinit var mPhoto: TextView
    private lateinit var mPro: TextView
    private lateinit var mNight: TextView
    private lateinit var proPanel: View
    private lateinit var tabs: List<TextView>
    private lateinit var pSeek: SeekBar
    private lateinit var pVal: TextView

    // camera
    private lateinit var provider: ProcessCameraProvider
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var extMgr: ExtensionsManager? = null
    private val sound = MediaActionSound()

    // state
    private var mode = Mode.PHOTO
    private var backFacing = true
    private var flashMode = ImageCapture.FLASH_MODE_OFF
    private var torchOn = false
    private var timerSec = 0
    private var ratio169 = false
    private var gridOn = false
    private var vidIdx = 0
    private var extMode = ExtensionMode.NONE
    private val availExt = mutableListOf(ExtensionMode.NONE)
    private var countTimer: CountDownTimer? = null
    private var lastUri: Uri? = null
    private var lastIsVideo = false

    // looks / night / transition
    private val looks = listOf("Std", "Natural", "Vivid", "B&W")
    private var lookIdx = 0
    private val nightSecs = listOf(1, 2, 4, 6)
    private var nightIdx = 2
    private var nightBusy = false
    private var nightTimer: CountDownTimer? = null
    @Volatile private var lastAeExposure = 33_333_333L
    @Volatile private var lastAeIso = 400
    private var pendingScale = 1f
    private val saveExec = Executors.newSingleThreadExecutor()
    private val aeCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastAeExposure = it }
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastAeIso = it }
        }
    }

    private val vidOptions = listOf(
        VidOpt("FHD 30", Quality.FHD, 30), VidOpt("FHD 60", Quality.FHD, 60),
        VidOpt("4K 30", Quality.UHD, 30), VidOpt("4K 60", Quality.UHD, 60),
        VidOpt("HD 30", Quality.HD, 30))

    // lenses
    private var main: Lens? = null
    private var uw: Lens? = null
    private var tele: Lens? = null
    private var cur: Lens? = null
    private var base = 1f
    private var logicalMin = 1f

    // pro
    private var proTab = 0
    private var proIso: Int? = null
    private var proShutter: Long? = null
    private var proFocus: Float? = null
    private var wbIdx = 0
    private val wbModes = listOf(
        "Auto" to CaptureRequest.CONTROL_AWB_MODE_AUTO,
        "Sunny" to CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
        "Cloudy" to CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
        "Lamp" to CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
        "Fluorescent" to CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT)

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { r ->
        if (r[Manifest.permission.CAMERA] == true || hasPerm(Manifest.permission.CAMERA)) startCamera()
        else toast("Camera permission needed")
    }

    private fun hasPerm(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    // =====================================================================
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        preview = findViewById(R.id.preview)
        preview.scaleType = PreviewView.ScaleType.FIT_CENTER
        frozen = findViewById(R.id.frozen)
        grid = findViewById(R.id.grid)
        thumb = findViewById(R.id.thumb)
        shutter = findViewById(R.id.shutter)
        tFlash = findViewById(R.id.t_flash); tTimer = findViewById(R.id.t_timer)
        tRatio = findViewById(R.id.t_ratio); tRes = findViewById(R.id.t_res)
        tGrid = findViewById(R.id.t_grid); tExt = findViewById(R.id.t_ext)
        tLook = findViewById(R.id.t_look); tNight = findViewById(R.id.t_night)
        recTime = findViewById(R.id.rec_time); countdown = findViewById(R.id.countdown)
        cUw = findViewById(R.id.c_uw); cMain = findViewById(R.id.c_main); cTele = findViewById(R.id.c_tele)
        mVideo = findViewById(R.id.m_video); mPhoto = findViewById(R.id.m_photo); mPro = findViewById(R.id.m_pro)
        mNight = findViewById(R.id.m_night)
        proPanel = findViewById(R.id.pro_panel)
        pSeek = findViewById(R.id.p_seek); pVal = findViewById(R.id.p_val)
        tabs = listOf(R.id.p_ev, R.id.p_iso, R.id.p_ss, R.id.p_mf, R.id.p_wb).map { findViewById<TextView>(it) }

        sound.load(MediaActionSound.SHUTTER_CLICK)
        sound.load(MediaActionSound.START_VIDEO_RECORDING)
        sound.load(MediaActionSound.STOP_VIDEO_RECORDING)

        shutter.setOnClickListener { onShutter() }
        findViewById<View>(R.id.flip).setOnClickListener {
            if (recording != null) return@setOnClickListener
            backFacing = !backFacing
            findViewById<View>(R.id.chips).visibility = if (backFacing) View.VISIBLE else View.GONE
            cur = if (backFacing) main else null
            base = if (backFacing) 1f else 1f
            rebind(1f, true)
        }
        thumb.setOnClickListener {
            val u = lastUri ?: return@setOnClickListener
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, if (lastIsVideo) "video/*" else "image/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }

        tFlash.setOnClickListener { onFlash() }
        tTimer.setOnClickListener {
            timerSec = when (timerSec) { 0 -> 3; 3 -> 10; else -> 0 }
            tTimer.text = if (timerSec == 0) "⏱ Off" else "⏱ ${timerSec}s"
        }
        tRatio.setOnClickListener {
            ratio169 = !ratio169
            tRatio.text = if (ratio169) "16:9" else "4:3"
            rebind(currentZoom(), false)
        }
        tRes.setOnClickListener {
            if (recording != null) return@setOnClickListener
            vidIdx = (vidIdx + 1) % vidOptions.size
            tRes.text = vidOptions[vidIdx].label
            rebind(currentZoom(), false)
        }
        tGrid.setOnClickListener {
            gridOn = !gridOn
            grid.visibility = if (gridOn) View.VISIBLE else View.GONE
            tGrid.setTextColor(if (gridOn) YELLOW else WHITE)
        }
        tExt.setOnClickListener {
            val i = availExt.indexOf(extMode)
            extMode = availExt[(i + 1) % availExt.size]
            tExt.text = when (extMode) { ExtensionMode.HDR -> "HDR"; ExtensionMode.NIGHT -> "NIGHT"; else -> "AUTO" }
            rebind(currentZoom(), true)
        }

        cUw.setOnClickListener { selectUltrawide() }
        cMain.setOnClickListener { selectMain() }
        cTele.setOnClickListener { selectTele() }

        mVideo.setOnClickListener { setMode(Mode.VIDEO) }
        mPhoto.setOnClickListener { setMode(Mode.PHOTO) }
        mPro.setOnClickListener { setMode(Mode.PRO) }
        mNight.setOnClickListener { setMode(Mode.NIGHT) }
        tLook.setOnClickListener {
            lookIdx = (lookIdx + 1) % looks.size
            tLook.text = looks[lookIdx]
        }
        tNight.setOnClickListener {
            if (nightBusy) return@setOnClickListener
            nightIdx = (nightIdx + 1) % nightSecs.size
            tNight.text = "Night ${nightSecs[nightIdx]}s"
        }
        setupPro()
        styleModes()

        preview.previewStreamState.observe(this) {
            if (it == PreviewView.StreamState.STREAMING && frozen.visibility == View.VISIBLE) {
                frozen.animate().alpha(0f).setDuration(200)
                    .withEndAction { frozen.visibility = View.GONE; frozen.scaleX = 1f; frozen.scaleY = 1f }.start()
            }
        }
        setupGestures()

        if (hasPerm(Manifest.permission.CAMERA)) startCamera()
        else permLauncher.launch(arrayOf(Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event?.repeatCount == 0) onShutter()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        recording?.stop()
        sound.release()
    }

    // =====================================================================
    // Lens discovery
    private fun discoverLenses() {
        val backs = provider.availableCameraInfos.mapNotNull { info ->
            val c2 = Camera2CameraInfo.from(info)
            if (c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
                != CameraCharacteristics.LENS_FACING_BACK) return@mapNotNull null
            val f = c2.getCameraCharacteristic(
                CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                ?: return@mapNotNull null
            val sz = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                ?: return@mapNotNull null
            val px = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            Lens(c2.cameraId, f * 43.27f / hypot(sz.width, sz.height),
                (px?.width ?: 0).toLong() * (px?.height ?: 0))
        }
        main = backs.maxByOrNull { it.area }
        val m = main
        if (m != null) {
            uw = backs.filter { it.equiv / m.equiv < 0.8f && it.area > 4_000_000 }.minByOrNull { it.equiv }
            tele = backs.filter { it.equiv / m.equiv > 1.8f && it.area > 4_000_000 }.maxByOrNull { it.equiv }
        }
        toast("Back lenses found: ${backs.size}" +
            (if (uw != null) " (ultrawide ✓)" else "") + (if (tele != null) " (tele ✓)" else ""))
    }

    private fun ratio(l: Lens?): Float {
        val m = main ?: return 1f
        return if (l == null) 1f else l.equiv / m.equiv
    }

    private fun startCamera() {
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            provider = fut.get()
            discoverLenses()
            cur = main
            val ef = ExtensionsManager.getInstanceAsync(this, provider)
            ef.addListener({
                try {
                    extMgr = ef.get()
                    for (m in listOf(ExtensionMode.HDR, ExtensionMode.NIGHT))
                        if (extMgr!!.isExtensionAvailable(CameraSelector.DEFAULT_BACK_CAMERA, m)) availExt.add(m)
                    if (availExt.size > 1) tExt.visibility = View.VISIBLE
                } catch (_: Exception) {}
            }, ContextCompat.getMainExecutor(this))
            rebind(1f, false)
        }, ContextCompat.getMainExecutor(this))
    }

    // =====================================================================
    // Binding
    private fun buildSelector(): CameraSelector {
        val sb = CameraSelector.Builder().requireLensFacing(
            if (backFacing) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT)
        val l = cur
        if (backFacing && l != null) sb.addCameraFilter { list ->
            list.filter { Camera2CameraInfo.from(it).cameraId == l.id }
        }
        var s = sb.build()
        val em = extMgr
        if (mode != Mode.VIDEO && extMode != ExtensionMode.NONE && em != null
            && em.isExtensionAvailable(s, extMode)) s = em.getExtensionEnabledCameraSelector(s, extMode)
        return s
    }

    private fun freezeFrame() {
        val bmp = preview.bitmap
        if (bmp != null) {
            frozen.animate().cancel()
            frozen.setImageBitmap(bmp)
            frozen.alpha = 1f; frozen.scaleX = 1f; frozen.scaleY = 1f
            frozen.visibility = View.VISIBLE
            // pre-scale the old frame toward the new field of view while the new lens opens
            val s = pendingScale.coerceIn(0.4f, 2.5f)
            if (abs(s - 1f) > 0.02f) frozen.animate().scaleX(s).scaleY(s).setDuration(260).start()
        }
        pendingScale = 1f
    }

    private fun currentZoom() = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f

    private fun rebind(zoom: Float, smooth: Boolean) {
        if (!::provider.isInitialized) return
        if (smooth) freezeFrame()
        val selector = buildSelector()
        val aspect = if (mode == Mode.VIDEO || ratio169) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3

        val pb = Preview.Builder().setTargetAspectRatio(aspect)
        if (mode == Mode.VIDEO)
            Camera2Interop.Extender(pb).setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        else
            Camera2Interop.Extender(pb).setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        Camera2Interop.Extender(pb).setSessionCaptureCallback(aeCb)
        val prev = pb.build().also { it.setSurfaceProvider(preview.surfaceProvider) }

        try {
            provider.unbindAll()
            imageCapture = null; videoCapture = null
            val cam: Camera
            if (mode == Mode.VIDEO) {
                val v = vidOptions[vidIdx]
                val recorder = Recorder.Builder().setQualitySelector(
                    QualitySelector.from(v.q, FallbackStrategy.lowerQualityOrHigherThan(v.q))).build()
                val vb = VideoCapture.Builder(recorder).setTargetFrameRate(Range(v.fps, v.fps))
                Camera2Interop.Extender(vb).setCaptureRequestOption(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                val vc = vb.build()
                videoCapture = vc
                cam = provider.bindToLifecycle(this, selector, prev, vc)
                cam.cameraControl.enableTorch(torchOn)
            } else {
                val ib = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setFlashMode(if (mode == Mode.NIGHT) ImageCapture.FLASH_MODE_OFF else flashMode)
                    .setTargetAspectRatio(aspect)
                Camera2Interop.Extender(ib)
                    .setCaptureRequestOption(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                        CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                    .setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE,
                        CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                    .setCaptureRequestOption(CaptureRequest.EDGE_MODE,
                        CaptureRequest.EDGE_MODE_HIGH_QUALITY)
                val ic = ib.build()
                imageCapture = ic
                cam = provider.bindToLifecycle(this, selector, prev, ic)
            }
            camera = cam
            logicalMin = cam.cameraInfo.zoomState.value?.minZoomRatio ?: 1f
            if (zoom != 1f) cam.cameraControl.setZoomRatio(zoom)
            cam.cameraInfo.zoomState.removeObservers(this)
            cam.cameraInfo.zoomState.observe(this) { updateChips(it.zoomRatio) }
            updateChipVisibility()
            applyPro()
            if (mode == Mode.PRO) showProTab(proTab)
        } catch (e: Exception) {
            toast("Camera error: ${e.message}")
        }
    }

    private fun bindLens(lens: Lens?, zoom: Float) {
        val oldShown = base * currentZoom()
        cur = lens
        base = ratio(lens)
        pendingScale = if (oldShown > 0f) (base * zoom) / oldShown else 1f
        rebind(zoom, true)
    }

    // =====================================================================
    // Lens selection
    private fun logicalUltrawide() = cur == main && logicalMin < 0.99f

    private fun selectUltrawide() {
        if (recording != null && cur != main) return
        when {
            logicalUltrawide() -> animateZoom(logicalMin)
            cur != null && cur == uw -> animateZoom(1f)
            uw != null && recording == null -> bindLens(uw, 1f)
        }
    }

    private fun selectMain() {
        if (cur == main) animateZoom(1f) else if (recording == null) bindLens(main, 1f)
    }

    private fun selectTele() {
        val t = tele
        when {
            t != null -> if (cur == t) animateZoom(1f) else if (recording == null) bindLens(t, 1f)
            cur == main -> animateZoom(2f)
            recording == null -> bindLens(main, 2f)
        }
    }

    private fun animateZoom(to: Float) {
        val cam = camera ?: return
        val st = cam.cameraInfo.zoomState.value ?: return
        val target = to.coerceIn(st.minZoomRatio, st.maxZoomRatio)
        ValueAnimator.ofFloat(st.zoomRatio, target).apply {
            duration = 280
            addUpdateListener { cam.cameraControl.setZoomRatio(it.animatedValue as Float) }
            start()
        }
    }

    private fun fmt(r: Float) = "%.1f".format(r).trimEnd('0').trimEnd('.')

    private fun updateChipVisibility() {
        cUw.visibility = if (backFacing && (uw != null || logicalMin < 0.99f)) View.VISIBLE else View.GONE
    }

    private fun updateChips(zoom: Float) {
        val shown = base * zoom
        val uwLabel = if (logicalMin < 0.99f) fmt(logicalMin) else if (uw != null) fmt(ratio(uw)) else "0.5"
        val teleLabel = (if (tele != null) ratio(tele) else 2f).roundToInt().toString()
        cUw.text = if (shown < 0.95f) fmt(shown) else uwLabel
        cMain.text = if (shown in 0.95f..1.6f && abs(shown - 1f) > 0.05f) fmt(shown) else "1"
        cTele.text = if (shown > 1.6f) fmt(shown) else teleLabel
        cUw.setTextColor(if (shown < 0.95f) YELLOW else WHITE)
        cMain.setTextColor(if (shown in 0.95f..1.6f) YELLOW else WHITE)
        cTele.setTextColor(if (shown > 1.6f) YELLOW else WHITE)
    }

    // =====================================================================
    // Modes & UI
    private fun styleModes() {
        mVideo.setTextColor(if (mode == Mode.VIDEO) YELLOW else WHITE)
        mPhoto.setTextColor(if (mode == Mode.PHOTO) YELLOW else WHITE)
        mPro.setTextColor(if (mode == Mode.PRO) YELLOW else WHITE)
        mNight.setTextColor(if (mode == Mode.NIGHT) YELLOW else WHITE)
        proPanel.visibility = if (mode == Mode.PRO) View.VISIBLE else View.GONE
        tRatio.visibility = if (mode == Mode.VIDEO) View.GONE else View.VISIBLE
        tRes.visibility = if (mode == Mode.VIDEO) View.VISIBLE else View.GONE
        tRes.text = vidOptions[vidIdx].label
        tNight.visibility = if (mode == Mode.NIGHT) View.VISIBLE else View.GONE
        tNight.text = "Night ${nightSecs[nightIdx]}s"
        tFlash.visibility = if (mode == Mode.NIGHT) View.GONE else View.VISIBLE
        tLook.visibility = if (mode == Mode.VIDEO) View.GONE else View.VISIBLE
        tLook.text = looks[lookIdx]
        shutter.setBackgroundResource(if (mode == Mode.VIDEO) R.drawable.shutter_video else R.drawable.shutter)
        onFlashLabel()
    }

    private fun setMode(m: Mode) {
        if (recording != null || m == mode) return
        mode = m
        if (m != Mode.PRO) { proIso = null; proShutter = null; proFocus = null; wbIdx = 0 }
        styleModes()
        rebind(currentZoom(), true)
    }

    private fun onFlashLabel() {
        tFlash.text = if (mode == Mode.VIDEO) (if (torchOn) "⚡ On" else "⚡ Off")
        else "⚡ " + when (flashMode) {
            ImageCapture.FLASH_MODE_AUTO -> "Auto"; ImageCapture.FLASH_MODE_ON -> "On"; else -> "Off" }
    }

    private fun onFlash() {
        if (mode == Mode.VIDEO) {
            torchOn = !torchOn
            camera?.cameraControl?.enableTorch(torchOn)
        } else {
            flashMode = when (flashMode) {
                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                else -> ImageCapture.FLASH_MODE_OFF
            }
            imageCapture?.flashMode = flashMode
        }
        onFlashLabel()
    }

    // =====================================================================
    // Gestures
    private fun setupGestures() {
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val cam = camera ?: return true
                val z = cam.cameraInfo.zoomState.value ?: return true
                cam.cameraControl.setZoomRatio(
                    (z.zoomRatio * d.scaleFactor).coerceIn(z.minZoomRatio, z.maxZoomRatio))
                return true
            }
        })
        preview.setOnTouchListener { v, ev ->
            scale.onTouchEvent(ev)
            if (ev.action == MotionEvent.ACTION_UP && !scale.isInProgress && ev.pointerCount == 1) {
                val pt = preview.meteringPointFactory.createPoint(ev.x, ev.y)
                camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(pt).build())
                v.performClick()
            }
            true
        }
    }

    // =====================================================================
    // Pro mode
    private fun <T> chr(key: CameraCharacteristics.Key<T>): T? =
        camera?.let { Camera2CameraInfo.from(it.cameraInfo).getCameraCharacteristic(key) }

    private fun lerpLog(a: Double, b: Double, p: Int) = a * (b / a).pow(p / 100.0)
    private fun logProg(a: Double, b: Double, v: Double) =
        (100.0 * Math.log(v / a) / Math.log(b / a)).roundToInt().coerceIn(0, 100)

    private fun setupPro() {
        tabs.forEachIndexed { i, tv ->
            tv.setOnClickListener {
                if (i == 4 && proTab == 4) cycleWb() else showProTab(i)
            }
        }
        findViewById<TextView>(R.id.p_auto).setOnClickListener { resetProTab() }
        pSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onProProgress(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

    private fun showProTab(i: Int) {
        proTab = i
        tabs.forEachIndexed { idx, tv -> tv.setTextColor(if (idx == i) YELLOW else WHITE) }
        pSeek.visibility = if (i == 4) View.GONE else View.VISIBLE
        val cam = camera
        when (i) {
            0 -> {
                val st = cam?.cameraInfo?.exposureState
                val r = st?.exposureCompensationRange
                if (st != null && r != null) {
                    pSeek.max = r.upper - r.lower
                    pSeek.progress = st.exposureCompensationIndex - r.lower
                    pVal.text = "EV " + "%.1f".format(st.exposureCompensationIndex * st.exposureCompensationStep.toFloat())
                }
            }
            1 -> {
                pSeek.max = 100
                val r = chr(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                val v = proIso
                if (r != null && v != null) { pSeek.progress = logProg(r.lower.toDouble(), r.upper.toDouble(), v.toDouble()); pVal.text = "ISO $v" }
                else { pSeek.progress = 0; pVal.text = "ISO Auto" }
            }
            2 -> {
                pSeek.max = 100
                val r = chr(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                val v = proShutter
                if (r != null && v != null) {
                    val hi = min(r.upper, 1_000_000_000L).toDouble()
                    pSeek.progress = logProg(r.lower.toDouble(), hi, v.toDouble()); pVal.text = "Shutter " + fmtShutter(v)
                } else { pSeek.progress = 0; pVal.text = "Shutter Auto" }
            }
            3 -> {
                pSeek.max = 100
                val d = chr(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                val f = proFocus
                if (f != null && d > 0f) { pSeek.progress = (f / d * 100).roundToInt(); pVal.text = "Focus manual" }
                else { pSeek.progress = 0; pVal.text = "Focus Auto" }
            }
            4 -> pVal.text = "WB " + wbModes[wbIdx].first + "  (tap WB to change)"
        }
    }

    private fun fmtShutter(ns: Long) =
        if (ns >= 500_000_000L) "%.1fs".format(ns / 1e9) else "1/" + (1e9 / ns).roundToInt()

    private fun onProProgress(p: Int) {
        val cam = camera ?: return
        when (proTab) {
            0 -> {
                val st = cam.cameraInfo.exposureState
                val r = st.exposureCompensationRange
                val idx = r.lower + p
                cam.cameraControl.setExposureCompensationIndex(idx)
                pVal.text = "EV " + "%.1f".format(idx * st.exposureCompensationStep.toFloat())
            }
            1 -> {
                val r = chr(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: return
                proIso = lerpLog(r.lower.toDouble(), r.upper.toDouble(), p).roundToInt()
                pVal.text = "ISO $proIso"; applyPro()
            }
            2 -> {
                val r = chr(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: return
                val hi = min(r.upper, 1_000_000_000L).toDouble()
                proShutter = lerpLog(r.lower.toDouble(), hi, p).toLong()
                pVal.text = "Shutter " + fmtShutter(proShutter!!); applyPro()
            }
            3 -> {
                val d = chr(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: return
                proFocus = d * p / 100f
                pVal.text = if (p == 0) "Focus ∞" else "Focus %.1f diopters".format(proFocus)
                applyPro()
            }
        }
    }

    private fun cycleWb() {
        wbIdx = (wbIdx + 1) % wbModes.size
        showProTab(4); applyPro()
    }

    private fun resetProTab() {
        when (proTab) {
            0 -> camera?.cameraControl?.setExposureCompensationIndex(0)
            1 -> proIso = null
            2 -> proShutter = null
            3 -> proFocus = null
            4 -> wbIdx = 0
        }
        applyPro(); showProTab(proTab)
    }

    private fun applyPro() {
        val cam = camera ?: return
        val b = CaptureRequestOptions.Builder()
        if (mode == Mode.PRO) {
            if (proIso != null || proShutter != null) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, proIso ?: 100)
                b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, proShutter ?: 16_666_667L)
            }
            if (proFocus != null) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, proFocus!!)
            }
            b.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, wbModes[wbIdx].second)
        }
        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(b.build())
    }

    // =====================================================================
    // Capture
    private fun onShutter() {
        if (nightBusy) return
        if (mode == Mode.VIDEO && recording != null) { toggleRecord(); return }
        if (countTimer != null) { countTimer?.cancel(); countTimer = null; countdown.visibility = View.GONE; return }
        val go = { if (mode == Mode.VIDEO) toggleRecord() else takePhoto() }
        if (timerSec > 0) {
            countdown.visibility = View.VISIBLE
            countTimer = object : CountDownTimer(timerSec * 1000L, 1000) {
                override fun onTick(ms: Long) { countdown.text = ((ms + 999) / 1000).toString() }
                override fun onFinish() { countdown.visibility = View.GONE; countTimer = null; go() }
            }.start()
        } else go()
    }

    @SuppressLint("MissingPermission")
    private fun lastLocation(): Location? {
        if (!hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) return null
        return try {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
        } catch (_: Exception) { null }
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())

    private fun takePhoto() {
        val ic = imageCapture ?: return
        val night = mode == Mode.NIGHT
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ColorCam_${stamp()}")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ColorCam")
        }
        val meta = ImageCapture.Metadata().apply {
            isReversedHorizontal = !backFacing
            location = lastLocation()
        }
        val opts = ImageCapture.OutputFileOptions.Builder(
            contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            .setMetadata(meta).build()
        if (night) startNightExposure()
        sound.play(MediaActionSound.SHUTTER_CLICK)
        ic.takePicture(opts, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    if (night) endNightExposure()
                    r.savedUri?.let { applyLook(it) }
                }
                override fun onError(e: ImageCaptureException) {
                    if (night) endNightExposure()
                    toast("Failed: ${e.message}")
                }
            })
    }

    // ---------- Night: one long exposure ----------
    private fun startNightExposure() {
        val cam = camera ?: return
        val tR = chr(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: return
        val iR = chr(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: return
        // what auto-exposure currently wants (time x ISO), aim ~1 stop brighter
        val product = max(lastAeExposure, 1L).toDouble() * max(lastAeIso, iR.lower)
        val want = (nightSecs[nightIdx] * 1_000_000_000L).coerceIn(tR.lower, tR.upper)
        // don't overexpose bright scenes: longest time that still fits at the lowest ISO
        val brightMax = (product * 2.0 / iR.lower).toLong()
        val t = min(want, max(brightMax, tR.lower))
        val iso = (product * 2.0 / t).roundToInt().coerceIn(iR.lower, iR.upper)
        val b = CaptureRequestOptions.Builder()
        b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
        b.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, t)
        b.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(b.build())
        nightBusy = true
        countdown.textSize = 30f
        countdown.visibility = View.VISIBLE
        nightTimer = object : CountDownTimer(max(t / 1_000_000L, 200L), 100) {
            override fun onTick(ms: Long) { countdown.text = "Hold still\n%.1fs".format(ms / 1000f) }
            override fun onFinish() { countdown.text = "Processing…" }
        }.start()
    }

    private fun endNightExposure() {
        nightTimer?.cancel(); nightTimer = null
        nightBusy = false
        countdown.visibility = View.GONE
        countdown.textSize = 96f
        applyPro()   // clears the manual exposure override (empty options outside PRO)
    }

    // ---------- Looks (post-process colour grade) ----------
    private fun lookMatrix(i: Int): ColorMatrix? {
        fun grade(sat: Float, c: Float, r: Float, g: Float, bl: Float): ColorMatrix {
            val m = ColorMatrix(); m.setSaturation(sat)
            val t = 127.5f * (1f - c)
            m.postConcat(ColorMatrix(floatArrayOf(
                c * r, 0f, 0f, 0f, t,
                0f, c * g, 0f, 0f, t,
                0f, 0f, c * bl, 0f, t,
                0f, 0f, 0f, 1f, 0f)))
            return m
        }
        return when (i) {
            1 -> grade(0.90f, 1.06f, 1.015f, 1.0f, 0.985f)  // Natural: calmer colour, gentle contrast
            2 -> grade(1.25f, 1.08f, 1.0f, 1.0f, 1.0f)      // Vivid
            3 -> grade(0.0f, 1.12f, 1.0f, 1.0f, 1.0f)       // B&W
            else -> null
        }
    }

    private val exifTags = listOf(
        ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP)

    private fun applyLook(uri: Uri) {
        val cm = lookMatrix(lookIdx)
        if (cm == null) { setThumb(uri, false); return }
        saveExec.execute {
            try {
                val saved = HashMap<String, String>()
                contentResolver.openInputStream(uri)?.use { ins ->
                    val ex = ExifInterface(ins)
                    for (t in exifTags) ex.getAttribute(t)?.let { saved[t] = it }
                }
                val src = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    ?: return@execute
                val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                Canvas(out).drawBitmap(src, 0f, 0f,
                    Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
                src.recycle()
                contentResolver.openOutputStream(uri, "wt")?.use {
                    out.compress(Bitmap.CompressFormat.JPEG, 97, it)
                }
                out.recycle()
                contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                    val ex = ExifInterface(pfd.fileDescriptor)
                    for ((k, v) in saved) ex.setAttribute(k, v)
                    ex.saveAttributes()
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Look failed: ${e.message}") }
            }
            runOnUiThread { setThumb(uri, false) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun toggleRecord() {
        val rec = recording
        if (rec != null) { rec.stop(); return }
        val vc = videoCapture ?: return
        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ColorCam_${stamp()}")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/ColorCam")
        }
        val out = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(cv).build()
        var pr = vc.output.prepareRecording(this, out)
        if (hasPerm(Manifest.permission.RECORD_AUDIO)) pr = pr.withAudioEnabled()
        recording = pr.start(ContextCompat.getMainExecutor(this)) { ev ->
            when (ev) {
                is VideoRecordEvent.Start -> {
                    sound.play(MediaActionSound.START_VIDEO_RECORDING)
                    shutter.setBackgroundResource(R.drawable.shutter_rec)
                    recTime.visibility = View.VISIBLE
                }
                is VideoRecordEvent.Status -> {
                    val s = ev.recordingStats.recordedDurationNanos / 1_000_000_000L
                    recTime.text = "● %02d:%02d".format(s / 60, s % 60)
                }
                is VideoRecordEvent.Finalize -> {
                    sound.play(MediaActionSound.STOP_VIDEO_RECORDING)
                    recording = null
                    recTime.visibility = View.GONE
                    shutter.setBackgroundResource(R.drawable.shutter_video)
                    if (ev.hasError()) toast("Recording error ${ev.error}")
                    else setThumb(ev.outputResults.outputUri, true)
                }
                else -> {}
            }
        }
    }

    private fun setThumb(uri: Uri, video: Boolean) {
        lastUri = uri; lastIsVideo = video
        try { thumb.setImageBitmap(contentResolver.loadThumbnail(uri, Size(200, 200), null)) }
        catch (_: Exception) {}
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
