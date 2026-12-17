package com.carhub.app.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.ParkingLogEntity
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.TriggerSource
import com.carhub.app.data.remote.CarHubGeminiService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WitnessAndOsmEngineTest {

    @Test
    fun `hash chain verifies untampered ledger and rejects tampered block`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WitnessAndDvrEngine.saveLedger(context, WitnessLedgerBundle())

        val c1 = WitnessCase(
            id = "wit_case_1",
            capturedAtEpochMs = 1_766_000_000_000L,
            capturedAtIso = "2026-12-18T00:00:00Z",
            lat = 13.7563,
            lng = 100.5018,
            speedKmh = 60.0,
            headingDeg = 90f,
            imageSha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            violationType = WitnessViolationType.BLACK_SMOKE,
        )
        val b1 = WitnessAndDvrEngine.appendBlockAndSave(context, c1, WitnessBlockOp.GENESIS_CAPTURE)
        assertEquals(1, b1.blocks.size)
        assertEquals(WitnessAndDvrEngine.GENESIS_PREV_HASH, b1.blocks[0].prevBlockHash)
        assertTrue(WitnessAndDvrEngine.verifyBlockChain(b1.blocks))

        val c2 = b1.cases.first().copy(plateNumber = "1กข 1234", plateProvince = "กรุงเทพมหานคร")
        val b2 = WitnessAndDvrEngine.appendBlockAndSave(context, c2, WitnessBlockOp.UPDATE_DETAILS)
        assertEquals(2, b2.blocks.size)
        assertEquals(b1.headBlockHash, b2.blocks[1].prevBlockHash)
        assertTrue(WitnessAndDvrEngine.verifyBlockChain(b2.blocks))

        // Tampering with block 0's GPS coordinate breaks SHA-256 verification
        val tampered = listOf(b2.blocks[0].copy(gpsLat = 13.9999), b2.blocks[1])
        assertFalse(WitnessAndDvrEngine.verifyBlockChain(tampered))
    }

    @Test
    fun `merkle dag mergeLedgers creates MERGE_HEADS when Head Unit and Phone fork offline`() {
        val commonGenesis = WitnessAndDvrEngine.computeBlockHash(
            blockIndex = 0,
            prevBlockHash = WitnessAndDvrEngine.GENESIS_PREV_HASH,
            mergeParentHash = "",
            caseId = "wit_0",
            op = WitnessBlockOp.GENESIS_CAPTURE,
            timestampMs = 1000L,
            deviceNodeId = "node_hu",
            gpsLat = 13.75,
            gpsLng = 100.50,
            imageSha256 = "",
            videoSha256 = "",
            payloadDigest = "d0",
        )
        val gBlock = WitnessChainBlock(
            blockIndex = 0,
            prevBlockHash = WitnessAndDvrEngine.GENESIS_PREV_HASH,
            caseId = "wit_0",
            op = WitnessBlockOp.GENESIS_CAPTURE,
            timestampMs = 1000L,
            deviceNodeId = "node_hu",
            gpsLat = 13.75,
            gpsLng = 100.50,
            payloadDigest = "d0",
            blockHash = commonGenesis,
        )

        val huHash = WitnessAndDvrEngine.computeBlockHash(
            1, commonGenesis, "", "wit_hu", WitnessBlockOp.GENESIS_CAPTURE, 2000L, "node_hu", 13.76, 100.51, "", "", "d1"
        )
        val huBlock = WitnessChainBlock(1, commonGenesis, "", "wit_hu", WitnessBlockOp.GENESIS_CAPTURE, 2000L, "node_hu", 13.76, 100.51, payloadDigest = "d1", blockHash = huHash)
        val huLedger = WitnessLedgerBundle(
            headBlockHash = huHash,
            blocks = listOf(gBlock, huBlock),
            cases = listOf(WitnessCase("wit_hu", 2000L, "2026-12-18T00:00:02Z", 13.76, 100.51, 55.0, null)),
        )

        val phoneHash = WitnessAndDvrEngine.computeBlockHash(
            1, commonGenesis, "", "wit_ph", WitnessBlockOp.GENESIS_CAPTURE, 2500L, "node_phone", 13.77, 100.52, "", "", "d2"
        )
        val phoneBlock = WitnessChainBlock(1, commonGenesis, "", "wit_ph", WitnessBlockOp.GENESIS_CAPTURE, 2500L, "node_phone", 13.77, 100.52, payloadDigest = "d2", blockHash = phoneHash)
        val phoneLedger = WitnessLedgerBundle(
            headBlockHash = phoneHash,
            blocks = listOf(gBlock, phoneBlock),
            cases = listOf(WitnessCase("wit_ph", 2500L, "2026-12-18T00:00:03Z", 13.77, 100.52, 0.0, null)),
        )

        val merged = WitnessAndDvrEngine.mergeLedgers(phoneLedger, huLedger, "node_phone")
        assertEquals(2, merged.cases.size)
        assertTrue(merged.blocks.any { it.op == WitnessBlockOp.MERGE_HEADS })
        assertTrue(WitnessAndDvrEngine.verifyBlockChain(merged.blocks))
    }

    @Test
    fun `DVR matcher and 1584 formatter generate complete proof report`() {
        val candidates = listOf(
            DvrFileCandidate("content://dvr/1", "20261218_000000_F.mp4", 1_000_000L, 1_060_000L, 20_000_000L),
            DvrFileCandidate("content://dvr/2", "20261218_000100_B.mp4", 1_060_000L, 1_120_000L, 20_000_000L),
        )
        val matched = WitnessAndDvrEngine.findBestMatchingDvrSegment(candidates, 1_025_000L)
        assertNotNull(matched)
        assertEquals("content://dvr/1", matched!!.first.uriString)
        assertEquals(25_000L, matched.second)

        val text = WitnessAndDvrEngine.formatOfficial1584ReportText(
            WitnessCase(
                id = "wit_1",
                capturedAtEpochMs = 1_766_000_000_000L,
                capturedAtIso = "2026-12-18T00:00:00Z",
                lat = 13.7563,
                lng = 100.5018,
                speedKmh = 40.0,
                headingDeg = null,
                roadAddress = "ถนนราชดำเนิน กรุงเทพฯ",
                plateNumber = "1กข 9999",
                plateProvince = "กรุงเทพมหานคร",
                vehicleDesc = "รถบรรทุกสีขาว",
                violationType = WitnessViolationType.BLACK_SMOKE,
                violationSummary = "พ่นควันดำหนาทึบขณะเร่งแซง",
                imageSha256 = "abcd1234",
                videoSha256 = "ef567890",
                latestBlockHash = "9999888877776666",
                blockIndex = 3,
                signatureShort = "SigMock123",
            ),
            LocalReporterProfile("ผู้ทดสอบ ระบบ", "0810000000", "1100000000000", "KBANK 000-0-00000-0"),
        )
        assertTrue(text.contains("1กข 9999"))
        assertTrue(text.contains("https://maps.google.com/?q=13.756300,100.501800"))
        assertTrue(text.contains("Photo SHA-256: abcd1234"))
        assertTrue(text.contains("Video SHA-256: ef567890"))
        assertTrue(text.contains("Chain Block #3"))
    }

    @Test
    fun `OsmRoadContributorEngine clips Home and Work geofences and infers parking tags`() {
        val homeFence = GeofenceEntity("gf_home", "Home", GeofenceLabelType.HOME, 13.7000, 100.5000, 150.0, true, true, "")
        val points = listOf(
            GpxTrackPoint(13.7001, 100.5001, 15.0, 0f, "2026-12-18T00:00:00Z"), // inside 200m home buffer -> clipped
            GpxTrackPoint(13.7200, 100.5200, 50.0, 45f, "2026-12-18T00:05:00Z"), // public road -> kept
            GpxTrackPoint(13.7210, 100.5210, 55.0, 45f, "2026-12-18T00:05:10Z"), // public road -> kept
        )
        val clipped = OsmRoadContributorEngine.clipTrackPointsOutsidePrivateGeofences(points, listOf(homeFence))
        assertEquals(2, clipped.size)
        val xml = OsmRoadContributorEngine.buildGpxXml("trip_demo", clipped)
        assertTrue(xml.contains("""lat="13.720000""""))
        assertFalse(xml.contains("""lat="13.700100""""))

        val undergroundSpot = ParkingLogEntity("p1", "v1", 2026, 13.72, 100.52, "B2 E4", "", "", 0, null, 20.0, TriggerSource.BT_STEREO, false, true, "", "")
        val tagsUg = OsmRoadContributorEngine.inferParkingOsmTags(undergroundSpot)
        assertEquals("underground", tagsUg["parking"])
        assertEquals("yes", tagsUg["fee"])

        val multiStoreySpot = undergroundSpot.copy(floorZonePillar = "3F Zone A ฟรี", parkingFee = 0.0)
        val tagsMs = OsmRoadContributorEngine.inferParkingOsmTags(multiStoreySpot)
        assertEquals("multi-storey", tagsMs["parking"])
        assertEquals("no", tagsMs["fee"])
    }

    @Test
    fun `Gemini parseTrafficViolationJson parses plate, province, and category`() {
        val raw = """
            ```json
            {
              "plateNumber": "2ขค 4567",
              "plateProvince": "นนทบุรี",
              "vehicleDesc": "กระบะแต่งซิ่งสีดำ",
              "violationType": "ILLEGAL_MOD",
              "violationSummary": "ล้อยื่นเกินซุ้มล้อและพ่นควันดำ"
            }
            ```
        """.trimIndent()
        val parsed = CarHubGeminiService.parseTrafficViolationJson(raw)
        assertEquals("2ขค 4567", parsed.plateNumber)
        assertEquals("นนทบุรี", parsed.plateProvince)
        assertEquals(WitnessViolationType.ILLEGAL_MOD, parsed.violationType)
    }
}
