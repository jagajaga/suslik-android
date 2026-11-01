package me.jagajaga.suslik.map

import org.junit.Assert.assertEquals
import org.junit.Test

/** Map places: grouping, the header line, what is shown first (design 17). */
class MapPlacesTest {
  private fun p(id: String, label: String, lat: Double, lng: Double, start: String) = MapPoint(id, "T$id", label, lat, lng, start)

  private val points = listOf(
    p("a1", "100 Example St, Portland, OR 97000", 45.523, -122.676, "2026-10-18"),
    p("a2", "100 Example St, Portland, OR 97000", 45.52302, -122.67602, "2026-10-29"),
    p("b1", "Book café, Pearl District", 45.531, -122.682, "2026-10-30"),
    p("c1", "", 45.52301, -122.67601, "2026-10-01"), // no address, same spot as Example St
    p("n1", "Hotel lobby, Chicago", 41.882, -87.628, "2026-09-01"),
  )

  @Test
  fun groupsByAddressAndSpot() {
    val places = MapPlaces.group(points)
    assertEquals(3, places.size)
    assertEquals("Book café", places[0].name) // newest meeting first
    val street = places[1]
    assertEquals("100 Example St", street.name)
    assertEquals("Portland", street.area)
    assertEquals(listOf("a2", "a1", "c1"), street.meetings.map { it.id })
    assertEquals("5 meetings in 3 places", MapPlaces.summary(places, true))
    assertEquals("5 встреч в 3 местах", MapPlaces.summary(places, false))
    assertEquals("1 meeting in 1 place", MapPlaces.summary(MapPlaces.group(points.take(1)), true))
  }

  @Test
  fun firstViewIsTheCityOfTheChosenPlace() {
    val places = MapPlaces.group(points)
    assertEquals("Book café", MapPlaces.initial(places, null)!!.name)
    val street = MapPlaces.initial(places, "a1")!!
    assertEquals("100 Example St", street.name)
    assertEquals(listOf("Book café", "100 Example St"), MapPlaces.around(places, street).map { it.name })
  }

  @Test
  fun searchesTitlesAndPlaces() {
    assertEquals(listOf("n1"), MapPlaces.filter(points, "chicago").map { it.id })
    assertEquals(listOf("b1"), MapPlaces.filter(points, "Tb1").map { it.id })
    assertEquals(points, MapPlaces.filter(points, "  "))
  }
}
