package be.tomtech.remassist

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import be.tomtech.remassist.core.Camera
import be.tomtech.remassist.core.CollisionWarning
import be.tomtech.remassist.core.LeadTracker
import be.tomtech.remassist.core.Level
import be.tomtech.remassist.core.PlateVote
import be.tomtech.remassist.core.Region
import be.tomtech.remassist.core.Sensitivity
import be.tomtech.remassist.core.Sign
import be.tomtech.remassist.core.SignType
import be.tomtech.remassist.core.SignVote
import be.tomtech.remassist.core.SpeedLimit
import java.io.File
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var settings: Settings
    private lateinit var sensors: EgoSensors
    private lateinit var preview: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var alarm: Alarm
    private val executor = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var camera: androidx.camera.core.Camera? = null
    private var sensorsOn = false

    // Alles hieronder wordt enkel op de analysethread gebruikt.
    private var detector: Detector? = null
    private var plates: PlateReader? = null
    private val vote = PlateVote()
    private var lastPlate = 0L
    private var signReader: SignReader? = null
    private val signVote = SignVote()
    private val speedLimit = SpeedLimit()
    private var lastSigns = 0L
    private var lastDrive = 0L
    private val tracker = LeadTracker()
    private val warning = CollisionWarning()
    private var pixels = ByteArray(0)
    private var log: PrintWriter? = null
    private var fps = 0.0
    private var lastFrameNs = 0L

    /** Focale lengte als veelvoud van de lange beeldzijde, zonder zoom. */
    @Volatile private var focalRatio = DEFAULT_FOCAL
    @Volatile private var zoom = 1f
    @Volatile private var lastResult = 0L
    @Volatile private var failure: String? = null

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted()) begin() else overlay.problem("Geef toegang tot camera en exacte locatie")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = Settings(this); sensors = EgoSensors(this); alarm = Alarm()
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_START }
        overlay = OverlayView(this)
        val gear = Button(this).apply { text = "Instellingen"; setOnClickListener { whenStopped { showSettings() } } }
        val root = FrameLayout(this).apply {
            addView(preview); addView(this@MainActivity.overlay)
            addView(gear, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        }
        setContentView(root)
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onLongPress(e: MotionEvent) = whenStopped { setAim(e.x, e.y) }
        })
        overlay.setOnTouchListener { v, e -> gestures.onTouchEvent(e).also { if (e.action == MotionEvent.ACTION_UP) v.performClick() } }

        if (settings.accepted) requestStart() else AlertDialog.Builder(this)
            .setTitle("Een hulpmiddel, geen remsysteem")
            .setMessage("RemAssist schat afstand en snelheid met de camera. De app kan een voertuig missen, te laat waarschuwen of vals alarm geven, vooral bij duisternis, regen, tegenlicht en in bochten. Ze ziet geen fietsers, voetgangers of obstakels. Blijf zelf kijken en afstand houden.")
            .setCancelable(false)
            .setPositiveButton("Begrepen") { _, _ -> settings.accepted = true; requestStart() }
            .show()
    }

    private fun granted() = listOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
        .all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun requestStart() {
        if (granted()) begin() else askPermissions.launch(
            arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    private fun begin() {
        overlay.problem("Camera start op…")
        startSensors()
        executor.execute {
            try { detector = Detector(this) } catch (e: Exception) {
                Log.e(TAG, "model", e); failure = "Detectiemodel laadt niet"
            }
            try { signReader = SignReader(this) } catch (e: Exception) { Log.e(TAG, "bordenmodel", e) }
            // Zonder nummerplaten blijft de remwaarschuwing gewoon werken.
            try { plates = PlateReader(this) } catch (e: Exception) { Log.e(TAG, "nummerplaatmodel", e) }
        }
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try { bind(future.get()) } catch (e: Exception) {
                Log.e(TAG, "camera", e); failure = "Camera start niet: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
        alarm.play(Level.CAUTION) // hoorbare controle van het volume
        lastResult = SystemClock.elapsedRealtime() + 4000
        ui.removeCallbacks(watchdog); ui.post(watchdog)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bind(provider: ProcessCameraProvider) {
        val ratio = AspectRatioStrategy(AspectRatio.RATIO_16_9, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val rotation = overlay.display?.rotation ?: Surface.ROTATION_0
        val view = Preview.Builder()
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
            .setTargetRotation(rotation).build().also { it.setSurfaceProvider(preview.surfaceProvider) }
        val builder = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(ratio)
                    .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build(),
            )
            .setTargetRotation(rotation)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setOutputImageRotationEnabled(true)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        // Geen beeldstabilisatie, want die vervormt de maten.
        Camera2Interop.Extender(builder)
            .setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        val analysis = builder.build().also { it.setAnalyzer(executor, ::analyze) }

        provider.unbindAll()
        val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, view, analysis)
        camera = cam
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensorW = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        val r = if (focal != null && sensorW != null && sensorW > 0) focal / sensorW.toDouble() else 0.0
        // Enkel een geloofwaardige waarde voor een hoofdcamera overnemen, anders 24 mm-equivalent.
        focalRatio = if (r in 0.55..0.95) r else DEFAULT_FOCAL
        cam.cameraInfo.zoomState.observe(this) { zoom = it.zoomRatio }
        cam.cameraControl.setZoomRatio(settings.zoom)
        applyFocus()
    }

    /** Automatisch, of vast op oneindig: dat laatste kan niet op de voorruit scherpstellen, maar dichtbij is het wazig. */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyFocus() {
        val control = Camera2CameraControl.from(camera?.cameraControl ?: return)
        val options = CaptureRequestOptions.Builder()
        if (settings.focusFar) {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
        } else {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }
        control.setCaptureRequestOptions(options.build())
    }

    private fun analyze(image: ImageProxy) {
        try {
            image.use { process(it) }
        } catch (e: Exception) {
            Log.e(TAG, "analyse", e)
        }
    }

    private fun process(image: ImageProxy) {
        val det = detector ?: return
        val t = image.imageInfo.timestamp
        // Elk tweede beeld van 30/s volstaat en beperkt de opwarming.
        if (lastFrameNs != 0L && t - lastFrameNs in 0..42_000_000L) return
        if (lastFrameNs != 0L && t > lastFrameNs) fps += 0.1 * (1e9 / (t - lastFrameNs) - fps)
        lastFrameNs = t

        val plane = image.planes[0]; val buf = plane.buffer
        buf.rewind()
        if (pixels.size < buf.remaining()) pixels = ByteArray(buf.remaining())
        buf.get(pixels, 0, buf.remaining())
        val w = image.width; val h = image.height; val crop = minOf(w, h)
        val aimX = settings.aim * w
        val cropX = (aimX - crop / 2f).toInt().coerceIn(0, w - crop)
        val aimY = settings.aimY * h
        val cropY = (aimY - crop / 2f).toInt().coerceIn(0, h - crop)
        val dets = det.detect(pixels, plane.rowStride, cropX, cropY, crop)

        val ego = sensors.state()
        tracker.distanceFactor = settings.distancePercent / 100.0
        warning.sensitivity = settings.sensitivity
        val cam = Camera(focalRatio * maxOf(w, h) * zoom, aimX.toDouble(), cropX.toFloat(), (cropX + crop).toFloat(), crop / 416.0)
        val lead = tracker.update(t, dets, cam, ego.speed, ego.accel, ego.yawRate)
        val level = warning.update(t, lead, ego.speed, ego.accel)
        alarm.update(level, t)
        lastResult = SystemClock.elapsedRealtime()
        readSigns(t, ego, level, plane.rowStride, w, h, aimX, aimY)
        val limit = if (settings.signs) speedLimit.current() else null
        writeLog(t, ego, lead, level, dets.size, limit?.kmh)
        readPlate(t, lead, level, plane.rowStride, w, h)
        val hud = Hud(lead, level, ego.speed, w, h, aimX, aimY, fps, vote.plate, limit, passedSign(t))
        ui.post { overlay.show(hud) }
    }

    /** Zoekt borden in elk tweede beeld, na de remwaarschuwing en nooit tijdens een alarm. */
    private fun readSigns(t: Long, ego: EgoSensors.State, level: Level, stride: Int, w: Int, h: Int, aimX: Float, aimY: Float) {
        speedLimit.region = settings.region
        if (lastDrive != 0L) speedLimit.drive((t - lastDrive) / 1e9, ego.speed ?: 0.0, ego.yawRate)
        lastDrive = t
        val reader = signReader ?: return
        if (!settings.signs || level >= Level.CAUTION || t - lastSigns in 0..100_000_000L) return
        lastSigns = t
        try {
            for (s in signVote.add(t, reader.read(pixels, stride, w, h, aimX, aimY))) speedLimit.onSign(t, s)
        } catch (e: Exception) { Log.e(TAG, "borden", e) }
    }

    /** Een bord dat iets beëindigt, tonen we nog 6 seconden. */
    private fun passedSign(t: Long): Sign? = speedLimit.lastSign?.takeIf {
        settings.signs && t - speedLimit.lastSignAt in 0..6_000_000_000L &&
            it.type in setOf(SignType.C45, SignType.C46, SignType.ENDZONE, SignType.F3, SignType.F7, SignType.F11, SignType.F12B, SignType.F113)
    }

    /** Na de waarschuwing, hoogstens twee keer per seconde en nooit tijdens een alarm. */
    private fun readPlate(t: Long, lead: be.tomtech.remassist.core.Lead?, level: Level, stride: Int, w: Int, h: Int) {
        val on = settings.plates
        vote.follow(if (on) lead?.trackId else null)
        val reader = plates ?: return
        if (!on || lead == null || level >= Level.CAUTION || t - lastPlate in 0..500_000_000L) return
        // Kleiner dan dit is de plaat toch niet leesbaar.
        if (lead.box.w < 180) return
        lastPlate = t
        try { vote.add(reader.read(pixels, stride, w, h, lead.box)) } catch (e: Exception) { Log.e(TAG, "nummerplaat", e) }
    }

    private fun writeLog(t: Long, e: EgoSensors.State, l: be.tomtech.remassist.core.Lead?, level: Level, n: Int, limit: Int?) {
        if (!settings.log) { log?.close(); log = null; return }
        val out = log ?: run {
            val dir = File(getExternalFilesDir(null), "ritten").apply { mkdirs() }
            // Enkel de laatste 20 ritten bewaren.
            dir.listFiles()?.sortedByDescending { it.name }?.drop(19)?.forEach { it.delete() }
            PrintWriter(File(dir, SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date()) + ".csv").bufferedWriter()).also {
                it.println("t_ms;ego_ms;ego_acc;yaw;voertuigen;type;afstand;rel_snelheid;rel_versnelling;acc_voorligger;kader_x1;kader_x2;niveau;limiet"); log = it
            }
        }
        out.println(
            "%d;%.2f;%.2f;%.3f;%d;%s;%.1f;%.2f;%.2f;%.2f;%.0f;%.0f;%s;%s".format(
                Locale.ROOT, t / 1_000_000, e.speed ?: -1.0, e.accel, e.yawRate, n, l?.label ?: "", l?.distance ?: -1.0,
                l?.relSpeed ?: 0.0, l?.relAccel ?: 0.0, l?.accel ?: 0.0, l?.box?.x1 ?: 0f, l?.box?.x2 ?: 0f, level, limit ?: "",
            ),
        )
    }

    /** Zegt het duidelijk als de app niets meer ziet, in plaats van een oud cijfer te laten staan. */
    private val watchdog = object : Runnable {
        override fun run() {
            val hot = getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            val silent = SystemClock.elapsedRealtime() - lastResult
            overlay.problem(
                when {
                    failure != null -> failure
                    silent > 1000 -> "Geen beeld – waarschuwing werkt niet"
                    silent < 0 -> "Camera start op…"
                    hot -> "Toestel te warm – waarschuwing onbetrouwbaar"
                    else -> null
                },
            )
            ui.postDelayed(this, 250)
        }
    }

    private fun whenStopped(action: () -> Unit) {
        if ((sensors.state().speed ?: 0.0) > 1.5) toast("Dit kan enkel als je stilstaat") else action()
    }

    private fun setAim(x: Float, y: Float) {
        val r = overlay.imageRect()
        settings.aim = ((x - r.left) / r.width()).coerceIn(0.2f, 0.8f)
        settings.aimY = ((y - r.top) / r.height()).coerceIn(0.2f, 0.8f)
        toast("Richtpunt ingesteld")
    }

    private fun showSettings() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        fun title(s: String) = TextView(this).apply { text = s; textSize = 16f; setPadding(0, pad / 2, 0, 0) }.also(box::addView)
        fun choices(options: List<String>, current: Int, pick: (Int) -> Unit) = box.addView(
            RadioGroup(this).apply {
                orientation = RadioGroup.HORIZONTAL
                options.forEachIndexed { i, s -> addView(RadioButton(context).apply { text = s; id = i + 1 }) }
                check(current + 1); setOnCheckedChangeListener { _, id -> pick(id - 1) }
            },
        )
        title("Waarschuwen")
        choices(listOf("Vroeg", "Normaal", "Laat"), settings.sensitivity.ordinal) { settings.sensitivity = Sensitivity.entries[it] }
        title("Zoom (2× ziet verder, 1× ziet breder)")
        val zooms = listOf(1f, 1.5f, 2f)
        choices(listOf("1×", "1,5×", "2×"), zooms.indexOf(settings.zoom).coerceAtLeast(0)) {
            settings.zoom = zooms[it]; camera?.cameraControl?.setZoomRatio(zooms[it])
        }
        title("Scherpstelling")
        choices(listOf("Automatisch", "Vast op ver"), if (settings.focusFar) 1 else 0) { settings.focusFar = it == 1; applyFocus() }
        val label = title("")
        fun showPercent() { label.text = "Afstandscorrectie: ${settings.distancePercent} %" }
        showPercent()
        box.addView(SeekBar(this).apply {
            max = 60; progress = settings.distancePercent - 70
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, fromUser: Boolean) { settings.distancePercent = v + 70; showPercent() }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
        })
        box.addView(CheckBox(this).apply {
            text = "Ritgegevens bewaren (geen beelden, geen locatie)"; isChecked = settings.log
            setOnCheckedChangeListener { _, on -> settings.log = on }
        })
        box.addView(CheckBox(this).apply {
            text = "Nummerplaat van de voorligger tonen (wordt niet bewaard)"; isChecked = settings.plates
            setOnCheckedChangeListener { _, on -> settings.plates = on }
        })
        box.addView(CheckBox(this).apply {
            text = "Snelheidsborden herkennen"; isChecked = settings.signs
            setOnCheckedChangeListener { _, on -> settings.signs = on }
        })
        title("Gewest (voor de algemene limieten)")
        choices(Region.entries.map { it.label }, settings.region.ordinal) { settings.region = Region.entries[it] }
        title("Richtpunt: hou op een rechte weg je vinger op het punt waar de weg aan de horizon verdwijnt.")
        box.addView(Button(this).apply { text = "Test alarm"; setOnClickListener { alarm.play(Level.CRITICAL) } })
        AlertDialog.Builder(this).setTitle("Instellingen").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Klaar", null).show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun startSensors() { if (!sensorsOn) { sensors.start(); sensorsOn = true } }

    override fun onStart() {
        super.onStart()
        if (settings.accepted && granted()) {
            startSensors()
            lastResult = SystemClock.elapsedRealtime() + 3000
        }
    }

    override fun onStop() {
        super.onStop()
        if (sensorsOn) { sensors.stop(); sensorsOn = false }
        executor.execute { log?.close(); log = null }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        executor.execute { detector?.close(); detector = null; plates?.close(); plates = null; signReader?.close(); signReader = null; alarm.release() }
        executor.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "RemAssist"
        const val DEFAULT_FOCAL = 0.69
    }
}
