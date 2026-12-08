package com.carhub.app.domain

import com.carhub.app.data.local.MaintenanceScheduleEntity
import com.carhub.app.data.model.MaintenanceCategory
import com.carhub.app.data.model.VehicleFuelMode
import com.carhub.app.data.model.roundMoney

data class MaintenancePreset(
    val itemKey: String,
    val category: MaintenanceCategory,
    val title: String,
    val titleTh: String,
    val intervalKm: Double?,
    val intervalDays: Int?,
    val baselineCost: Double,
    val frontPsiTarget: Double? = null,
    val rearPsiTarget: Double? = null,
    val notes: String = "",
)

object MaintenancePresetCatalog {

    fun presetsFor(fuelMode: VehicleFuelMode): List<MaintenancePreset> {
        val baseCareAndRenewals = listOf(
            // Care
            MaintenancePreset("tire_pressure", MaintenanceCategory.CARE, "Tire Pressure Check (PSI)", "ตรวจลมยาง หน้า/หลัง", 1500.0, 30, 0.0, frontPsiTarget = 33.0, rearPsiTarget = 32.0, notes = "Check cold tire pressure monthly"),
            MaintenancePreset("car_wash", MaintenanceCategory.CARE, "Car Wash & Wax", "ล้างรถ / เคลือบสี", null, 21, 350.0),
            // Renewals
            MaintenancePreset("insurance", MaintenanceCategory.RENEWAL, "Motor Insurance Renewal", "ประกันภัยรถยนต์", null, 365, 16500.0),
            MaintenancePreset("prb", MaintenanceCategory.RENEWAL, "Compulsory Insurance (PRB)", "พ.ร.บ. รถยนต์", null, 365, 645.21),
            MaintenancePreset("annual_tax", MaintenanceCategory.RENEWAL, "Annual Vehicle Tax", "ต่อภาษีรถยนต์ประจำปี", null, 365, 1850.0),
            MaintenancePreset("tro_inspection", MaintenanceCategory.RENEWAL, "TRO Safety Inspection", "ตรวจสภาพรถ ตรอ.", null, 365, 200.0),
            MaintenancePreset("drivers_license", MaintenanceCategory.RENEWAL, "Driver's License Renewal", "ต่ออายุใบขับขี่", null, 1825, 505.0),
            MaintenancePreset("car_loan", MaintenanceCategory.RENEWAL, "Monthly Car Loan", "ค่างวดผ่อนรถ", null, 30, 9500.0),
        )

        val sharedConsumables = listOf(
            MaintenancePreset("tires_rotation", MaintenanceCategory.CONSUMABLE, "Tire Rotation & Balancing", "สลับยางและถ่วงล้อ", 10000.0, 180, 600.0),
            MaintenancePreset("tires_replace", MaintenanceCategory.CONSUMABLE, "Tire Replacement (Set of 4)", "เปลี่ยนยาง 4 เส้น", 50000.0, 1095, 14000.0),
            MaintenancePreset("brake_pads", MaintenanceCategory.CONSUMABLE, "Brake Pads", "ผ้าเบรก หน้า/หลัง", 40000.0, 730, 2800.0),
            MaintenancePreset("battery_12v", MaintenanceCategory.CONSUMABLE, "12V Auxiliary Battery", "แบตเตอรี่ 12V", null, 730, 2600.0),
            MaintenancePreset("wipers", MaintenanceCategory.CONSUMABLE, "Wiper Blades", "ใบปัดน้ำฝน", null, 365, 550.0),
            MaintenancePreset("cabin_filter", MaintenanceCategory.CONSUMABLE, "Cabin Air Filter", "กรองแอร์ห้องโดยสาร", 15000.0, 365, 450.0),
        )

        val modeSpecific: List<MaintenancePreset> = when (fuelMode) {
            VehicleFuelMode.GASOLINE -> listOf(
                MaintenancePreset("engine_oil", MaintenanceCategory.FLUID, "Engine Oil (Synthetic)", "น้ำมันเครื่องสังเคราะห์", 10000.0, 180, 1850.0),
                MaintenancePreset("oil_filter", MaintenanceCategory.CONSUMABLE, "Engine Oil Filter", "กรองน้ำมันเครื่อง", 10000.0, 180, 280.0),
                MaintenancePreset("transmission_fluid", MaintenanceCategory.FLUID, "Transmission Fluid (ATF/CVT)", "น้ำมันเกียร์", 40000.0, 730, 2400.0),
                MaintenancePreset("brake_fluid", MaintenanceCategory.FLUID, "Brake Fluid (DOT4)", "น้ำมันเบรก", 40000.0, 730, 650.0),
                MaintenancePreset("coolant", MaintenanceCategory.FLUID, "Engine Coolant", "น้ำยาหล่อเย็นหม้อน้ำ", 60000.0, 1095, 950.0),
                MaintenancePreset("diff_fluid", MaintenanceCategory.FLUID, "Differential / Transfer Fluid", "น้ำมันเฟืองท้าย", 60000.0, 1095, 1200.0),
                MaintenancePreset("air_filter", MaintenanceCategory.CONSUMABLE, "Engine Air Filter", "กรองอากาศเครื่องยนต์", 20000.0, 365, 550.0),
                MaintenancePreset("spark_plugs", MaintenanceCategory.CONSUMABLE, "Iridium Spark Plugs", "หัวเทียนอิริเดียม", 60000.0, 1095, 1800.0),
                MaintenancePreset("drive_belt", MaintenanceCategory.CONSUMABLE, "Serpentine Drive Belt", "สายพานหน้าเครื่อง", 80000.0, 1460, 1600.0),
            )
            VehicleFuelMode.DIESEL -> listOf(
                MaintenancePreset("engine_oil", MaintenanceCategory.FLUID, "Diesel Engine Oil", "น้ำมันเครื่องดีเซล", 10000.0, 180, 2400.0),
                MaintenancePreset("oil_filter", MaintenanceCategory.CONSUMABLE, "Diesel Oil Filter", "กรองน้ำมันเครื่องดีเซล", 10000.0, 180, 380.0),
                MaintenancePreset("fuel_filter", MaintenanceCategory.CONSUMABLE, "Diesel Fuel Filter", "กรองโซล่า", 20000.0, 365, 850.0),
                MaintenancePreset("transmission_fluid", MaintenanceCategory.FLUID, "Transmission Fluid", "น้ำมันเกียร์", 40000.0, 730, 2900.0),
                MaintenancePreset("brake_fluid", MaintenanceCategory.FLUID, "Brake Fluid", "น้ำมันเบรก", 40000.0, 730, 650.0),
                MaintenancePreset("coolant", MaintenanceCategory.FLUID, "Engine Coolant", "น้ำยาหล่อเย็น", 60000.0, 1095, 1100.0),
                MaintenancePreset("diff_fluid", MaintenanceCategory.FLUID, "Rear/Front Diff Fluid", "น้ำมันเฟืองท้าย", 40000.0, 730, 1400.0),
                MaintenancePreset("air_filter", MaintenanceCategory.CONSUMABLE, "Engine Air Filter", "กรองอากาศ", 20000.0, 365, 650.0),
                MaintenancePreset("drive_belt", MaintenanceCategory.CONSUMABLE, "Timing / Drive Belt", "สายพานเครื่องยนต์", 80000.0, 1460, 2400.0),
            )
            VehicleFuelMode.HYBRID -> listOf(
                MaintenancePreset("engine_oil", MaintenanceCategory.FLUID, "Hybrid Engine Oil (0W-20)", "น้ำมันเครื่องไฮบริด 0W-20", 10000.0, 180, 2100.0),
                MaintenancePreset("oil_filter", MaintenanceCategory.CONSUMABLE, "Engine Oil Filter", "กรองน้ำมันเครื่อง", 10000.0, 180, 300.0),
                MaintenancePreset("transmission_fluid", MaintenanceCategory.FLUID, "e-CVT / Hybrid Transaxle Fluid", "น้ำมันเกียร์ e-CVT", 40000.0, 730, 2200.0),
                MaintenancePreset("brake_fluid", MaintenanceCategory.FLUID, "Brake Fluid", "น้ำมันเบรก", 40000.0, 730, 700.0),
                MaintenancePreset("coolant", MaintenanceCategory.FLUID, "Engine & Inverter Coolant", "น้ำยาหล่อเย็นเครื่อง/อินเวอร์เตอร์", 80000.0, 1460, 1400.0),
                MaintenancePreset("diff_fluid", MaintenanceCategory.FLUID, "Differential Fluid (if AWD)", "น้ำมันเฟืองท้าย", 60000.0, 1095, 1100.0),
                MaintenancePreset("air_filter", MaintenanceCategory.CONSUMABLE, "Engine Air Filter", "กรองอากาศ", 20000.0, 365, 600.0),
                MaintenancePreset("spark_plugs", MaintenanceCategory.CONSUMABLE, "Spark Plugs", "หัวเทียน", 80000.0, 1460, 2000.0),
                MaintenancePreset("drive_belt", MaintenanceCategory.CONSUMABLE, "Accessory Belt Check", "สายพาน", 100000.0, 1825, 1500.0),
            )
            VehicleFuelMode.EV -> listOf(
                MaintenancePreset("transmission_fluid", MaintenanceCategory.FLUID, "Reduction Gear Oil", "น้ำมันเกียร์ชุดลดรอบ EV", 40000.0, 730, 1800.0),
                MaintenancePreset("brake_fluid", MaintenanceCategory.FLUID, "Brake Fluid", "น้ำมันเบรก", 40000.0, 730, 700.0),
                MaintenancePreset("coolant", MaintenanceCategory.FLUID, "Battery & Motor Coolant", "น้ำยาหล่อเย็นแบตเตอรี่", 80000.0, 1460, 2500.0),
                MaintenancePreset("diff_fluid", MaintenanceCategory.FLUID, "e-Axle Diff Oil", "น้ำมันเฟืองท้ายไฟฟ้า", 60000.0, 1095, 1500.0),
            )
            VehicleFuelMode.MOTORCYCLE -> listOf(
                MaintenancePreset("engine_oil", MaintenanceCategory.FLUID, "Motorcycle Engine Oil", "น้ำมันเครื่องมอเตอร์ไซค์", 3000.0, 90, 320.0),
                MaintenancePreset("oil_filter", MaintenanceCategory.CONSUMABLE, "Oil Filter / Strainer", "กรองน้ำมันเครื่อง", 6000.0, 180, 150.0),
                MaintenancePreset("transmission_fluid", MaintenanceCategory.FLUID, "Transmission / Clutch Oil", "น้ำมันเกียร์มอเตอร์ไซค์", 6000.0, 180, 180.0),
                MaintenancePreset("diff_fluid", MaintenanceCategory.FLUID, "Final Drive / Gear Oil", "น้ำมันเฟืองท้ายมอเตอร์ไซค์", 6000.0, 180, 160.0),
                MaintenancePreset("brake_fluid", MaintenanceCategory.FLUID, "Brake Fluid", "น้ำมันเบรก", 20000.0, 365, 250.0),
                MaintenancePreset("coolant", MaintenanceCategory.FLUID, "Radiator Coolant", "น้ำยาหม้อน้ำ", 20000.0, 365, 300.0),
                MaintenancePreset("air_filter", MaintenanceCategory.CONSUMABLE, "Air Filter", "กรองอากาศ", 10000.0, 365, 250.0),
                MaintenancePreset("spark_plugs", MaintenanceCategory.CONSUMABLE, "Spark Plug", "หัวเทียน", 12000.0, 365, 220.0),
                MaintenancePreset("drive_belt", MaintenanceCategory.CONSUMABLE, "CVT V-Belt / Chain Kit", "สายพาน CVT / โซ่สเตอร์", 20000.0, 730, 1200.0),
            )
        }

        return (modeSpecific + sharedConsumables + baseCareAndRenewals).distinctBy { it.itemKey }
    }

    fun buildScheduleEntities(
        vehicleId: String,
        fuelMode: VehicleFuelMode,
        year: Int,
        currentOdoKm: Double,
        seedDate: String,
    ): List<MaintenanceScheduleEntity> {
        return presetsFor(fuelMode).map { preset ->
            MaintenanceScheduleEntity(
                id = "${vehicleId}_${preset.itemKey}",
                vehicleId = vehicleId,
                year = year,
                category = preset.category,
                itemKey = preset.itemKey,
                title = preset.title,
                titleTh = preset.titleTh,
                intervalKm = preset.intervalKm,
                intervalDays = preset.intervalDays,
                lastDoneOdoKm = currentOdoKm,
                lastDoneDate = seedDate,
                baselineCost = roundMoney(preset.baselineCost),
                frontPsiTarget = preset.frontPsiTarget,
                rearPsiTarget = preset.rearPsiTarget,
                isActive = true,
                notes = preset.notes,
                updatedAt = "${seedDate}T09:00:00Z",
            )
        }
    }
}
