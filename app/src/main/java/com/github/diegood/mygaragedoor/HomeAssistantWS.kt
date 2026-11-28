package com.github.diegood.mygaragedoor

import android.content.Context
import android.content.Intent
import android.os.Handler // Importar Handler
import android.os.Looper // Importar Looper
import android.util.Log
import okhttp3.*
import org.json.JSONObject
import org.json.JSONArray
// import java.util.concurrent.CopyOnWriteArrayList // No parece usarse, se puede quitar si no es necesario

object HomeAssistantWS {
    private var webSocket: WebSocket? = null
    // Ultimo estado conocido de cada entidad seguida y estado combinado resultante
    private val entityStates = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var lastStatus: GarageStatus? = null
    private var isConnecting = false 
    private var isConnected = false 
    private var appContext: Context? = null 
    private var messageIdCounter = GET_STATES_ID + 1 // Asegurar que los comandos empiecen después de los IDs fijos
    private const val SUBSCRIBE_ID = 1
    private const val GET_STATES_ID = 2

    // ++ Reconnection Logic ++
    private val reconnectHandler = Handler(Looper.getMainLooper())
    private var reconnectAttempts = 0
    private const val MAX_RECONNECT_ATTEMPTS = 10 // Limitar intentos
    private const val INITIAL_RECONNECT_DELAY_MS = 5000L // 5 segundos iniciales
    private const val MAX_RECONNECT_DELAY_MS = 60000L // 1 minuto máximo
    private var isManualDisconnect = false // Para evitar reconexión si desconectamos manualmente

    private val reconnectRunnable = Runnable {
        Log.d("HA_WS_Reconnect", "Ejecutando intento de reconexión #$reconnectAttempts")
        connect() // Intentar conectar de nuevo
    }
    // -- End Reconnection Logic --

    const val ACTION_GARAGE_STATE_CHANGED = "com.github.diegood.mygaragedoor.ACTION_GARAGE_STATE_CHANGED"
    const val EXTRA_IS_OPEN = "com.github.diegood.mygaragedoor.EXTRA_IS_OPEN"
    const val EXTRA_PHASE = "com.github.diegood.mygaragedoor.EXTRA_PHASE"

    fun init(context: Context) {
        appContext = context.applicationContext
        Log.d("HA_WS", "HomeAssistantWS inicializado con contexto.")
    }

    /** true = abierto (contacto), null = desconocido. */
    fun getCurrentState(): Boolean? = lastStatus?.isOpen

    /** Estado combinado (fase, %, coche), null si aun no se conoce. */
    fun getCurrentStatus(): GarageStatus? = lastStatus
    
    // Función para forzar una actualización del estado desde Home Assistant
    fun forceStateUpdate() {
        if (!isConnected) {
            Log.d("HA_WS", "No se puede forzar actualización: no está conectado")
            connect() // Intentar conectar si no está conectado
            return
        }
        
        val getStatesMessage = """
        {
            "id": $GET_STATES_ID,
            "type": "get_states"
        }
        """.trimIndent()
        Log.d("HA_WS", "Forzando actualización de estados (ID: $GET_STATES_ID)")
        webSocket?.send(getStatesMessage)
    }

