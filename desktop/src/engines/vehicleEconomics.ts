import type { MaintenanceLog } from '../types/carhub';

export interface EvBreakevenInput {
  currentFuelBahtPerKm: number;
  annualKm: number;
  currentAnnualMaintenance: number;
  evPriceGapThb: number;
  evElectricityBahtPerKwh?: number;
  evEfficiencyKmPerKwh?: number;
  evAnnualMaintenance?: number;
}

export interface EvBreakevenResult {
  evBahtPerKm: number;
  annualFuelSaving: number;
  annualMaintenanceSaving: number;
  totalAnnualSaving: number;
  breakevenYears: number | null;
  breakevenKm: number | null;
  verdictTh: string;
}

export interface ComponentAgeAlert {
  component: 'battery' | 'tire';
  labelTh: string;
  lastReplacedDate: string | null;
  ageMonths: number | null;
  status: 'ok' | 'warning' | 'critical' | 'unknown';
  noteTh: string;
}

export interface TcoResaleSignal {
  trailing12mMaintenanceCost: number;
  estimatedMarketValueThb: number;
  maintenanceToValuePct: number;
  signal: 'keep' | 'watch' | 'consider_sell';
  labelTh: string;
  adviceTh: string;
}

const round2 = (n: number): number => Math.round((Number.isFinite(n) ? n : 0) * 100) / 100;

/**
 * Calculates EV switching breakeven years/km versus current ICE/Hybrid vehicle.
 */
export function calculateEvBreakeven(input: EvBreakevenInput): EvBreakevenResult {
  const fuelBahtPerKm = Math.max(0, input.currentFuelBahtPerKm);
  const annualKm = Math.max(0, input.annualKm);
  const priceGap = Math.max(0, input.evPriceGapThb);
  const elecRate = Math.max(0, input.evElectricityBahtPerKwh ?? 4.5);
  const kmPerKwh = Math.max(1, input.evEfficiencyKmPerKwh ?? 6.0);
  const evMaint = Math.max(0, input.evAnnualMaintenance ?? 4000);
  const iceMaint = Math.max(0, input.currentAnnualMaintenance);

  const evBahtPerKm = round2(elecRate / kmPerKwh);
  const annualFuelSaving = Math.round((fuelBahtPerKm - evBahtPerKm) * annualKm);
  const annualMaintenanceSaving = Math.round(iceMaint - evMaint);
  const totalAnnualSaving = annualFuelSaving + annualMaintenanceSaving;

  if (totalAnnualSaving <= 0 || priceGap === 0) {
    return {
      evBahtPerKm,
      annualFuelSaving,
      annualMaintenanceSaving,
      totalAnnualSaving,
      breakevenYears: priceGap === 0 && totalAnnualSaving > 0 ? 0 : null,
      breakevenKm: priceGap === 0 && totalAnnualSaving > 0 ? 0 : null,
      verdictTh:
        totalAnnualSaving <= 0
          ? 'ใช้รถคันเดิมคุ้มกว่า (ส่วนต่างค่าพลังงาน/ซ่อมยังไม่ชนะ)'
          : 'ประหยัดทันทีตั้งแต่กิโลเมตรแรก',
    };
  }

  const breakevenYears = round2(priceGap / totalAnnualSaving);
  const breakevenKm = Math.round(breakevenYears * annualKm);
  const verdictTh =
    breakevenYears <= 5
      ? `คุ้มเปลี่ยน EV ใน ~${breakevenYears.toFixed(1)} ปี (${breakevenKm.toLocaleString()} กม.)`
      : `คืนทุนนาน (~${breakevenYears.toFixed(1)} ปี) — ใช้คันเดิมต่อคุ้มกว่า`;

  return {
    evBahtPerKm,
    annualFuelSaving,
    annualMaintenanceSaving,
    totalAnnualSaving,
    breakevenYears,
    breakevenKm,
    verdictTh,
  };
}

const diffMonths = (fromIso: string, toDate: Date): number | null => {
  const d = new Date(`${fromIso.slice(0, 10)}T00:00:00`);
  if (Number.isNaN(d.getTime())) return null;
  const months = (toDate.getFullYear() - d.getFullYear()) * 12 + (toDate.getMonth() - d.getMonth());
  return Math.max(0, months);
};

/**
 * Checks last battery & tire replacement dates from maintenance logs for DOT/age warnings.
 */
