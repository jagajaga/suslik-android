/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import me.jagajaga.suslik.map.SusMapController
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen

/** One fixed location, with zoom buttons so a swipe still scrolls the result. */
internal class AgentMapView(ctx: Context, lat: Double, lon: Double) : FrameLayout(ctx) {
  private val point = LatLng(lat, lon)
  private var zoom = 14.0
  private var map: MapLibreMap? = null
  private var surface: MapView? = null
  private val status = TextView(ctx).apply {
    gravity = Gravity.CENTER
    setTextColor(Theme.textAccentColor())
    setBackgroundColor(Theme.getColor(ColorId.filling))
  }

  init {
    outlineProvider = object : ViewOutlineProvider() {
      override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, Screen.dp(12f).toFloat())
      }
    }
    clipToOutline = true
    val size = Screen.dp(40f)
    addView(ImageView(ctx).apply {
      setImageResource(R.drawable.baseline_location_on_24)
      setColorFilter(Theme.getColor(ColorId.iconActive))
      translationY = -size * .42f
    }, LayoutParams(size, size, Gravity.CENTER))
    addView(status, LayoutParams(-1, -1))
  }

  fun changeZoom(amount: Int) {
    zoom = (zoom + amount).coerceIn(2.0, 18.0)
    map?.easeCamera(CameraUpdateFactory.newLatLngZoom(point, zoom), 260)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    MapLibre.getInstance(context.applicationContext)
    // RecyclerView can detach and reattach a holder without rebinding it.
    val view = MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true))
    surface = view
    status.visibility = VISIBLE
    status.text = "Loading map…"
    addView(view, 0, LayoutParams(-1, -1))
    view.onCreate(null)
    view.onStart()
    view.onResume()
    view.addOnDidFailLoadingMapListener {
      if (surface === view) {
        status.text = "Map unavailable"
        status.visibility = VISIBLE
      }
    }
    view.getMapAsync { ready ->
      if (surface !== view) return@getMapAsync
      map = ready
      ready.uiSettings.apply {
        setAllGesturesEnabled(false)
        isLogoEnabled = false
        isAttributionEnabled = true
      }
      ready.moveCamera(CameraUpdateFactory.newLatLngZoom(point, zoom))
      ready.setStyle(SusMapController.mapStyle()) { style ->
        if (surface !== view) return@setStyle
        // The dark basemap draws grey road names on near-black streets.
        if (Theme.isDark()) {
          style.layers.filterIsInstance<SymbolLayer>().forEach {
            it.setProperties(PropertyFactory.textColor(Theme.textAccentColor()))
          }
        }
        status.visibility = GONE
      }
    }
  }

  override fun onDetachedFromWindow() {
    val old = surface
    surface = null
    map = null
    old?.let {
      it.onPause()
      it.onStop()
      it.onDestroy()
      removeView(it)
    }
    super.onDetachedFromWindow()
  }
}