    fun connect() {
        if (appContext == null) {
             Log.e("HA_WS_Connect", "Error: Intento de conexión antes de llamar a init().")
             return
        }
        // Evitar múltiples llamadas concurrentes a connect()
        if (isConnecting) {
             Log.d("HA_WS_Connect", "Intento de conexión omitido: ya se está conectando.")
             return
        }
         if (isConnected) {
             Log.d("HA_WS_Connect", "Intento de conexión omitido: ya está conectado.")
             // Si ya está conectado, reseteamos los intentos por si acaso
             resetReconnectAttempts()
             return
         }

        isConnecting = true
        isManualDisconnect = false // Resetear al intentar conectar
        Log.d("HA_WS_Connect", "Estableciendo nueva conexión WebSocket...")

        val client = OkHttpClient()
        // Configuracion introducida por el usuario (no compilada en la app)
        if (!HaConfig.isConfigured()) {
            Log.w("HA_WS", "Home Assistant sin configurar: no se conecta.")
            isConnecting = false
            return
        }
        val url = HaConfig.url.replaceFirst("http", "ws") + "/api/websocket"
        val token = HaConfig.token

        val request = Request.Builder()
            .url(url)
            .build()

        // Cancelar cualquier reintento pendiente antes de crear un nuevo socket
        reconnectHandler.removeCallbacks(reconnectRunnable)

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                isConnecting = false
                // ++ Resetear intentos al conectar exitosamente ++
                resetReconnectAttempts()
                Log.d("HA_WS", "Conexión WebSocket establecida.")

                webSocket.send("{\"type\": \"auth\", \"access_token\": \"$token\"}")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "auth_required" -> Log.d("HA_WS", "Autenticación requerida")
                        "auth_ok" -> {
                            Log.d("HA_WS", "Autenticación exitosa")
                            // Asegurarse de resetear intentos aquí también por si acaso
                            resetReconnectAttempts()

                            val subscriptionMessage = """
                            {
                                "id": $SUBSCRIBE_ID,
                                "type": "subscribe_events",
                                "event_type": "state_changed"
                            }
                            """.trimIndent()
                            Log.d("HA_WS", "Enviando subscripción a state_changed (ID: $SUBSCRIBE_ID)")
                            webSocket.send(subscriptionMessage)


                            val getStatesMessage = """
                            {
                                "id": $GET_STATES_ID,
                                "type": "get_states"
                            }
                            """.trimIndent()
                            Log.d("HA_WS", "Solicitando estados actuales (ID: $GET_STATES_ID)")
                            webSocket.send(getStatesMessage)
                        }
                        "event" -> {
                            if (json.optInt("id") == SUBSCRIBE_ID && json.has("event")) {
                                val event = json.getJSONObject("event")
                                if (event.optString("event_type") == "state_changed" && event.has("data")) {
                                    val eventData = event.getJSONObject("data")
                                    val entityId = eventData.optString("entity_id")
                                    if (entityId in HaConfig.watchedEntities && eventData.has("new_state") && !eventData.isNull("new_state")) {
                                        val stateStr = eventData.getJSONObject("new_state").optString("state", "unknown")
                                        Log.d("HA_WS_Event", "Cambio de estado para $entityId: $stateStr")
                                        entityStates[entityId] = stateStr
                                        recomputeAndNotify()
                                    }
                                }
                            }
                        }
                        "result" -> {
                            val resultId = json.optInt("id")
                            val success = json.optBoolean("success", false)
                            // Log.d("HA_WS_Result", "Resultado recibido para ID: $resultId, Success: $success") // Log menos verboso

                            if (resultId == GET_STATES_ID && success && json.has("result")) {
                                Log.d("HA_WS_Result", "Procesando resultado de get_states (ID: $GET_STATES_ID)")
                                val results = json.getJSONArray("result")
                                val watched = HaConfig.watchedEntities
                                for (i in 0 until results.length()) {
                                    val entityState = results.getJSONObject(i)
                                    val entityId = entityState.optString("entity_id")
                                    if (entityId in watched) {
                                        entityStates[entityId] = entityState.optString("state", "unknown")
                                    }
                                }
                                if (!entityStates.containsKey(HaConfig.stateEntityId)) {
                                    Log.w("HA_WS_Result", "No se encontró ${HaConfig.stateEntityId} en get_states.")
                                }
                                recomputeAndNotify()
                            } else if (!success) {
                                val error = json.optJSONObject("error")
                                Log.e("HA_WS_Result", "Comando fallido (ID: $resultId): ${error?.optString("message", "Unknown error")}")
                            }
                        }
                        "pong" -> {
                            Log.d("HA_WS", "Pong recibido (ID: ${json.optInt("id")})")
                        }
                        else -> Log.d("HA_WS", "Tipo de mensaje no manejado: ${json.optString("type")}")
                    }
                } catch (e: Exception) {
                    Log.e("HA_WS", "Error procesando mensaje: ${e.message}", e)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                isConnecting = false
                Log.e("HA_WS", "Error en conexión WebSocket: ${t.message}", t)
                // ++ Programar reintento en caso de fallo ++
                scheduleReconnect()
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                isConnecting = false
                Log.d("HA_WS", "WebSocket cerrándose: $code / $reason")
                webSocket.close(1000, null) // Asegurar cierre limpio
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                isConnecting = false
                Log.d("HA_WS", "WebSocket cerrado: $code / $reason")
                // ++ Programar reintento si se cierra inesperadamente ++
                scheduleReconnect()
            }
        })
        // Limpiar referencia al cliente OkHttp para evitar fugas
        // client.dispatcher.executorService.shutdown() // Considera si esto es necesario o si OkHttp lo maneja bien
    }

    // Recalcula el estado combinado y avisa (app, widget) si ha cambiado
    private fun recomputeAndNotify() {
        val newStatus = if (entityStates.containsKey(HaConfig.stateEntityId)) GarageStatus.from(entityStates) else null
        if (newStatus == lastStatus) return
        lastStatus = newStatus
        Log.i("HA_WS_State", "Estado actualizado a: ${newStatus?.phase} ${newStatus?.percent}%. Enviando broadcast.")
        val intent = Intent(ACTION_GARAGE_STATE_CHANGED).apply {
            putExtra(EXTRA_IS_OPEN, newStatus?.isOpen ?: false)
            putExtra(EXTRA_PHASE, newStatus?.phase?.name)
            `package` = appContext?.packageName
        }
        appContext?.sendBroadcast(intent)
    }

    /** Pulsacion unica (widget, notificacion): abre si esta cerrado/cerrandose, si no cierra. */
    fun sendToggleCommand() {
        val target = lastStatus?.toggleTarget
        if (target == null) {
            Log.w("HA_WS_Command", "Estado desconocido: no se envía ninguna orden.")
            forceStateUpdate()
            return
        }
        sendMoveCommand(target)
    }

    /** Lanza el script verificado de Home Assistant con el objetivo pedido. */
    fun sendMoveCommand(target: GarageStatus.Target) {
        if (!isConnected || webSocket == null) {
            Log.w("HA_WS_Command", "No se puede enviar la orden: WebSocket no conectado.")
            if (!isConnecting && reconnectAttempts == 0) connect()
            return
        }
        val commandId = messageIdCounter++
        val command = JSONObject()
            .put("id", commandId)
            .put("type", "call_service")
            .put("domain", "script")
            .put("service", "turn_on")
            .put("target", JSONObject().put("entity_id", HaConfig.scriptEntityId))
            .put("service_data", JSONObject().put("variables", JSONObject().put("objetivo", target.objetivo)))
        Log.d("HA_WS_Command", "Enviando ${target.objetivo} a ${HaConfig.scriptEntityId} (ID: $commandId)")
        webSocket?.send(command.toString())
    }

    fun disconnect() {
        Log.d("HA_WS", "Solicitando desconexión manual del WebSocket.")
        isManualDisconnect = true // Marcar como desconexión manual
        reconnectHandler.removeCallbacks(reconnectRunnable) // Cancelar reintentos pendientes
        webSocket?.close(1000, "Client requested disconnect")
        webSocket = null
        isConnected = false
        isConnecting = false
        reconnectAttempts = 0 // Resetear intentos al desconectar manualmente
        entityStates.clear()
        lastStatus = null
    }

    // ++ Reconnection Helper Methods ++
    private fun scheduleReconnect() {
        // No reintentar si nos desconectamos manualmente o si ya estamos conectados/conectando
        if (isManualDisconnect || isConnected || isConnecting) {
            Log.d("HA_WS_Reconnect", "Reconexión omitida. ManualDisconnect: $isManualDisconnect, Connected: $isConnected, Connecting: $isConnecting")
            return
        }

        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            Log.w("HA_WS_Reconnect", "Se alcanzó el máximo número de intentos de reconexión ($MAX_RECONNECT_ATTEMPTS).")
            reconnectAttempts = 0 // Resetear para futuros intentos si es necesario
            return
        }

        reconnectAttempts++
        // Calcular delay con backoff exponencial
        val delay = (INITIAL_RECONNECT_DELAY_MS * Math.pow(2.0, (reconnectAttempts - 1).toDouble())).toLong()
        val cappedDelay = delay.coerceAtMost(MAX_RECONNECT_DELAY_MS) // Limitar al máximo

        Log.d("HA_WS_Reconnect", "Programando intento de reconexión #$reconnectAttempts en ${cappedDelay / 1000} segundos.")
        reconnectHandler.postDelayed(reconnectRunnable, cappedDelay)
    }

    private fun resetReconnectAttempts() {
        if (reconnectAttempts > 0) {
            Log.d("HA_WS_Reconnect", "Reseteando intentos de reconexión.")
            reconnectAttempts = 0
            reconnectHandler.removeCallbacks(reconnectRunnable) // Cancelar cualquier reintento pendiente
        }
    }
    // -- End Reconnection Helper Methods --
}