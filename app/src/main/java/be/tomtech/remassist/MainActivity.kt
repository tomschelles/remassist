package be.tomtech.remassist

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.graphics.Rect
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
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
import be.tomtech.remassist.core.AimLearner
import be.tomtech.remassist.core.Camera
import be.tomtech.remassist.core.CollisionWarning
import be.tomtech.remassist.core.Detection
import be.tomtech.remassist.core.Hazard
import be.tomtech.remassist.core.HazardTracker
import be.tomtech.remassist.core.LeadTracker
import be.tomtech.remassist.core.Level
import be.tomtech.remassist.core.Limit
import be.tomtech.remassist.core.Notice
import be.tomtech.remassist.core.PlateVote
import be.tomtech.remassist.core.Region
import be.tomtech.remassist.core.RoadColor
import be.tomtech.remassist.core.RoadModel
import be.tomtech.remassist.core.Sensitivity
import be.tomtech.remassist.core.Sign
import be.tomtech.remassist.core.SignType
import be.tomtech.remassist.core.SignVote
import be.tomtech.remassist.core.SpeedLimit
import be.tomtech.remassist.core.crossingLamp
import be.tomtech.remassist.core.horizonRow
import be.tomtech.remassist.core.readLight
import be.tomtech.remassist.core.stopDecel
import java.io.File
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private lateinit var settings: Settings
    private lateinit var sensors: EgoSensors
    private lateinit var preview: PreviewView
    private lateinit var overlay: OverlayView
    private lateinit var alarm: Alarm
    private val executor = Executors.newSingleThreadExecutor()
    /** Borden en nummerplaat lopen apart, zodat ze de remwaarschuwing nooit ophouden. */
    private val scene = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private var camera: androidx.camera.core.Camera? = null
    private var sensorsOn = false

    private lateinit var npu: Npu

    // Enkel op de analysethread.
    private var detector: Detector? = null
    private val road = RoadModel()
    private val roadColor = RoadColor()
    private val hazards = HazardTracker()
    private lateinit var aimLearner: AimLearner
    private var crossBox: Detection? = null
    private var crossAt = 0L
    private val announced = HashMap<Hazard, Long>()
    private val tracker = LeadTracker()
    private val warning = CollisionWarning()
    private var pixels = ByteArray(0)
    private var log: PrintWriter? = null
    private var fps = 0.0
    private var lastFrameNs = 0L
    private var focusAt = -1f

    // Tussen de twee threads.
    private val results = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var sceneBusy = false
    @Volatile private var sceneMs = 0L
    @Volatile private var shownPlate: String? = null
    @Volatile private var shownLimit: Limit? = null
    @Volatile private var shownPassed: Sign? = null

    // Enkel op de bordenthread.
    private var scenePixels = ByteArray(0)
    private var priority: PriorityReader? = null
    private var plates: PlateReader? = null
    private val vote = PlateVote()
    private var lastPlate = 0L
    private var signReader: SignReader? = null
    private val signVote = SignVote()
    private val speedLimit = SpeedLimit()
    private var lastDrive = 0L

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
        settings = Settings(this); aimLearner = AimLearner(settings.learnedAim.toDouble()); sensors = EgoSensors(this); npu = Npu(this, settings); alarm = Alarm()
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
            .setMessage("RemAssist schat afstand en snelheid met de camera. De app kan een voertuig missen, te laat waarschuwen of vals alarm geven, vooral bij duisternis, regen, tegenlicht en in bochten. Ze ziet geen fietsers, voetgangers of obstakels, en kan lichten, borden, treinen en voorrang van rechts missen. Blijf zelf kijken en afstand houden.")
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
            try { detector = Detector(this, npu) } catch (e: Exception) {
                Log.e(TAG, "model", e); failure = "Detectiemodel laadt niet"
            }
        }
        scene.execute {
            try { priority = PriorityReader(this, npu) } catch (e: Exception) { Log.e(TAG, "voorrangsmodel", e) }
            try { signReader = SignReader(this, npu) } catch (e: Exception) { Log.e(TAG, "bordenmodel", e) }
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
        val cam = camera ?: return
        val control = Camera2CameraControl.from(cam.cameraControl)
        val options = CaptureRequestOptions.Builder()
        // Scherpte en belichting meten op de weg rond de horizon, niet op het dashboard dat het beeld vult.
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val sensor = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        if (sensor != null) {
            val turned = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_ORIENTATION) == 270
            val area = arrayOf(MeteringRectangle(roadArea(sensor.width(), sensor.height(), turned), MeteringRectangle.METERING_WEIGHT_MAX))
            if ((info.getCameraCharacteristic(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_REGIONS, area)
            if ((info.getCameraCharacteristic(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) options.setCaptureRequestOption(CaptureRequest.CONTROL_AE_REGIONS, area)
        }
        if (settings.focusFar) {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, 0f)
        } else {
            options.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
        }
        control.setCaptureRequestOptions(options.build())
    }

    /** Zone rond het richtpunt, van het staande 16:9-beeld omgerekend naar de liggende sensor (na zoom). */
    private fun roadArea(w: Int, h: Int, turned: Boolean): Rect {
        val x = aimXFraction(); val y = if (focusAt >= 0) focusAt else settings.aimY
        fun long(v: Float) = ((if (turned) 1 - v else v) * w).toInt().coerceIn(0, w - 1)
        val used = minOf(h.toFloat(), w * 9f / 16)
        fun short(u: Float) = ((h - used) / 2 + (if (turned) u else 1 - u) * used).toInt().coerceIn(0, h - 1)
        val a = long(y - 0.09f); val b = long(y + 0.04f); val c = short(x - 0.2f); val d = short(x + 0.2f)
        return Rect(minOf(a, b), minOf(c, d), maxOf(a, b), maxOf(c, d))
    }

    private fun aimXFraction() = if (settings.autoAim) aimLearner.aim.toFloat() else settings.aim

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
        val frameGap = if (lastFrameNs == 0L) 0.0 else (t - lastFrameNs) / 1e9
        lastFrameNs = t

        val plane = image.planes[0]; val buf = plane.buffer
        buf.rewind()
        if (pixels.size < buf.remaining()) pixels = ByteArray(buf.remaining())
        buf.get(pixels, 0, buf.remaining())
        val w = image.width; val h = image.height; val crop = minOf(w, h)
        val started = SystemClock.elapsedRealtime()
        val ego = sensors.state()
        val focal = focalRatio * maxOf(w, h) * zoom
        val aimX = aimXFraction() * w
        val cropX = (aimX - crop / 2f).toInt().coerceIn(0, w - crop)
        // De horizon volgt uit de helling van het toestel, tenzij je het richtpunt zelf instelde.
        val aimY = if (settings.autoAim) horizonRow(h, focal, ego.upZ).toFloat().coerceIn(0.15f * h, 0.85f * h) else settings.aimY * h
        if (abs(aimY / h - focusAt) > 0.03f) { focusAt = aimY / h; ui.post { applyFocus() } }
        val cropY = (aimY - crop / 2f).toInt().coerceIn(0, h - crop)
        val seen = det.detect(pixels, plane.rowStride, cropX, cropY, crop); val dets = seen.vehicles
        tracker.distanceFactor = settings.distancePercent / 100.0
        warning.sensitivity = settings.sensitivity
        val cam = Camera(focal, aimX.toDouble(), cropX.toFloat(), (cropX + crop).toFloat(), crop / 416.0)
        val gyro = ego.speed?.let { if (it > 5) (-ego.yawRate / it).coerceIn(-0.05, 0.05) else null }
        val mask = roadColor.refine(seen.road, seen.colors, ((aimY - cropY) / crop * RoadModel.N).toInt())
        road.update(mask, cam, cropY.toFloat(), aimY.toDouble(), dets, gyro)
        val lead = tracker.update(t, dets, cam, ego.speed, ego.accel, ego.yawRate, road.fit)
        if (settings.autoAim) aimLearner.update(tracker.tracks, cam, w, ego.speed, ego.yawRate, frameGap)
        val level = warning.update(t, lead, ego.speed, ego.accel)
        alarm.update(level, t)
        lastResult = SystemClock.elapsedRealtime()
        val notices = findHazards(t, seen, cam, ego, plane.rowStride, w, h, frameGap)
        val urge = announce(t, notices, ego.speed)
        startScene(t, ego, lead, level, cam, plane.rowStride, w, h, aimX, aimY)
        val limit = if (settings.signs) shownLimit else null
        writeLog(t, ego, lead, level, dets.size, limit?.kmh, notices, SystemClock.elapsedRealtime() - started)
        val hud = Hud(lead, level, ego.speed, w, h, aimX, aimY, fps, if (settings.plates) shownPlate else null, limit, shownPassed, road.rows, road.fit, focal, notices, urge, if (det.onNpu) "NPU" else "processor")
        ui.post { overlay.show(hud) }
    }

    /** Lichten en borden waarvoor je moet stoppen of voorrang geven. */
    private fun findHazards(t: Long, seen: Scene, cam: Camera, ego: EgoSensors.State, stride: Int, w: Int, h: Int, gap: Double): List<Notice> {
        hazards.drive(gap, ego.speed ?: 0.0)
        while (true) (results.poll() ?: break)()
        for (s in seen.stops) hazards.sign(t, Hazard.STOP, s, cam, road.fit)
        hazards.lights(t, seen.lights.map { it to readLight(pixels, stride, w, h, it) }, cam, road.fit)
        crossBox?.let { hazards.crossingLamp(t, if (t - crossAt < 1_200_000_000L) crossingLamp(pixels, stride, w, h, it) else null) }
        return hazards.current(t).filter { mode(it.hazard) != Notify.OFF }
    }

    private fun mode(h: Hazard) = when (h) { Hazard.STOP -> settings.stopNotify; Hazard.RIGHT -> settings.rightNotify; else -> settings.lightNotify }

    /** Geluid volgens de instellingen. Geeft terug waarvoor je nu echt moet remmen, of null. */
    private fun announce(t: Long, notices: List<Notice>, speed: Double?): Hazard? {
        var urge: Hazard? = null
        for (n in notices) {
            val red = n.hazard == Hazard.RED_LIGHT || n.hazard == Hazard.CROSSING_RED
            val d = n.distance; val v = speed ?: 0.0
            val brake = d != null && v > 3 && stopDecel(d, v, settings.sensitivity.reaction) > 2.5
            if (red && brake && urge == null) urge = n.hazard
            // Een rood licht pas laten horen als je er te snel op afrijdt; oranje enkel tonen.
            if (n.hazard == Hazard.AMBER_LIGHT || n.hazard == Hazard.CROSSING || (red && !brake)) continue
            val last = announced[n.hazard]
            if (mode(n.hazard) == Notify.SOUND && v > 3 && (last == null || t - last > 8_000_000_000L)) alarm.playNotice()
            announced[n.hazard] = t
        }
        return urge
    }

    /** Start het lezen van borden en nummerplaat als het vorige klaar is, nooit tijdens een alarm. */
    private fun startScene(t: Long, ego: EgoSensors.State, lead: be.tomtech.remassist.core.Lead?, level: Level, cam: Camera, stride: Int, w: Int, h: Int, aimX: Float, aimY: Float) {
        if (sceneBusy || level >= Level.CAUTION) return
        sceneBusy = true
        if (scenePixels.size != pixels.size) scenePixels = ByteArray(pixels.size)
        System.arraycopy(pixels, 0, scenePixels, 0, pixels.size)
        val fit = road.fit
        scene.execute {
            val began = SystemClock.elapsedRealtime()
            try {
                readSigns(t, ego, stride, w, h, aimX, aimY)
                if (settings.stopNotify != Notify.OFF || settings.rightNotify != Notify.OFF || settings.lightNotify != Notify.OFF) {
                    val found = priority?.read(scenePixels, stride, w, h, aimX, aimY).orEmpty()
                    results.add {
                        for ((kind, box) in found) {
                            hazards.sign(t, kind, box, cam, fit)
                            if (kind == Hazard.CROSSING) { crossBox = box; crossAt = t }
                        }
                    }
                }
                readPlate(t, lead, stride, w, h)
                shownPlate = vote.plate; shownLimit = speedLimit.current(); shownPassed = passedSign(t)
            } catch (e: Exception) {
                Log.e(TAG, "borden", e)
            } finally {
                sceneMs = SystemClock.elapsedRealtime() - began
                sceneBusy = false
            }
        }
    }

    /** Snelheidsborden. */
    private fun readSigns(t: Long, ego: EgoSensors.State, stride: Int, w: Int, h: Int, aimX: Float, aimY: Float) {
        speedLimit.region = settings.region
        if (lastDrive != 0L) speedLimit.drive((t - lastDrive) / 1e9, ego.speed ?: 0.0, ego.yawRate)
        lastDrive = t
        val reader = signReader ?: return
        if (!settings.signs) return
        val seen = reader.read(scenePixels, stride, w, h, aimX, aimY)
        val boxes = seen.filter { it.sign.type.valued }.map { it.box }
        results.add { hazards.speedSigns(t, boxes) }
        for (s in signVote.add(t, seen)) speedLimit.onSign(t, s)
    }

    /** Een bord dat iets beëindigt, tonen we nog 6 seconden. */
    private fun passedSign(t: Long): Sign? = speedLimit.lastSign?.takeIf {
        settings.signs && t - speedLimit.lastSignAt in 0..6_000_000_000L &&
            it.type in setOf(SignType.C45, SignType.C46, SignType.ENDZONE, SignType.F3, SignType.F7, SignType.F11, SignType.F12B, SignType.F113)
    }

    /** Hoogstens twee keer per seconde. */
    private fun readPlate(t: Long, lead: be.tomtech.remassist.core.Lead?, stride: Int, w: Int, h: Int) {
        val on = settings.plates
        vote.follow(if (on) lead?.trackId else null)
        val reader = plates ?: return
        if (!on || lead == null || t - lastPlate in 0..500_000_000L) return
        // Kleiner dan dit is de plaat toch niet leesbaar.
        if (lead.box.w < 180) return
        lastPlate = t
        try { vote.add(reader.read(scenePixels, stride, w, h, lead.box)) } catch (e: Exception) { Log.e(TAG, "nummerplaat", e) }
    }

    private fun writeLog(t: Long, e: EgoSensors.State, l: be.tomtech.remassist.core.Lead?, level: Level, n: Int, limit: Int?, notices: List<Notice>, ms: Long) {
        if (!settings.log) { log?.close(); log = null; return }
        val out = log ?: run {
            val dir = File(getExternalFilesDir(null), "ritten").apply { mkdirs() }
            // Enkel de laatste 20 ritten bewaren.
            dir.listFiles()?.sortedByDescending { it.name }?.drop(19)?.forEach { it.delete() }
            PrintWriter(File(dir, SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date()) + ".csv").bufferedWriter()).also {
                it.println("t_ms;ego_ms;ego_acc;yaw;voertuigen;type;afstand;rel_snelheid;rel_versnelling;acc_voorligger;kader_x1;kader_x2;niveau;limiet;meldingen;weg_richting;weg_kromming;weg_links;weg_rechts;richtpunt;ms_beeld;ms_borden;rekenaar"); log = it
            }
        }
        out.println(
            "%d;%.2f;%.2f;%.3f;%d;%s;%.1f;%.2f;%.2f;%.2f;%.0f;%.0f;%s;%s;%s;%s;%s;%s;%s;%.3f;%d;%d;%s".format(
                Locale.ROOT, t / 1_000_000, e.speed ?: -1.0, e.accel, e.yawRate, n, l?.label ?: "", l?.distance ?: -1.0,
                l?.relSpeed ?: 0.0, l?.relAccel ?: 0.0, l?.accel ?: 0.0, l?.box?.x1 ?: 0f, l?.box?.x2 ?: 0f, level, limit ?: "",
                notices.joinToString("+") { it.hazard.name }, num(road.fit?.slope), num(road.fit?.curve), num(road.fit?.left), num(road.fit?.right),
                aimXFraction(), ms, sceneMs, if (detector?.onNpu == true) "NPU" else "CPU",
            ),
        )
    }

    private fun num(v: Double?) = if (v == null) "" else "%.4f".format(Locale.ROOT, v)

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
        settings.autoAim = false
        toast("Richtpunt zelf ingesteld")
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
            text = "Rekenen op de NPU: sneller en koeler (geldt na herstart)"; isChecked = settings.npu
            setOnCheckedChangeListener { _, on -> settings.npu = on }
        })
        val names = mapOf("yolox_tiny.onnx" to "Voertuigen en weg", "prio_detect.onnx" to "Voorrang", "sign_detect.onnx" to "Snelheidsborden")
        box.addView(TextView(this).apply {
            textSize = 13f
            text = if (npu.status.isEmpty()) "NPU: ${if (npu.wanted) "nog niet gestart" else "uit"}" else npu.status.entries.joinToString("\n") { "${names[it.key] ?: it.key}: ${it.value}" }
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
        for ((name, get, set) in listOf(
            Triple("Verkeerslichten en overwegen", settings.lightNotify) { n: Notify -> settings.lightNotify = n },
            Triple("Stopborden", settings.stopNotify) { n: Notify -> settings.stopNotify = n },
            Triple("Voorrang van rechts (bord)", settings.rightNotify) { n: Notify -> settings.rightNotify = n },
        )) {
            title(name)
            choices(Notify.entries.map { it.label }, get.ordinal) { set(Notify.entries[it]) }
        }
        title("Richtpunt")
        choices(listOf("Automatisch", "Zelf"), if (settings.autoAim) 0 else 1) { settings.autoAim = it == 0 }
        title("Zelf instellen: hou op een rechte weg je vinger op het punt waar de weg aan de horizon verdwijnt.")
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
        settings.learnedAim = aimLearner.aim.toFloat()
        executor.execute { log?.close(); log = null }
    }

    override fun onDestroy() {
        npu.close()
        ui.removeCallbacksAndMessages(null)
        executor.execute { detector?.close(); detector = null; alarm.release() }
        scene.execute { plates?.close(); plates = null; signReader?.close(); signReader = null; priority?.close(); priority = null }
        executor.shutdown(); scene.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "RemAssist"
        const val DEFAULT_FOCAL = 0.69
    }
}
