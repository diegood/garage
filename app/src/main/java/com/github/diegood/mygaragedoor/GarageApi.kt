package com.github.diegood.mygaragedoor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Acceso REST a Home Assistant (usado por la pantalla de Android Auto). */
object GarageApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /** Lee todas las entidades del porton en paralelo y devuelve el estado combinado. */
    suspend fun fetchStatus(): Result<GarageStatus> = withContext(Dispatchers.IO) {
        runCatching {
            check(HaConfig.isConfigured()) { "Home Assistant sin configurar" }
            val states = coroutineScope {
                HaConfig.watchedEntities.map { id -> async { id to fetchEntityState(id) } }.awaitAll()
            }.toMap()
            check(states[HaConfig.stateEntityId] != null) { "Sin estado del sensor del portón" }
            GarageStatus.from(states)
        }
    }

    /** Estado de una entidad, o null si no existe o falla (las opcionales no rompen el resto). */
    private fun fetchEntityState(entityId: String): String? = runCatching {
        client.newCall(
            Request.Builder()
                .url("${HaConfig.url}/api/states/$entityId")
                .header("Authorization", "Bearer ${HaConfig.token}")
                .get()
                .build()
        ).execute().use { r ->
            if (!r.isSuccessful) return@use null
            JSONObject(r.body?.string().orEmpty()).optString("state").takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    /**
     * Lanza el script verificado de Home Assistant (abrir o cerrar).
     * Se usa script.turn_on para no esperar a que termine (puede tardar ~40 s).
     */
    suspend fun moveGarage(target: GarageStatus.Target): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            check(HaConfig.isConfigured()) { "Home Assistant sin configurar" }
            val body = JSONObject()
                .put("entity_id", HaConfig.scriptEntityId)
                .put("variables", JSONObject().put("objetivo", target.objetivo))
                .toString()
            client.newCall(
                Request.Builder()
                    .url("${HaConfig.url}/api/services/script/turn_on")
                    .header("Authorization", "Bearer ${HaConfig.token}")
                    .post(body.toRequestBody(jsonMediaType))
                    .build()
            ).execute().use { r ->
                check(r.isSuccessful) { "Home Assistant devolvió ${r.code}" }
            }
        }
    }

    /**
     * Instantaneas de las camaras configuradas (camera_proxy: en las Reolink "Instantaneas"
     * es la foto que la propia camara actualiza), una al lado de la otra en una sola imagen porque el
     * panel de Android Auto admite una. Reducida para no pasar del limite ~1 MB del binder.
     * null si no hay camaras o fallan todas; una que falle se omite.
     */
    suspend fun fetchCameraSnapshots(): Bitmap? = withContext(Dispatchers.IO) {
        if (!HaConfig.isConfigured()) return@withContext null
        val shots = coroutineScope {
            HaConfig.cameraEntityIds.map { id -> async { fetchSnapshot(id) } }.awaitAll()
        }.filterNotNull()
        if (shots.isEmpty()) return@withContext null
        // Una al lado de la otra, todas a la misma altura (anchos segun su proporcion)
        val widths = shots.map { it.width * SNAPSHOT_HEIGHT / it.height }
        val out = Bitmap.createBitmap(widths.sum() + SNAPSHOT_GAP * (shots.size - 1), SNAPSHOT_HEIGHT, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        var left = 0
        shots.forEachIndexed { i, shot ->
            canvas.drawBitmap(shot, null, Rect(left, 0, left + widths[i], SNAPSHOT_HEIGHT), Paint(Paint.FILTER_BITMAP_FLAG))
            left += widths[i] + SNAPSHOT_GAP
            shot.recycle()
        }
        out
    }

    private const val SNAPSHOT_HEIGHT = 225
    private const val SNAPSHOT_GAP = 6

    private fun fetchSnapshot(camera: String): Bitmap? = runCatching {
        client.newCall(
            Request.Builder()
                .url("${HaConfig.url}/api/camera_proxy/$camera")
                .header("Authorization", "Bearer ${HaConfig.token}")
                .get()
                .build()
        ).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val bytes = r.body?.bytes() ?: return@use null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= SNAPSHOT_HEIGHT) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.getOrNull()

    /** Camaras de Home Assistant (entity_id a nombre) para elegir en ajustes, con la URL y token escritos. */
    suspend fun listCameras(url: String, token: String): Result<List<Pair<String, String>>> = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(
                Request.Builder()
                    .url("${url.trim().trimEnd('/')}/api/states")
                    .header("Authorization", "Bearer ${token.trim()}")
                    .get()
                    .build()
            ).execute().use { r ->
                check(r.isSuccessful) { "Home Assistant devolvió ${r.code}" }
                val states = JSONArray(r.body?.string().orEmpty())
                (0 until states.length()).map { states.getJSONObject(it) }
                    .map { it.getString("entity_id") to it.optJSONObject("attributes")?.optString("friendly_name").orEmpty() }
                    .filter { it.first.startsWith("camera.") }
                    .sortedBy { it.second.ifEmpty { it.first } }
            }
        }
    }

    /** Sitio con coordenadas en Home Assistant: zonas (con radio) y personas. */
    data class Place(val entityId: String, val name: String, val latitude: Double, val longitude: Double, val radiusMeters: Double?)

    /** Zonas y personas con posicion, para mostrarlas en el mapa de la geovalla. */
    suspend fun listPlaces(): Result<List<Place>> = withContext(Dispatchers.IO) {
        runCatching {
            check(HaConfig.isConfigured()) { "Home Assistant sin configurar" }
            client.newCall(
                Request.Builder()
                    .url("${HaConfig.url}/api/states")
                    .header("Authorization", "Bearer ${HaConfig.token}")
                    .get()
                    .build()
            ).execute().use { r ->
                check(r.isSuccessful) { "Home Assistant devolvió ${r.code}" }
                val states = JSONArray(r.body?.string().orEmpty())
                (0 until states.length()).mapNotNull { i ->
                    val st = states.getJSONObject(i)
                    val id = st.getString("entity_id")
                    if (!id.startsWith("zone.") && !id.startsWith("person.")) return@mapNotNull null
                    val attrs = st.optJSONObject("attributes") ?: return@mapNotNull null
                    if (!attrs.has("latitude") || !attrs.has("longitude")) return@mapNotNull null
                    Place(
                        id, attrs.optString("friendly_name").ifEmpty { id },
                        attrs.getDouble("latitude"), attrs.getDouble("longitude"),
                        if (id.startsWith("zone.")) attrs.optDouble("radius").takeUnless { it.isNaN() } else null
                    )
                }
            }
        }
    }

    fun hasConfiguration(): Boolean = HaConfig.isConfigured()
}
