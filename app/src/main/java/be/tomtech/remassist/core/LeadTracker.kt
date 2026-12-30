package be.tomtech.remassist.core

import kotlin.math.abs
import kotlin.math.max

/** Camera in beeldpixels. [aimX] = kolom recht vooruit (verdwijnpunt van een rechte weg). */
data class Camera(val focalPx: Double, val aimX: Double, val left: Float, val right: Float, val pxPerModelPx: Double)

class Track(val id: Int, var box: Detection, var filter: RangeFilter, var lastSeen: Long) {
    var realWidth = box.realWidth
    var lateral = 0.0
    var hits = 1
    var inPathSince = 0L
    var clipped = false
    val distance get() = filter.q * realWidth
}

/** Volgt voertuigen over de beelden heen en kiest de voorligger in de eigen rijstrook. */
class LeadTracker(var distanceFactor: Double = 1.0) {
    val tracks = ArrayList<Track>()
    private var nextId = 1
    private var lastT = 0L
    private var leadId = -1

    fun update(t: Long, dets: List<Detection>, cam: Camera, ego: Double?, egoAccel: Double, yawRate: Double, road: RoadFit? = null): Lead? {
        val dt = if (lastT == 0L) 0.0 else (t - lastT) / 1e9
        lastT = t
        if (dt < 0 || dt > 1.0) tracks.clear() else tracks.forEach { it.filter.predict(dt) }

        // Beste overlap eerst koppelen.
        val pairs = tracks.flatMap { tr -> dets.map { Triple(tr, it, tr.box.iou(it)) } }
            .filter { it.third > 0.25f }.sortedByDescending { it.third }
        val usedT = HashSet<Track>(); val usedD = HashSet<Detection>()
        for ((tr, d, _) in pairs) {
            if (tr in usedT || d in usedD) continue
            usedT += tr; usedD += d
            measure(tr, d, t, cam)
        }
        for (d in dets) if (d !in usedD) {
            val q = cam.focalPx / d.w
            tracks += Track(nextId++, d, RangeFilter(q, 2 * q * noise(d, cam)), t)
        }
        // Bij een trage beeldsnelheid langer bijhouden, anders verdwijnt alles na één gemist beeld.
        val slow = dt > 0.15
        tracks.removeAll { t - it.lastSeen > if (slow) 1_100_000_000L else 400_000_000L }

        // Baan van de eigen wagen: kromming uit de gyroscoop (positief = naar links).
        val curv = if (ego != null && ego > 5) (yawRate / ego).coerceIn(-0.05, 0.05) else 0.0
        var lead: Track? = null
        for (tr in tracks) {
            val z = tr.distance
            val straight = (tr.box.cx - cam.aimX) / cam.focalPx * z
            val turning = straight + curv * z * z / 2
            // Ziet de camera de weg, dan volgen we haar verloop; anders de huidige bocht.
            // Een voertuig dat meerijdt kan niet geparkeerd staan: dan telt de gunstigste van de twee.
            val along = if (road != null) straight - road.path(z) else turning
            val moving = ego == null || ego + (tr.filter.v + tr.filter.sigmaV) * tr.realWidth > 3
            val x = if ((moving || z < 20) && abs(turning) < abs(along)) turning else along
            tr.lateral = if (tr.hits < 2) x else tr.lateral + 0.3 * (x - tr.lateral)
            val half = if (tr.id == leadId) 1.9 else 1.4
            // Afgesneden en niet recht voor ons: een wagen naast ons die uit beeld schuift.
            val beside = tr.clipped && (tr.box.x1 > cam.aimX || tr.box.x2 < cam.aimX)
            val oncoming = ego != null && ego + tr.filter.v * tr.realWidth + tr.filter.sigmaV * tr.realWidth < -2.0
            // Staat het voertuig voorbij de rand van de rijweg (parkeerstrook, oprit), dan telt het niet mee,
            // tenzij het echt recht voor ons staat.
            val offRoad = road != null && !moving && abs(tr.lateral) > 1.0 &&
                ((road.right != null && tr.lateral > road.right - 0.2) || (road.left != null && tr.lateral < road.left + 0.2))
            if (abs(tr.lateral) > half || oncoming || beside || offRoad) { tr.inPathSince = 0L; continue }
            if (tr.inPathSince == 0L) tr.inPathSince = t
            if (tr.hits < (if (slow) 3 else 5) || t - tr.inPathSince < 200_000_000L) continue
            if (lead == null || z < lead.distance) lead = tr
        }
        leadId = lead?.id ?: -1
        return lead?.let {
            val w = it.realWidth * distanceFactor
            val f = it.filter
            Lead(
                distance = max(0.0, f.q * w), relSpeed = f.v * w, relAccel = f.a * w,
                sigmaSpeed = f.sigmaV * w, sigmaAccel = f.sigmaA * w, label = it.box.label, box = it.box,
                speed = ego?.let { e -> max(0.0, e + f.v * w) }, accel = f.a * w + egoAccel, trackId = it.id,
            )
        }
    }

    /** Relatieve fout op de kaderbreedte: ongeveer 1 modelpixel plus 1,5 %. */
    private fun noise(d: Detection, cam: Camera) = 1.0 * cam.pxPerModelPx / d.w + 0.015

    private fun measure(tr: Track, d: Detection, t: Long, cam: Camera) {
        tr.lastSeen = t; tr.hits++
        tr.realWidth += 0.1 * (d.realWidth - tr.realWidth)
        tr.box = d
        // Raakt het kader de rand, dan is het voertuig afgesneden en klopt de breedte niet.
        val edge = 2 * cam.pxPerModelPx
        val q = cam.focalPx / d.w
        tr.clipped = d.x1 < cam.left + edge || d.x2 > cam.right - edge
        // Het zichtbare deel geeft wel een bovengrens voor de afstand.
        if (tr.clipped && q > tr.filter.q) { tr.filter.hold(q); return }
        tr.filter.update(q, q * noise(d, cam))
    }
}
