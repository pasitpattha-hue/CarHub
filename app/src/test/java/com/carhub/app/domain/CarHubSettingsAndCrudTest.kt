package com.carhub.app.domain

import android.bluetooth.BluetoothClass
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carhub.app.data.local.CarHubDao
import com.carhub.app.data.local.CarHubDatabase
import com.carhub.app.data.local.EmergencyDocEntity
import com.carhub.app.data.local.FuelLogEntity
import com.carhub.app.data.local.GeofenceEntity
import com.carhub.app.data.local.HubOutboxEntity
import com.carhub.app.data.local.SeedFixtures
import com.carhub.app.data.local.VehicleEntity
import com.carhub.app.data.model.EmergencyDocType
import com.carhub.app.data.model.GeofenceLabelType
import com.carhub.app.data.model.ObdConnectionType
import com.carhub.app.data.model.SyncStatus
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.ui.components.BluetoothPickerMode
import com.carhub.app.ui.components.classifyAndSortPairedDevices
import com.carhub.app.ui.screens.SettingsCategory
import com.carhub.app.ui.screens.shouldCollapseAndroidSyncFallback
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CarHubSettingsAndCrudTest {

    private lateinit var db: CarHubDatabase
    private lateinit var dao: CarHubDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CarHubDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        dao = db.carHubDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `isDemoId distinguishes demo fixtures from user-created ids`() {
        assertTrue(SeedFixtures.isDemoId(SeedFixtures.DEMO_VEHICLE_ID))
        assertTrue(SeedFixtures.isDemoId("geo_demo_home"))
        assertTrue(SeedFixtures.isDemoId("doc_demo_ins"))
        assertFalse(SeedFixtures.isDemoId("veh_a1b2c3d4"))
        assertFalse(SeedFixtures.isDemoId("geo_real_home"))
    }

    @Test
    fun `deleteVehicleCascade removes vehicle and child logs while keeping other vehicles`() = runTest {
        SeedFixtures.seedIfEmpty(dao)
        val userVehicle = VehicleEntity(
            id = "veh_user_01",
            year = 2026,
            name = "My Daily",
            plateNumber = "9กข 1111",
            makeModel = "Toyota Yaris",
            fuelMode = VehicleFuelMode.GASOLINE,
            currentOdoKm = 5000.0,
            lastConfirmedOdoKm = 5000.0,
            tankCapacityLiters = 42.0,
            gaugeTotalTicks = 10,
            btStereoName = "Toyota Audio",
            btStereoMac = "11:22:33:44:55:66",
            obdConnectionType = ObdConnectionType.BLUETOOTH_SPP,
            obdAddress = "66:55:44:33:22:11",
            isActive = true,
            isPrimary = false,
            updatedAt = "2026-12-01T10:00:00Z",
        )
        dao.upsertVehicle(userVehicle)
        dao.upsertFuelLog(
            FuelLogEntity(
                id = "fuel_user_01",
                vehicleId = userVehicle.id,
                year = 2026,
                date = "2026-12-01",
                odometerKm = 5000.0,
                litersOrKwh = 30.0,
                pricePerUnit = 35.0,
                totalCost = 1050.0,
                isFullTank = true,
                ticksBefore = 2.0,
                ticksAfter = 10.0,
                linkedTxRefId = "car_fuel_2026_fuel_user_01",
                syncStatus = SyncStatus.PENDING_SYNC,
                updatedAt = "2026-12-01T10:00:00Z",
            )
        )
        dao.upsertHubOutbox(
            HubOutboxEntity(
                externalRefId = "car_fuel_2026_fuel_user_01",
                sourceYear = 2026,
                subCategory = "รถยนต์",
                amount = 1050.0,
                date = "2026-12-01",
                title = "My Daily Fuel",
                note = "Test",
                linkedEntityId = "fuel_user_01",
                updatedAt = "2026-12-01T10:00:00Z",
            )
        )

        dao.deleteVehicleCascade(SeedFixtures.DEMO_VEHICLE_ID)

        val vehicles = dao.getVehiclesByYear(2026)
        assertFalse(vehicles.any { it.id == SeedFixtures.DEMO_VEHICLE_ID })
        assertTrue(vehicles.any { it.id == userVehicle.id })
        assertTrue(dao.getFuelLogsForVehicle(2026, SeedFixtures.DEMO_VEHICLE_ID).isEmpty())
        assertEquals(1, dao.getFuelLogsForVehicle(2026, userVehicle.id).size)
        assertTrue(dao.getTripsByYear(2026).none { it.vehicleId == SeedFixtures.DEMO_VEHICLE_ID })
        assertTrue(dao.getParkingLogsByYear(2026).none { it.vehicleId == SeedFixtures.DEMO_VEHICLE_ID })
        assertTrue(dao.getHubOutboxByYear(2026).any { it.externalRefId == "car_fuel_2026_fuel_user_01" })
    }

    @Test
    fun `deleteGeofenceById, deleteEmergencyDocById, and clearAllDemoData preserve user records`() = runTest {
        SeedFixtures.seedIfEmpty(dao)
        dao.upsertVehicle(
            VehicleEntity(
                id = "veh_user_real",
                year = 2026,
                name = "Real Car",
                plateNumber = "ขข 2222",
                makeModel = "Mazda 3",
                fuelMode = VehicleFuelMode.GASOLINE,
                currentOdoKm = 1200.0,
                lastConfirmedOdoKm = 1200.0,
                tankCapacityLiters = 50.0,
                gaugeTotalTicks = 10,
                btStereoName = "Mazda Connect",
                btStereoMac = "AA:11:BB:22:CC:33",
                updatedAt = "2026-12-01T10:00:00Z",
            )
        )
        dao.upsertGeofence(
            GeofenceEntity(
                id = "geo_user_home",
                name = "บ้านจริง",
                labelType = GeofenceLabelType.HOME,
                lat = 13.8000,
                lng = 100.5500,
                radiusMeters = 200.0,
                updatedAt = "2026-12-01T10:00:00Z",
            )
        )
        dao.upsertEmergencyDoc(
            EmergencyDocEntity(
                id = "doc_user_ins",
                vehicleId = "veh_user_real",
                docType = EmergencyDocType.INSURANCE_CLASS1,
                title = "Real Policy",
                documentNumber = "POL-999",
                provider = "Provider",
                hotlinePhone = "1555",
                expiryDate = "2027-06-01",
                updatedAt = "2026-12-01T10:00:00Z",
            )
        )

        dao.deleteGeofenceById("geo_demo_home")
        assertFalse(dao.getAllGeofences().any { it.id == "geo_demo_home" })

        dao.clearAllDemoData()

        assertEquals(listOf("veh_user_real"), dao.getVehiclesByYear(2026).map { it.id })
        assertEquals(listOf("geo_user_home"), dao.getAllGeofences().map { it.id })
        assertEquals(listOf("doc_user_ins"), dao.getEmergencyDocs().map { it.id })
        assertTrue(dao.getFuelLogsByYear(2026).isEmpty())
        assertTrue(dao.getSchedulesByYear(2026).isEmpty())

        dao.deleteEmergencyDocById("doc_user_ins")
        assertTrue(dao.getEmergencyDocs().isEmpty())
    }

    @Test
    fun `deleteScheduleById removes target car_loan schedule without deleting other schedules`() = runTest {
        SeedFixtures.seedIfEmpty(dao)
        assertTrue(dao.getSchedulesByYear(2026).isEmpty())

        dao.upsertSchedules(SeedFixtures.demoSchedules(2026))
        val loanId = "${SeedFixtures.DEMO_VEHICLE_ID}_car_loan"
        assertTrue(dao.getSchedulesByYear(2026).any { it.id == loanId })

        dao.deleteScheduleById(loanId)

        val remaining = dao.getSchedulesByYear(2026)
        assertFalse(remaining.any { it.id == loanId })
        assertTrue(remaining.any { it.id == "${SeedFixtures.DEMO_VEHICLE_ID}_engine_oil" })
    }

    @Test
    fun `classifyAndSortPairedDevices prioritizes car audio for stereo and ELM OBD for OBD mode`() {
        val raw = listOf(
            Triple("ELM327 OBDII", "00:1D:A5:68:98:8A", BluetoothClass.Device.Major.UNCATEGORIZED),
            Triple("Smart Watch", "CC:DD:EE:FF:00:11", BluetoothClass.Device.Major.WEARABLE),
            Triple("Honda HFT", "AA:BB:CC:DD:EE:FF", BluetoothClass.Device.Major.AUDIO_VIDEO),
        )

        val stereoSorted = classifyAndSortPairedDevices(raw, BluetoothPickerMode.CAR_STEREO)
        assertEquals("Honda HFT", stereoSorted.first().name)
        assertEquals("Car Audio", stereoSorted.first().categoryLabel)

        val obdSorted = classifyAndSortPairedDevices(raw, BluetoothPickerMode.OBD_ADAPTER)
        assertEquals("ELM327 OBDII", obdSorted.first().name)
        assertEquals("OBD-II", obdSorted.first().categoryLabel)
    }

    @Test
    fun `ECRS SettingsCategory prioritizes Sync & Update first and collapses GAS fallback when connected`() {
        val categories = SettingsCategory.entries
        assertEquals(4, categories.size)
        assertEquals(SettingsCategory.SYNC_UPDATE, categories[0])
        assertEquals("ซิงค์ & อัปเดต", categories[0].labelTh)
        assertEquals(SettingsCategory.VEHICLE_BLUETOOTH, categories[1])
        assertEquals("รถ & Bluetooth", categories[1].labelTh)
        assertEquals(SettingsCategory.HEAD_UNIT_AI, categories[2])
        assertEquals("จอรถ & AI", categories[2].labelTh)
        assertEquals(SettingsCategory.DATA_ROLLOVER, categories[3])
        assertEquals("ข้อมูล & ข้ามปี", categories[3].labelTh)

        assertFalse(shouldCollapseAndroidSyncFallback(googleSignedIn = false, cloudSpreadsheetId = ""))
        assertTrue(shouldCollapseAndroidSyncFallback(googleSignedIn = true, cloudSpreadsheetId = ""))
        assertTrue(shouldCollapseAndroidSyncFallback(googleSignedIn = false, cloudSpreadsheetId = "1AbCdEfGhIjKlMnOp"))
    }

    @Test
    fun `vehicle persists explicit initialOdoKm and resolvedInitialOdoKm prioritizes explicit baseline`() = runTest {
        val veh = VehicleEntity(
            id = "veh_init_test",
            year = 2026,
            name = "Test Sedan",
            plateNumber = "9กข 9999",
            makeModel = "Demo Sedan",
            fuelMode = VehicleFuelMode.GASOLINE,
            initialOdoKm = 240000.0,
            currentOdoKm = 240085.5,
            lastConfirmedOdoKm = 240085.5,
            tankCapacityLiters = 45.0,
            updatedAt = "2026-12-18T10:00:00Z",
        )
        dao.upsertVehicle(veh)
        val loaded = dao.getVehicleById("veh_init_test")!!
        assertEquals(240000.0, loaded.initialOdoKm, 0.01)
        assertEquals(240000.0, loaded.resolvedInitialOdoKm(earliestPositiveLogOdoKm = 240050.0), 0.01)

        val unanchored = veh.copy(id = "veh_unanchored", initialOdoKm = 0.0)
        assertEquals(240050.0, unanchored.resolvedInitialOdoKm(earliestPositiveLogOdoKm = 240050.0), 0.01)
        assertEquals(240085.5, unanchored.resolvedInitialOdoKm(earliestPositiveLogOdoKm = null), 0.01)
    }
}
