import { describe, expect, it } from 'vitest';
import { applyFuelioAnomalyResolutions, parseFuelioCsv } from './fuelioImporter';

const DUMMY_FUELIO_CSV = `\uFEFF## Vehicle
Name,Description,DistUnit,FuelUnit,ConsumptionUnit,TankCapacity
Demo Sedan,Civic Demo 1.8,0,0,0,47
## Log
Data,Odo (km),Fuel (litres),Full,Price,l/100km,City,Notes,Missed,StationID
2025-11-10,30000,34.0,1,1292.00,7.2,Demo PTT,Initial 2025,0,1
2026-03-15,30500,33.5,1,1273.00,6.7,Demo Shell,Normal 2026,0,2
2026-06-01,34200,35.0,1,1330.00,5.0,Demo Bangchak,Jump anomaly >2500km,0,1
2011-01-01,0,0,0,0,0,Ignored,Bogus placeholder date,0,1
## CostCategories
CostTypeID,Name,Priority,Color
1,Engine Oil & Fluid,1,#38BDF8
2,Car Wash,2,#34D399
## Costs
CostTitle,Date,Odo,CostTypeID,Cost,Notes,RemindOdo,RemindDate,isIncome
Engine Oil,2026-03-15,30500,1,2100.00,10k service,40500,2011-01-01,0
Engine Oil,2026-03-15,30500,1,2100.00,10k service,40500,2011-01-01,0
Annual Tire Check,2011-01-01,0,2,0,Zero-cost reminder,50000,2026-12-15,0
## Reminders
Title,IntervalOdo,IntervalDays,LastOdo,LastDate,EstimatedCost,Notes
Brake Fluid,40000,730,20000,2025-06-01,650,From Reminders section
## FavStations
StationID,Name,Latitude,Longitude
1,PTT Demo Highway,13.75,100.55
2,Shell Demo City,13.72,100.53
## Tires
Name,FrontPSI,RearPSI,Notes
Demo Touring 215/50R17,33,32,All season
`;

describe('fuelioImporter', () => {
  it('parses all 7 sections, deduplicates costs, merges cost=0/odo=0 reminders, strips 2011-01-01, flags ODO jumps, and splits archive vs active year', () => {
    const preview = parseFuelioCsv(DUMMY_FUELIO_CSV, {
      vehicleId: 'veh-demo',
      activeYear: 2026,
      powertrain: 'gasoline',
    });

    expect(preview.sectionsParsed).toHaveLength(7);
    expect(preview.vehiclePatch.name).toBe('Demo Sedan');
    expect(preview.vehiclePatch.tankCapacityLiters).toBe(47);
    expect(preview.stations).toHaveLength(2);
    expect(preview.tires[0].frontPsi).toBe(33);

    // 2011-01-01 stripped across Log & Costs
    expect(preview.stats.strippedPlaceholderDates).toBeGreaterThanOrEqual(3);
    // Duplicate Engine Oil row removed
    expect(preview.stats.deduplicatedCosts).toBe(1);
    // cost=0 / odo=0 reminder merged into schedules instead of MaintenanceLog
    expect(preview.stats.mergedZeroCostReminders).toBe(1);
    expect(preview.maintenanceLogsActive).toHaveLength(1);

    // Archive 2025 vs Active 2026 split
    expect(preview.fuelLogsArchive[2025]).toHaveLength(1);
    expect(preview.fuelLogsActive).toHaveLength(2);

    // ODO jump 30500 -> 34200 (+3700 km > 2500 km) flagged for review dialog
    expect(preview.anomalies.length).toBeGreaterThanOrEqual(1);
    expect(preview.anomalies[0].alerts.some((a) => a.code === 'LARGE_ODO_JUMP')).toBe(true);

    // Schedule updated with Engine Oil lastDoneOdo/Date from Costs
    const oilSched = preview.mergedReminders.find((s) => s.title === 'Engine Oil');
    expect(oilSched?.lastDoneOdo).toBe(30500);
    expect(oilSched?.lastDoneDate).toBe('2026-03-15');

    // Resolution workflow: skip anomaly row
    preview.anomalies[0].resolution = 'skip';
    const resolved = applyFuelioAnomalyResolutions(preview);
    expect(resolved.fuelLogsActive).toHaveLength(1);
  });
});
