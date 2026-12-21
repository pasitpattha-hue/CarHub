package com.carhub.app.domain

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OsrmNavigationEngineTest {

    private val sampleJson = """
        {
          "code": "Ok",
          "routes": [
            {
              "distance": 1200.0,
              "duration": 180.0,
              "geometry": {
                "type": "LineString",
                "coordinates": [
                  [100.5000, 13.7500],
                  [100.5050, 13.7500],
                  [100.5050, 13.7550]
                ]
              },
              "legs": [
                {
                  "steps": [
                    {
                      "distance": 540.0,
                      "name": "ถนนราชดำเนิน",
                      "maneuver": {
                        "type": "depart",
                        "modifier": "straight",
                        "location": [100.5000, 13.7500]
                      }
                    },
                    {
                      "distance": 555.0,
                      "name": "ถนนสุขุมวิท",
                      "maneuver": {
                        "type": "turn",
                        "modifier": "left",
                        "location": [100.5050, 13.7500]
                      }
                    },
                    {
                      "distance": 0.0,
                      "name": "",
                      "maneuver": {
                        "type": "arrive",
                        "modifier": "",
                        "location": [100.5050, 13.7550]
                      }
                    }
                  ]
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `buildRouteUrl formats lon before lat per OSRM spec`() {
        val url = OsrmNavigationEngine.buildRouteUrl(13.75, 100.5, 13.8, 100.6)
        assertTrue(url.contains("100.500000,13.750000;100.600000,13.800000"))
        assertTrue(url.contains("geometries=geojson"))
        assertTrue(url.contains("steps=true"))
    }

    @Test
    fun `parseRoute and computeProgress handle mid-route, off-route, and arrival`() {
        val route = OsrmNavigationEngine.parseRoute(sampleJson)
        assertNotNull(route)
        route!!
        assertEquals(3, route.points.size)
        assertEquals(3, route.steps.size)

        val mid = OsrmNavigationEngine.computeProgress(route, 13.7500, 100.5025)
        assertFalse(mid.arrived)
        assertTrue(mid.offRouteM < 10.0)
        assertEquals("turn", mid.nextStep?.type)
        assertTrue(mid.distanceToNextStepM > 200.0)
        assertTrue(mid.remainingS > 60.0)

        val offRoute = OsrmNavigationEngine.computeProgress(route, 13.7520, 100.5025)
        assertTrue(offRoute.offRouteM > OsrmNavigationEngine.OFF_ROUTE_THRESHOLD_M)

        val arrived = OsrmNavigationEngine.computeProgress(route, 13.7549, 100.5050)
        assertTrue(arrived.arrived)
    }

    @Test
    fun `thaiInstruction and formatters produce clear Thai guidance`() {
        val leftTurn = NavStep("turn", "left", "ถ.สุขุมวิท", 200.0, 13.75, 100.50)
        assertEquals("เลี้ยวซ้าย เข้าสู่ ถ.สุขุมวิท", OsrmNavigationEngine.thaiInstruction(leftTurn))

        val roundabout = NavStep("roundabout", "right", "", 100.0, 13.75, 100.50, roundaboutExit = 2)
        assertEquals("เข้าวงเวียน ออกทางที่ 2", OsrmNavigationEngine.thaiInstruction(roundabout))

        val arrive = NavStep("arrive", "", "", 0.0, 13.75, 100.50)
        assertEquals("ถึงจุดหมาย", OsrmNavigationEngine.thaiInstruction(arrive))

        assertEquals("450 ม.", OsrmNavigationEngine.formatDistanceTh(448.0))
        assertEquals("2.3 กม.", OsrmNavigationEngine.formatDistanceTh(2300.0))
        assertEquals("1 ชม. 5 นาที", OsrmNavigationEngine.formatDurationTh(3900.0))
        val eta = OsrmNavigationEngine.formatEta(300.0, 1_700_000_000_000L, ZoneId.of("UTC"))
        assertTrue(eta.matches(Regex("""\d{2}:\d{2}""")))
    }
}
