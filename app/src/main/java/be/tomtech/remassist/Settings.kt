package be.tomtech.remassist

import android.content.Context
import be.tomtech.remassist.core.Sensitivity

class Settings(context: Context) {
    private val p = context.getSharedPreferences("remassist", Context.MODE_PRIVATE)

    /** Horizontale plaats van "recht vooruit", als deel van de beeldbreedte. */
    var aim: Float
        get() = p.getFloat("aim", 0.5f)
        set(v) = p.edit().putFloat("aim", v).apply()
    /** Hoogte van de horizon, als deel van de beeldhoogte. */
    var aimY: Float
        get() = p.getFloat("aimY", 0.5f)
        set(v) = p.edit().putFloat("aimY", v).apply()
    var zoom: Float
        get() = p.getFloat("zoom", 2f)
        set(v) = p.edit().putFloat("zoom", v).apply()
    var sensitivity: Sensitivity
        get() = Sensitivity.entries[p.getInt("sens", 1).coerceIn(0, 2)]
        set(v) = p.edit().putInt("sens", v.ordinal).apply()
    var distancePercent: Int
        get() = p.getInt("dist", 100)
        set(v) = p.edit().putInt("dist", v).apply()
    var log: Boolean
        get() = p.getBoolean("log", true)
        set(v) = p.edit().putBoolean("log", v).apply()
    var accepted: Boolean
        get() = p.getBoolean("ok", false)
        set(v) = p.edit().putBoolean("ok", v).apply()
}