export function evaluateTireAndBatteryAge(
  maintenanceLogs: MaintenanceLog[],
  asOfDate: Date = new Date()
): ComponentAgeAlert[] {
  const findLatest = (re: RegExp): MaintenanceLog | undefined =>
    maintenanceLogs
      .filter((log) => re.test(`${log.title || ''} ${log.notes || ''}`))
      .sort((a, b) => (b.date || '').localeCompare(a.date || ''))[0];

  const batteryLog = findLatest(/แบต|battery|12v/i);
  const batteryAge = batteryLog ? diffMonths(batteryLog.date, asOfDate) : null;
  let batteryAlert: ComponentAgeAlert;
  if (batteryAge === null || !batteryLog) {
    batteryAlert = {
      component: 'battery',
      labelTh: 'แบตเตอรี่ 12V',
      lastReplacedDate: null,
      ageMonths: null,
      status: 'unknown',
      noteTh: 'ยังไม่พบประวัติเปลี่ยนแบต — แนะนำตรวจอายุทุก 18–24 เดือน',
    };
  } else if (batteryAge >= 24) {
    batteryAlert = {
      component: 'battery',
      labelTh: 'แบตเตอรี่ 12V',
      lastReplacedDate: batteryLog.date.slice(0, 10),
      ageMonths: batteryAge,
      status: 'critical',
      noteTh: `อายุ ${batteryAge} เดือน — เกินเกณฑ์ 24 เดือน ควรเช็กแรงดัน/CCA ด่วน`,
    };
  } else if (batteryAge >= 18) {
    batteryAlert = {
      component: 'battery',
      labelTh: 'แบตเตอรี่ 12V',
      lastReplacedDate: batteryLog.date.slice(0, 10),
      ageMonths: batteryAge,
      status: 'warning',
      noteTh: `อายุ ${batteryAge} เดือน — ใกล้รอบเปลี่ยน (18–24 เดือน)`,
    };
  } else {
    batteryAlert = {
      component: 'battery',
      labelTh: 'แบตเตอรี่ 12V',
      lastReplacedDate: batteryLog.date.slice(0, 10),
      ageMonths: batteryAge,
      status: 'ok',
      noteTh: `อายุ ${batteryAge} เดือน — สภาพยังอยู่ในช่วงใช้งานปกติ`,
    };
  }

  const tireLog = findLatest(/ยาง|tire|tyre/i);
  const tireAge = tireLog ? diffMonths(tireLog.date, asOfDate) : null;
  let tireAlert: ComponentAgeAlert;
  if (tireAge === null || !tireLog) {
    tireAlert = {
      component: 'tire',
      labelTh: 'ยางรถยนต์ (DOT)',
      lastReplacedDate: null,
      ageMonths: null,
      status: 'unknown',
      noteTh: 'ยังไม่พบประวัติเปลี่ยนยาง — แนะนำเปลี่ยนทุก 4–5 ปี',
    };
  } else if (tireAge >= 60) {
    tireAlert = {
      component: 'tire',
      labelTh: 'ยางรถยนต์ (DOT)',
      lastReplacedDate: tireLog.date.slice(0, 10),
      ageMonths: tireAge,
      status: 'critical',
      noteTh: `อายุ ${tireAge} เดือน — เกิน 5 ปี เนื้อยางเริ่มแข็ง ควรเปลี่ยนใหม่`,
    };
  } else if (tireAge >= 48) {
    tireAlert = {
      component: 'tire',
      labelTh: 'ยางรถยนต์ (DOT)',
      lastReplacedDate: tireLog.date.slice(0, 10),
      ageMonths: tireAge,
      status: 'warning',
      noteTh: `อายุ ${tireAge} เดือน — ใกล้ครบ 4–5 ปี ตรวจดอกยางและรอยแตกลายงา`,
    };
  } else {
    tireAlert = {
      component: 'tire',
      labelTh: 'ยางรถยนต์ (DOT)',
      lastReplacedDate: tireLog.date.slice(0, 10),
      ageMonths: tireAge,
      status: 'ok',
      noteTh: `อายุ ${tireAge} เดือน — ยังอยู่ในเกณฑ์ปลอดภัย`,
    };
  }

  return [batteryAlert, tireAlert];
}

/**
 * Compares trailing 12-month maintenance spending against current market value for resale timing.
 */
export function calculateTcoResaleSignal(
  trailing12mMaintenanceCost: number,
  estimatedMarketValueThb: number
): TcoResaleSignal {
  const maint = Math.max(0, trailing12mMaintenanceCost);
  const value = Math.max(1, estimatedMarketValueThb);
  const pct = round2((maint / value) * 100);

  if (pct > 20) {
    return {
      trailing12mMaintenanceCost: Math.round(maint),
      estimatedMarketValueThb: Math.round(value),
      maintenanceToValuePct: pct,
      signal: 'consider_sell',
      labelTh: 'ควรพิจารณาขาย/เปลี่ยนรถ',
      adviceTh: `ค่าซ่อมรอบ 12 เดือนสูงถึง ${pct}% ของมูลค่ารถ (> 20%) — เทียบความคุ้มค่ากับรถใหม่`,
    };
  }
  if (pct >= 10) {
    return {
      trailing12mMaintenanceCost: Math.round(maint),
      estimatedMarketValueThb: Math.round(value),
      maintenanceToValuePct: pct,
      signal: 'watch',
      labelTh: 'เฝ้าระวังค่าซ่อม',
      adviceTh: `ค่าซ่อมอยู่ที่ ${pct}% ของมูลค่ารถ (10–20%) — เก็บบิลซ่อมใหญ่ไว้ประกอบการตัดสินใจ`,
    };
  }
  return {
    trailing12mMaintenanceCost: Math.round(maint),
    estimatedMarketValueThb: Math.round(value),
    maintenanceToValuePct: pct,
    signal: 'keep',
    labelTh: 'คุ้มค่าที่จะใช้ต่อ',
    adviceTh: `ค่าซ่อมเพียง ${pct}% ของมูลค่ารถ (< 10%) — ต้นทุนดูแลยังต่ำมาก`,
  };
}
