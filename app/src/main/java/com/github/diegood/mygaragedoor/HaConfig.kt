package com.github.diegood.mygaragedoor

import android.content.Context
import android.content.SharedPreferences

/**
 * Configuracion de Home Assistant introducida por el usuario en el telefono.
 * Nada de esto va compilado en la app: sin configurar, la app no puede accionar el porton
 * (importante para pruebas automaticas de Google Play).
 */
object HaConfig {
    private const val PREFS = "ha_config"
    private const val KEY_URL = "url"
    private const val KEY_TOKEN = "token"
    private const val KEY_GEO_LAT = "geofence_lat"
    private const val KEY_GEO_LON = "geofence_lon"
    private const val KEY_GEO_RADIUS = "geofence_radius"
    private const val KEY_PARKED_LAT = "parked_lat"
    private const val KEY_PARKED_LON = "parked_lon"
    private const val KEY_PARKED_TIME = "parked_time"
    const val DEFAULT_RADIUS = 150f

    /** Entidades configurables: clave de preferencia -> valor por defecto. */
    enum class Entity(val key: String, val default: String, val label: Int, val isCamera: Boolean = false) {
        STATE("state_entity", "binary_sensor.contacto_porton_contact", R.string.settings_state_entity),
        MOVING("moving_entity", "binary_sensor.contacto_porton_moving", R.string.settings_moving_entity),
        DIRECTION("direction_entity", "input_select.porton_garaje_ultima_direccion", R.string.settings_direction_entity),
        PERCENT("percent_entity", "sensor.porton_garaje_apertura", R.string.settings_percent_entity),
        SCRIPT("script_entity", "script.porton_garaje_mover", R.string.settings_script_entity),
        CAR("car_entity", "binary_sensor.coche_en_garaje", R.string.settings_car_entity),
        CAMERA_GARAGE("camera_garage_entity", "", R.string.settings_camera_garage, isCamera = true),
        CAMERA_OUTSIDE("camera_outside_entity", "", R.string.settings_camera_outside, isCamera = true),
    }

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    val url: String get() = prefs.getString(KEY_URL, "").orEmpty().trim().trimEnd('/')
    val token: String get() = prefs.getString(KEY_TOKEN, "").orEmpty().trim()

    fun entity(e: Entity): String = prefs.getString(e.key, e.default).orEmpty().trim()

    val stateEntityId: String get() = entity(Entity.STATE)
    val movingEntityId: String get() = entity(Entity.MOVING)
    val directionEntityId: String get() = entity(Entity.DIRECTION)
    val percentEntityId: String get() = entity(Entity.PERCENT)
    val scriptEntityId: String get() = entity(Entity.SCRIPT)
    /** Opcional: vacio = no mostrar si el coche esta dentro. */
    val carEntityId: String get() = entity(Entity.CAR)

    /** Camaras para Android Auto (vacias = sin camara). */
    val garageCameraId: String get() = entity(Entity.CAMERA_GARAGE)
    val outsideCameraId: String get() = entity(Entity.CAMERA_OUTSIDE)

    /** Entidades cuyo estado sigue la app (sin vacias). */
    val watchedEntities: Set<String>
        get() = setOf(stateEntityId, movingEntityId, directionEntityId, percentEntityId, carEntityId)
            .filter { it.isNotEmpty() }.toSet()

    fun isConfigured(): Boolean =
        url.startsWith("http") && token.isNotEmpty() && stateEntityId.isNotEmpty() && scriptEntityId.isNotEmpty()

    /** Zona de la geovalla elegida en el mapa; null = sin configurar (la geovalla no se registra). */
    data class Zone(val latitude: Double, val longitude: Double, val radiusMeters: Float)

    var geofenceZone: Zone?
        get() {
            if (!prefs.contains(KEY_GEO_LAT)) return null
            return Zone(
                java.lang.Double.longBitsToDouble(prefs.getLong(KEY_GEO_LAT, 0)),
                java.lang.Double.longBitsToDouble(prefs.getLong(KEY_GEO_LON, 0)),
                prefs.getFloat(KEY_GEO_RADIUS, DEFAULT_RADIUS)
            )
        }
        set(zone) {
            val edit = prefs.edit()
            if (zone == null) edit.remove(KEY_GEO_LAT).remove(KEY_GEO_LON).remove(KEY_GEO_RADIUS)
            else edit.putLong(KEY_GEO_LAT, zone.latitude.toRawBits())
                .putLong(KEY_GEO_LON, zone.longitude.toRawBits())
                .putFloat(KEY_GEO_RADIUS, zone.radiusMeters)
            edit.apply()
        }

    /** Donde estaba el movil al desconectar Android Auto (coche apagado), y cuando. */
    data class Parked(val latitude: Double, val longitude: Double, val time: Long)

    var parked: Parked?
        get() {
            if (!prefs.contains(KEY_PARKED_LAT)) return null
            return Parked(
                java.lang.Double.longBitsToDouble(prefs.getLong(KEY_PARKED_LAT, 0)),
                java.lang.Double.longBitsToDouble(prefs.getLong(KEY_PARKED_LON, 0)),
                prefs.getLong(KEY_PARKED_TIME, 0)
            )
        }
        set(p) {
            if (p == null) return
            prefs.edit().putLong(KEY_PARKED_LAT, p.latitude.toRawBits())
                .putLong(KEY_PARKED_LON, p.longitude.toRawBits())
                .putLong(KEY_PARKED_TIME, p.time).apply()
        }

    fun save(url: String, token: String, entities: Map<Entity, String>) {
        val edit = prefs.edit()
            .putString(KEY_URL, url.trim().trimEnd('/'))
            .putString(KEY_TOKEN, token.trim())
        entities.forEach { (e, v) -> edit.putString(e.key, v.trim()) }
        edit.apply()
    }
}
