package com.github.diegood.mygaragedoor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

    fun hasConfiguration(): Boolean = HaConfig.isConfigured()
}
