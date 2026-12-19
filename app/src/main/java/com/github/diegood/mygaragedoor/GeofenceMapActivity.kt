package com.github.diegood.mygaragedoor

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Elige en el mapa (OpenStreetMap, sin clave de API) el centro y el radio de la geovalla.
 * El centro es el punto bajo la chincheta fija; se guarda solo en el telefono.
 * Muestra tambien las zonas y personas de Home Assistant como referencia.
 */
class GeofenceMapActivity : AppCompatActivity() {

    private lateinit var map: MapView
    private lateinit var slider: Slider
    private lateinit var radiusLabel: TextView
    private val circle = Polygon()
    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.geofence_map_title)
        // Politica de teselas de OSM: identificarse con un User-Agent propio
        Configuration.getInstance().userAgentValue = packageName

        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val saved = HaConfig.geofenceZone

        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
        }
        circle.fillPaint.color = Color.argb(60, 33, 150, 243)
        circle.outlinePaint.color = Color.rgb(33, 150, 243)
        circle.outlinePaint.strokeWidth = 3 * density
        circle.infoWindow = null
        map.overlays.add(circle)
        map.addMapListener(object : MapListener {
            override fun onScroll(event: ScrollEvent?) = true.also { drawCircle() }
            override fun onZoom(event: ZoomEvent?) = true.also { drawCircle() }
        })

        val pin = ImageView(this).apply {
            setImageResource(R.drawable.ic_map_pin)
            contentDescription = getString(R.string.geofence_map_center)
        }
        val pinSize = (40 * density).toInt()
        val mapFrame = FrameLayout(this).apply {
            addView(map, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            // La punta del icono esta a 22/24 de su alto: subirlo para que la punta caiga en el centro
            addView(pin, FrameLayout.LayoutParams(pinSize, pinSize, Gravity.CENTER).apply { bottomMargin = pinSize * 10 / 24 })
        }

        radiusLabel = TextView(this).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        }
        slider = Slider(this).apply {
            valueFrom = 50f
            valueTo = 1000f
            stepSize = 10f
            isTickVisible = false
            value = (saved?.radiusMeters ?: HaConfig.DEFAULT_RADIUS).coerceIn(valueFrom, valueTo)
            contentDescription = getString(R.string.geofence_map_radius_label)
            addOnChangeListener { _, _, _ -> drawCircle() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.geofence_map_my_location)
                setOnClickListener { centerOnMyLocation() }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = pad / 2 })
            addView(MaterialButton(context).apply {
                text = getString(R.string.settings_save)
                setOnClickListener { save() }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(context).apply { setText(R.string.geofence_map_hint) })
            addView(radiusLabel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad / 2 })
            addView(slider)
            addView(buttons)
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(mapFrame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(panel)
        })
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        if (saved != null) {
            map.controller.setZoom(17.0)
            map.controller.setCenter(GeoPoint(saved.latitude, saved.longitude))
        } else {
            map.controller.setZoom(4.0)
        }
        drawCircle()
        showHomeAssistantPlaces(centerOnHome = saved == null)
    }

    /**
     * Zonas (circulo gris con su radio) y personas de Home Assistant. Tocar una zona la usa
     * como geovalla: centro y radio. Sin zona guardada, se abre en zone.home (o en mi ubicacion).
     */
    private fun showHomeAssistantPlaces(centerOnHome: Boolean) {
        scope.launch {
            val places = GarageApi.listPlaces().getOrElse {
                if (centerOnHome) centerOnMyLocation()
                return@launch
            }
            places.forEach { place ->
                val point = GeoPoint(place.latitude, place.longitude)
                place.radiusMeters?.let { radius ->
                    // Debajo del circulo de la geovalla (que es el overlay 0)
                    map.overlays.add(0, Polygon().apply {
                        points = Polygon.pointsAsCircle(point, radius)
                        fillPaint.color = Color.argb(30, 120, 120, 120)
                        outlinePaint.color = Color.argb(140, 120, 120, 120)
                        outlinePaint.strokeWidth = 2 * resources.displayMetrics.density
                        infoWindow = null
                    })
                }
                map.overlays.add(Marker(map).apply {
                    position = point
                    title = place.name
                    setAnchor(Marker.ANCHOR_CENTER, if (place.radiusMeters != null) Marker.ANCHOR_CENTER else Marker.ANCHOR_BOTTOM)
                    if (place.radiusMeters != null) {
                        setTextIcon(place.name)
                        setOnMarkerClickListener { _, _ -> useZone(place); true }
                    }
                })
            }
            val home = places.firstOrNull { it.entityId == "zone.home" }
            if (centerOnHome) {
                if (home != null) useZone(home) else centerOnMyLocation()
            }
            map.invalidate()
        }
    }

    private fun useZone(place: GarageApi.Place) {
        place.radiusMeters?.let { r ->
            // El deslizador solo acepta multiplos de su paso dentro de su rango
            slider.value = (Math.round(r / slider.stepSize) * slider.stepSize).toFloat().coerceIn(slider.valueFrom, slider.valueTo)
        }
        map.controller.setZoom(17.0)
        map.controller.setCenter(GeoPoint(place.latitude, place.longitude))
        drawCircle()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun drawCircle() {
        val center = map.mapCenter
        circle.points = Polygon.pointsAsCircle(GeoPoint(center.latitude, center.longitude), slider.value.toDouble())
        radiusLabel.text = getString(R.string.geofence_map_radius, slider.value.toInt())
        map.invalidate()
    }

    @SuppressLint("MissingPermission") // comprobado justo antes
    private fun centerOnMyLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, R.string.geofence_map_no_location, Toast.LENGTH_LONG).show()
            return
        }
        // getCurrentLocation pide la posicion ahora; lastLocation suele venir vacia si nadie la uso hace poco
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc ->
            if (loc == null) {
                Toast.makeText(this, R.string.geofence_map_no_location, Toast.LENGTH_LONG).show()
                return@addOnSuccessListener
            }
            map.controller.setZoom(17.0)
            map.controller.animateTo(GeoPoint(loc.latitude, loc.longitude))
        }
    }

    private fun save() {
        val center = map.mapCenter
        HaConfig.geofenceZone = HaConfig.Zone(center.latitude, center.longitude, slider.value)
        // shortcut: la zona nueva se registra en la proxima conexion a Android Auto, no si ya esta conectado
        Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onResume() { super.onResume(); map.onResume() }
    override fun onPause() { map.onPause(); super.onPause() }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}
