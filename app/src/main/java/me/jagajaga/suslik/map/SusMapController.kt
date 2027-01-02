/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.map

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusLinks
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.DoubleHeaderView
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.NavigationController
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.theme.ThemeDelegate
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import org.thunderdog.challegram.widget.ShadowView
import kotlin.concurrent.thread

/**
 * The meetings map (design 17): MapLibre under Telegram X's header ("N meetings in M places"), pins clustered in the
 * theme's accent colour, and a bottom panel with the chosen place and its meetings in chat-list rows (tap opens the
 * meeting). Optionally one person's meetings, or centred on one meeting.
 */
// feature: meetings.map
class SusMapController(context: Context, tdlib: Tdlib, private val person: String? = null, private val focus: String? = null) :
  ViewController<Void>(context, tdlib), Menu, View.OnClickListener {

  private lateinit var mapView: MapView
  private var map: MapLibreMap? = null
  /** Liquid glass (ui/glass): decided when the page is built. */
  private val glass = me.jagajaga.suslik.ui.glass.Glass.on()
  private lateinit var panel: CustomRecyclerView
  /** How far the glass panel floats above the bottom edge (0 without glass). */
  private fun panelLift(): Int = if (glass) Screen.dp(me.jagajaga.suslik.ui.glass.Glass.SHEET_MARGIN_DP + panelGap()) else 0
  /** Room under the panel besides its margin: none in the flat look. */
  private fun panelGap(): Float = if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) 0f else 16f
  private lateinit var panelShadow: ShadowView
  private lateinit var adapter: SettingsAdapter
  private var headerCell: DoubleHeaderView? = null

  private var all: List<MapPoint> = emptyList()
  private var looks: Map<String, Pair<String, String>> = emptyMap()
  private var places: List<MapPlace> = emptyList()
  private var selected: MapPlace? = null
  private var query = ""
  private var loaded = false
  private var cameraSet = false

  override fun getId(): Int = R.id.controller_suslikMap
  override fun getName(): CharSequence = "Map"
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK
  override fun getMenuId(): Int = R.id.menu_search
  override fun getSearchHint(): Int = R.string.Search

  private fun subtitle(): String = if (!loaded) "Loading…" else MapPlaces.summary(places)

  // liquid: the bar in the glass bars' colours (white / Night Blue's filling), as every other page; the map's GL surface
  // cannot be recorded into the frosted blur, so it is the bar's colour without the blur.
  override fun getHeaderColorId(): Int = if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) ColorId.background else if (glass) ColorId.filling else super.getHeaderColorId()
  override fun getHeaderIconColorId(): Int = if (glass) ColorId.icon else super.getHeaderIconColorId()
  override fun getHeaderTextColorId(): Int = if (glass) ColorId.text else super.getHeaderTextColorId()

  override fun getCustomHeaderCell(): View = headerCell ?: DoubleHeaderView(context()).also {
    it.setThemedTextColor(this)
    it.initWithMargin(Screen.dp(49f), true)
    it.setTitle(getName())
    it.setSubtitle(subtitle())
    headerCell = it
  }

  override fun onCreateView(context: Context): View {
    val content = FrameLayout(context)
    content.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    ViewSupport.setThemedBackground(content, ColorId.background, this)

    MapLibre.getInstance(context.applicationContext)
    mapView = MapView(context)
    mapView.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    mapView.onCreate(null)
    mapView.onStart()
    mapView.onResume()
    content.addView(mapView)

    panel = Views.inflate(context, R.layout.recycler_custom, content) as CustomRecyclerView
    panel.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
    panel.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM)
    if (glass) {
      // liquid: the place and its meetings on a floating glass card over the map (as the option sheets)
      panel.background = me.jagajaga.suslik.ui.glass.GlassDrawable(me.jagajaga.suslik.ui.glass.GlassDrawable.SHAPE_ROUND,
        me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.filling, 0f, me.jagajaga.suslik.ui.glass.Glass.SHEET_RADIUS_DP)
      panel.clipToOutline = true
      val m = Screen.dp(me.jagajaga.suslik.ui.glass.Glass.SHEET_MARGIN_DP)
      (panel.layoutParams as FrameLayout.LayoutParams).setMargins(m, 0, m, m + Screen.dp(panelGap()))
    } else {
      ViewSupport.setThemedBackground(panel, ColorId.filling, this)
    }
    adapter = object : SettingsAdapter(this) {
      override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) {
        view.setData(item.stringValue)
      }

      override fun initCustom(parent: ViewGroup): SettingHolder = SettingHolder(BetterChatView(context, tdlib).apply {
        id = R.id.btn_suslikMapMeeting
        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(ROW_HEIGHT))
        Views.setClickable(this)
        RippleSupport.setSimpleWhiteBackground(this, this@SusMapController)
        setOnClickListener(this@SusMapController)
        attach()
      })

      override fun setCustom(item: ListItem, holder: SettingHolder, position: Int) = bindMeeting(item, holder.itemView as BetterChatView)
    }
    panel.adapter = adapter
    content.addView(panel)

    panelShadow = ShadowView(context)
    panelShadow.setSimpleTopShadow(true, this)
    panelShadow.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ShadowView.simpleTopShadowHeight(), Gravity.BOTTOM)
    content.addView(panelShadow)

    mapView.getMapAsync { m ->
      map = m
      m.uiSettings.isLogoEnabled = false
      m.uiSettings.isAttributionEnabled = true
      placeAttribution(m)
      m.uiSettings.isRotateGesturesEnabled = false
      m.uiSettings.isTiltGesturesEnabled = false
      m.addOnMapClickListener { latLng -> onMapClick(m, latLng); true }
      applyStyle()
    }
    ThemeManager.instance().addThemeListener(this)
    org.thunderdog.challegram.telegram.TGLegacyManager.instance().addEmojiListener(emojiListener)
    load()
    return content
  }

  private fun load() {
    if (SusDemo.isActive) {
      looks = MapDemo.looks
      show(MapDemo.recordings.let { list -> if (person != null) list.take(5) else list })
      return
    }
    val app = context.applicationContext
    thread(name = "suslik-map", isDaemon = true) {
      val result = runCatching { Prefs(app).api(ServerApi.screenReads).recent(limit = 5000, person = person) }
      UI.post {
        if (isDestroyed) return@post
        result.onSuccess { show(it) }.onFailure { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(it), android.widget.Toast.LENGTH_LONG) }
      }
    }
  }

  private fun show(rows: List<RemoteRecording>) {
    all = rows.filter { it.done && it.place?.hasCoords == true }.map { r ->
      MapPoint(r.id, r.title ?: r.filename, r.place!!.label, r.place!!.lat!!, r.place!!.lng!!, r.meetingStart)
    }
    loaded = true
    refresh()
  }

  private fun refresh() {
    places = MapPlaces.group(MapPlaces.filter(all, query))
    selected = selected?.let { s -> places.firstOrNull { it.label == s.label } } ?: MapPlaces.initial(places, focus)
    headerCell?.setSubtitle(subtitle())
    rebuildPanel()
    map?.style?.let { showPins(it) }
  }

  // Bottom panel: the place, then its meetings.

  private fun rebuildPanel() {
    val place = selected
    val items = ArrayList<ListItem>()
    if (place != null) {
      items.add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMapPlace, R.drawable.baseline_location_on_24, place.name, false)
        .setStringValue(listOf(place.area, MapPlaces.meetingsLabel(place.meetings.size)).filter { it.isNotEmpty() }.joinToString(" · ")))
      place.meetings.forEach { m -> items.add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMapMeeting).setData(m)) }
    } else if (loaded) {
      items.add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, "No meetings with a place yet", false))
    }
    adapter.setItems(items, false)
    val parentHeight = (panel.parent as? View)?.height?.takeIf { it > 0 } ?: Screen.currentHeight()
    val wanted = if (place != null) Screen.dp(PLACE_HEIGHT) + place.meetings.size * Screen.dp(ROW_HEIGHT) else if (loaded) Screen.dp(PLACE_HEIGHT) else 0
    val height = wanted.coerceAtMost((parentHeight * 0.42f).toInt().coerceAtLeast(Screen.dp(PLACE_HEIGHT + ROW_HEIGHT)))
    panel.layoutParams = (panel.layoutParams as FrameLayout.LayoutParams).also { it.height = height }
    panelShadow.layoutParams = (panelShadow.layoutParams as FrameLayout.LayoutParams).also { it.bottomMargin = height }
    panelShadow.visibility = if (height > 0 && !glass) View.VISIBLE else View.GONE
    map?.let(::placeAttribution)
  }

  /** The map's credits: just above the panel, in the quiet text's colour. */
  private fun placeAttribution(m: MapLibreMap) {
    m.uiSettings.setAttributionMargins(Screen.dp(8f), 0, 0, panel.layoutParams.height + Screen.dp(4f) + panelLift())
    m.uiSettings.setAttributionTintColor(Theme.getColor(ColorId.textLight))
  }

  private fun bindMeeting(item: ListItem, row: BetterChatView) {
    val m = item.data as MapPoint
    row.tag = item
    val (emoji, summary) = looks[m.id] ?: ("🎙" to m.label.substringBefore(','))
    val accent = (m.id.hashCode() and 0x7fffffff) % 7
    row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent), Letters(emoji)))
    row.setTitle(m.title)
    row.setSubtitle(summary)
    row.setTime(day(m.start))
  }

  /** The phone's day of a place's visit (its own day, not the UTC one). */
  private fun day(iso: String?): String = me.jagajaga.suslik.core.When.day(iso) ?: ""

  override fun onClick(v: View) {
    val m = (v.tag as? ListItem)?.data as? MapPoint ?: return
    (context() as? MainActivity)?.let { SusLinks.route(it, SusLink.meeting(m.id)) }
  }

  // The map.

  private fun applyStyle() {
    val m = map ?: return
    m.setStyle(mapStyle()) { style -> showPins(style) }
  }

  private fun showPins(style: Style) {
    val m = map ?: return
    val features = places.flatMap { p -> p.meetings.map { pt -> Feature.fromGeometry(Point.fromLngLat(pt.lng, pt.lat)).apply { addStringProperty("id", pt.id) } } }
    val data = FeatureCollection.fromFeatures(features)
    val source = style.getSourceAs<GeoJsonSource>(SOURCE)
    if (source != null) {
      source.setGeoJson(data)
    } else {
      style.addSource(GeoJsonSource(SOURCE, data, GeoJsonOptions().withCluster(true).withClusterRadius(44).withClusterMaxZoom(15)))
      val flat = me.jagajaga.suslik.ui.glass.DeepGlass.on()
      val roles = me.jagajaga.suslik.ui.glass.Expressive.roles()
      val accent = if (flat) roles.primary else Theme.getColor(ColorId.iconActive)
      val countColor = if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > .6) Color.BLACK else Color.WHITE // Night Black's accent is white
      style.addLayer(CircleLayer("clusters", SOURCE).withProperties(
        PropertyFactory.circleColor(accent),
        PropertyFactory.circleRadius(Expression.step(Expression.coalesce(Expression.get("point_count"), Expression.literal(1)),
          Expression.literal(17), Expression.stop(10, 19), Expression.stop(50, 23))),
        PropertyFactory.circleStrokeColor(if (flat) roles.surface else countColor), PropertyFactory.circleStrokeWidth(2f),
      ))
      style.addLayer(SymbolLayer("cluster-count", SOURCE).withProperties(
        PropertyFactory.textField(Expression.toString(Expression.coalesce(Expression.get("point_count"), Expression.literal(1)))),
        PropertyFactory.textFont(arrayOf("Noto Sans Bold")), PropertyFactory.textSize(14f),
        PropertyFactory.textColor(if (flat) roles.onPrimary else countColor), PropertyFactory.textAllowOverlap(true), PropertyFactory.textIgnorePlacement(true),
      ))
    }
    if (!cameraSet && loaded) {
      cameraSet = true
      val center = selected ?: return
      val near = MapPlaces.around(places, center, km = 8.0)
      val bottom = panel.layoutParams.height + Screen.dp(24f) + panelLift()
      if (near.size <= 1) {
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center.lat, center.lng), 14.0))
      } else {
        val b = LatLngBounds.Builder()
        near.forEach { b.include(LatLng(it.lat, it.lng)) }
        m.moveCamera(CameraUpdateFactory.newLatLngBounds(b.build(), Screen.dp(56f), Screen.dp(56f), Screen.dp(56f), bottom))
      }
    }
  }

  private fun onMapClick(m: MapLibreMap, latLng: LatLng) {
    val style = m.style ?: return
    val pt = m.projection.toScreenLocation(latLng)
    val slop = Screen.dp(20f)
    val hits = m.queryRenderedFeatures(RectF(pt.x - slop, pt.y - slop, pt.x + slop, pt.y + slop), "clusters")
    val hit = hits.firstOrNull() ?: return
    if (hit.hasProperty("point_count")) {
      val source = style.getSourceAs<GeoJsonSource>(SOURCE) ?: return
      val leaves = source.getClusterLeaves(hit, 1000, 0).features().orEmpty().mapNotNull { it.getStringProperty("id") }.toSet()
      val placesHit = places.filter { p -> p.meetings.any { it.id in leaves } }
      if (placesHit.size == 1) {
        select(placesHit[0])
      } else {
        val zoom = source.getClusterExpansionZoom(hit).toDouble()
        val at = (hit.geometry() as? Point)?.let { LatLng(it.latitude(), it.longitude()) } ?: latLng
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(at, zoom + 0.5))
      }
    } else {
      val id = hit.getStringProperty("id")
      places.firstOrNull { p -> p.meetings.any { it.id == id } }?.let(::select)
    }
  }

  private fun select(place: MapPlace) {
    selected = place
    rebuildPanel()
    panel.scrollToPosition(0)
  }

  // Header search: meetings by title or place.

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_search) header.addSearchButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_search) openSearchMode()
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    this.query = query.trim()
    if (loaded) refresh()
  }

  override fun onLeaveSearchMode() {
    super.onLeaveSearchMode()
    if (query.isNotEmpty()) {
      query = ""
      refresh()
    }
  }

  // Lifecycle and gestures.

  override fun onThemeChanged(fromTheme: ThemeDelegate, toTheme: ThemeDelegate) {
    super.onThemeChanged(fromTheme, toTheme)
    if (fromTheme.isDark != toTheme.isDark) applyStyle()
  }

  override fun onActivityPause() {
    super.onActivityPause()
    if (::mapView.isInitialized) {
      mapView.onPause()
      mapView.onStop()
    }
  }

  override fun onActivityResume() {
    super.onActivityResume()
    if (::mapView.isInitialized) {
      mapView.onStart()
      mapView.onResume()
    }
  }

  /** Swipe back from the left edge or over the panel; elsewhere the finger moves the map. */
  override fun canSlideBackFrom(navigationController: NavigationController, x: Float, y: Float): Boolean {
    if (!::panel.isInitialized) return true
    val panelTop = (panel.parent as View).height - panel.layoutParams.height
    return x < Screen.dp(24f) || y >= panelTop
  }

  /** Emoji pictures arrive after the rows are drawn: redraw the avatars then. */
  private val emojiListener = org.thunderdog.challegram.telegram.TGLegacyManager.EmojiLoadListener { _ -> if (::panel.isInitialized) Views.invalidateChildren(panel) }

  override fun destroy() {
    super.destroy()
    ThemeManager.instance().removeThemeListener(this)
    org.thunderdog.challegram.telegram.TGLegacyManager.instance().removeEmojiListener(emojiListener)
    if (::mapView.isInitialized) {
      mapView.onPause()
      mapView.onStop()
      mapView.onDestroy()
    }
    if (::panel.isInitialized) Views.destroyRecyclerView(panel)
  }

  companion object {
    internal fun mapStyle() = if (Theme.isDark()) DARK_STYLE else LIGHT_STYLE

    private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/positron"
    private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"
    private const val SOURCE = "meetings"
    private const val ROW_HEIGHT = me.jagajaga.suslik.ui.glass.ExpressiveRows.HEIGHT
    private const val PLACE_HEIGHT = me.jagajaga.suslik.ui.glass.ExpressiveRows.HEIGHT

    /** suslik://map[/person/<id>|/meeting/<id>]: over whatever is open. */
    @JvmStatic
    fun open(activity: MainActivity, link: SusLink) {
      activity.navigation().navigateTo(SusMapController(activity, activity.currentTdlib(), link.mapPerson(), link.mapMeeting()))
    }
  }
}
