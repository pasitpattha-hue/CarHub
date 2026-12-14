import type {
  FuelLog,
  HubLedgerEvent,
  MaintenanceLog,
  MaintenanceSchedule,
  PowertrainType,
  TollOtherLog,
  TripLog,
  UpcomingObligation,
  Vehicle,
} from '../types/carhub';
import { addDaysIso, diffDaysIso, round2, roundMoney } from '../utils/formatters';

export interface EvaluatedScheduleStatus {
  schedule: MaintenanceSchedule;
  liveOdoKm: number;
  nextDueOdoKm: number | null;
  nextDueDate: string | null;
  remainingKm: number | null;
  remainingDays: number | null;
  progressPct: number;
  urgency: 'overdue' | 'due_soon' | 'upcoming' | 'ok';
  triggerBasis: 'km' | 'days' | 'both' | 'none';
  estimatedCost: number;
  confidence: 'exact' | 'historical_avg' | 'baseline';
}

export interface MaintenanceBudgetForecast {
  next30DaysTotal: number;
  next90DaysTotal: number;
  next365DaysTotal: number;
  next30DaysItems: EvaluatedScheduleStatus[];
  next90DaysItems: EvaluatedScheduleStatus[];
  next365DaysItems: EvaluatedScheduleStatus[];
}

export function computeLiveEstimatedOdo(
  lastConfirmedOdoKm: number,
  pendingTrips: TripLog[],
  vehicleId?: string
): number {
  const relevant = vehicleId
    ? pendingTrips.filter((t) => t.vehicleId === vehicleId && !t.isReconciled)
    : pendingTrips.filter((t) => !t.isReconciled);
  const pendingKm = relevant.reduce((sum, trip) => sum + Math.max(0, trip.rawGpsKm), 0);
  return round2(lastConfirmedOdoKm + pendingKm);
}

/**
 * Estimates cost using last 3 historical matching MaintenanceLogs, exact fixed renewal cost, or baseline.
 */
export function estimateScheduleCost(
  schedule: MaintenanceSchedule,
  history: MaintenanceLog[]
): { amount: number; confidence: 'exact' | 'historical_avg' | 'baseline' } {
  if (schedule.isExactFixedCost && schedule.baselineCost > 0) {
    return { amount: roundMoney(schedule.baselineCost), confidence: 'exact' };
  }

  const matching = history
    .filter(
      (log) =>
        log.vehicleId === schedule.vehicleId &&
        (log.scheduleId === schedule.scheduleId ||
          log.title.toLowerCase() === schedule.title.toLowerCase()) &&
        log.totalCost > 0
    )
    .sort((a, b) => b.date.localeCompare(a.date))
    .slice(0, 3);

  if (matching.length > 0) {
    const avg = matching.reduce((s, item) => s + item.totalCost, 0) / matching.length;
    return { amount: roundMoney(avg), confidence: 'historical_avg' };
  }

  return { amount: roundMoney(schedule.baselineCost), confidence: 'baseline' };
}

/**
 * Evaluates a maintenance schedule using Whichever-Comes-First (km OR days).
 */
export function evaluateScheduleStatus(
  schedule: MaintenanceSchedule,
  liveOdoKm: number,
  asOfDate: string,
  history: MaintenanceLog[] = []
): EvaluatedScheduleStatus {
  const hasKm = schedule.intervalKm > 0;
  const hasDays = schedule.intervalDays > 0 && Boolean(schedule.lastDoneDate);

  const nextDueOdoKm = hasKm ? round2(schedule.lastDoneOdo + schedule.intervalKm) : null;
  const nextDueDate = hasDays ? addDaysIso(schedule.lastDoneDate, schedule.intervalDays) : null;

  const remainingKm = nextDueOdoKm !== null ? round2(nextDueOdoKm - liveOdoKm) : null;
  const remainingDays = nextDueDate !== null ? diffDaysIso(nextDueDate, asOfDate) : null;

  const kmRatio =
    hasKm && schedule.intervalKm > 0
      ? Math.max(0, Math.min(1, (liveOdoKm - schedule.lastDoneOdo) / schedule.intervalKm))
      : 0;
  const daysRatio =
    hasDays && schedule.intervalDays > 0 && remainingDays !== null
      ? Math.max(0, Math.min(1, (schedule.intervalDays - remainingDays) / schedule.intervalDays))
      : 0;

  let triggerBasis: EvaluatedScheduleStatus['triggerBasis'] = 'none';
  if (hasKm && hasDays) {
    triggerBasis = Math.abs(kmRatio - daysRatio) < 0.05 ? 'both' : kmRatio > daysRatio ? 'km' : 'days';
  } else if (hasKm) {
    triggerBasis = 'km';
  } else if (hasDays) {
    triggerBasis = 'days';
  }

  const progressPct = Math.round(Math.max(kmRatio, daysRatio) * 100);

  let urgency: EvaluatedScheduleStatus['urgency'] = 'ok';
  if ((remainingKm !== null && remainingKm <= 0) || (remainingDays !== null && remainingDays <= 0)) {
    urgency = 'overdue';
  } else if (
    (remainingKm !== null && remainingKm <= 1000) ||
    (remainingDays !== null && remainingDays <= 30)
  ) {
    urgency = 'due_soon';
  } else if (
    (remainingKm !== null && remainingKm <= 2500) ||
    (remainingDays !== null && remainingDays <= 90)
  ) {
    urgency = 'upcoming';
  }

  const est = estimateScheduleCost(schedule, history);

  return {
    schedule,
    liveOdoKm,
    nextDueOdoKm,
    nextDueDate,
    remainingKm,
    remainingDays,
    progressPct,
    urgency,
    triggerBasis,
    estimatedCost: est.amount,
    confidence: est.confidence,
  };
}

export function forecastMaintenanceBudget(params: {
  schedules: MaintenanceSchedule[];
  history: MaintenanceLog[];
  liveOdoKm: number;
  asOfDate: string;
  avgKmPerDay?: number;
}): MaintenanceBudgetForecast {
  const avgKmPerDay = params.avgKmPerDay && params.avgKmPerDay > 0 ? params.avgKmPerDay : 40;
  const evaluated = params.schedules
    .filter((s) => s.active)
    .map((s) => evaluateScheduleStatus(s, params.liveOdoKm, params.asOfDate, params.history));

  const estDaysUntilDue = (item: EvaluatedScheduleStatus): number => {
    const candidates: number[] = [];
    if (item.remainingDays !== null) candidates.push(item.remainingDays);
    if (item.remainingKm !== null) candidates.push(Math.round(item.remainingKm / avgKmPerDay));
    if (candidates.length === 0) return Number.POSITIVE_INFINITY;
    return Math.min(...candidates);
  };

  const next30DaysItems = evaluated.filter((item) => estDaysUntilDue(item) <= 30);
  const next90DaysItems = evaluated.filter((item) => estDaysUntilDue(item) <= 90);
  const next365DaysItems = evaluated.filter((item) => estDaysUntilDue(item) <= 365);

  const sumCost = (items: EvaluatedScheduleStatus[]) =>
    roundMoney(items.reduce((acc, item) => acc + item.estimatedCost, 0));

  return {
    next30DaysTotal: sumCost(next30DaysItems),
    next90DaysTotal: sumCost(next90DaysItems),
    next365DaysTotal: sumCost(next365DaysItems),
    next30DaysItems,
    next90DaysItems,
    next365DaysItems,
  };
}

/**
 * Generates Money Expense HUB_OUTBOX events while honoring Split Parts + Labor
 * (linkedPartsTxRefId / linkedLaborTxRefId & partsPreBought) so pre-bought parts aren't double-counted.
 */
export function buildHubOutbox(params: {
  year: number;
  vehicles: Vehicle[];
  fuelLogs: FuelLog[];
  maintenanceLogs: MaintenanceLog[];
  tollsOther: TollOtherLog[];
  updatedAt?: string;
}): HubLedgerEvent[] {
  const updatedAt = params.updatedAt || new Date().toISOString();
  const vehicleMap = new Map(params.vehicles.map((v) => [v.vehicleId, v]));
  const events: HubLedgerEvent[] = [];

  for (const fuel of params.fuelLogs) {
    if (fuel.totalCost <= 0) continue;
    const v = vehicleMap.get(fuel.vehicleId);
    events.push({
      externalRefId: fuel.externalRefId || `car_hub:fuel:${fuel.fuelLogId}`,
      sourceApp: 'car_hub',
      sourceYear: params.year,
      type: 'expense',
      subCategory: v?.powertrain === 'ev' ? 'ชาร์จไฟ EV' : 'ค่าน้ำมัน',
      amount: roundMoney(fuel.totalCost),
      date: fuel.date,
      title: `${v?.name || 'Vehicle'} — ${fuel.fuelGrade || 'Fuel'} (${fuel.station || 'Station'})`,
      note: `ODO ${fuel.odoKm.toLocaleString()} km`,
      suggestedWalletId: v?.suggestedWalletId,
      taxDeductible: false,
      taxCategory: 'other',
      linkedEntityId: fuel.fuelLogId,
      status: 'pending_review',
      updatedAt,
    });
  }

  for (const maint of params.maintenanceLogs) {
    if (maint.skipHubOutbox) continue;
    const v = vehicleMap.get(maint.vehicleId);
    const hasSplit =
      maint.partsCost > 0 &&
      maint.laborCost > 0 &&
      (Boolean(maint.linkedPartsTxRefId) || Boolean(maint.linkedLaborTxRefId) || Boolean(maint.partsPreBought));

    if (hasSplit) {
      if (maint.partsCost > 0 && !maint.partsPreBought) {
        events.push({
          externalRefId: maint.linkedPartsTxRefId || `car_hub:maint:${maint.maintenanceId}:parts`,
          sourceApp: 'car_hub',
          sourceYear: params.year,
          type: 'expense',
          subCategory: 'ค่าอะไหล่/บำรุงรักษา',
          amount: roundMoney(maint.partsCost),
          date: maint.date,
          title: `${v?.name || 'Vehicle'} — ${maint.title} (ค่าอะไหล่)`,
          note: `${maint.workshop} • ODO ${maint.odoKm.toLocaleString()} km`,
          suggestedWalletId: v?.suggestedWalletId,
          taxDeductible: Boolean(maint.taxDeductible),
          taxCategory: maint.taxCategory || 'other',
          linkedEntityId: maint.maintenanceId,
          status: 'pending_review',
          updatedAt,
        });
      }
      if (maint.laborCost > 0) {
        events.push({
          externalRefId: maint.linkedLaborTxRefId || `car_hub:maint:${maint.maintenanceId}:labor`,
          sourceApp: 'car_hub',
          sourceYear: params.year,
          type: 'expense',
          subCategory: 'ค่าแรงช่าง/บำรุงรักษา',
          amount: roundMoney(maint.laborCost),
          date: maint.date,
          title: `${v?.name || 'Vehicle'} — ${maint.title} (ค่าแรง)`,
          note: `${maint.workshop} • ODO ${maint.odoKm.toLocaleString()} km`,
          suggestedWalletId: v?.suggestedWalletId,
          taxDeductible: Boolean(maint.taxDeductible),
          taxCategory: maint.taxCategory || 'other',
          linkedEntityId: maint.maintenanceId,
          status: 'pending_review',
          updatedAt,
        });
      }
      continue;
    }

    const effectiveTotal = maint.partsPreBought
      ? roundMoney(maint.laborCost)
      : roundMoney(maint.totalCost || maint.partsCost + maint.laborCost);
    if (effectiveTotal <= 0) continue;

    events.push({
      externalRefId:
        maint.linkedLaborTxRefId || maint.linkedPartsTxRefId || `car_hub:maint:${maint.maintenanceId}`,
      sourceApp: 'car_hub',
      sourceYear: params.year,
      type: 'expense',
      subCategory: maint.category === 'tax_insurance' ? 'ต่อภาษี/พ.ร.บ./ประกันรถ' : 'บำรุงรักษารถยนต์',
      amount: effectiveTotal,
      date: maint.date,
      title: `${v?.name || 'Vehicle'} — ${maint.title}`,
      note: `${maint.workshop} • ODO ${maint.odoKm.toLocaleString()} km`,
      suggestedWalletId: v?.suggestedWalletId,
      taxDeductible: Boolean(maint.taxDeductible),
      taxCategory: maint.taxCategory || 'other',
      linkedEntityId: maint.maintenanceId,
      status: 'pending_review',
      updatedAt,
    });
  }

  for (const toll of params.tollsOther) {
    if (toll.amount <= 0) continue;
    const v = vehicleMap.get(toll.vehicleId);
    events.push({
      externalRefId: toll.externalRefId || `car_hub:toll:${toll.tollId}`,
      sourceApp: 'car_hub',
      sourceYear: params.year,
      type: 'expense',
      subCategory: toll.category === 'car_wash' ? 'ล้างรถ/ดูแลรถ' : 'ค่าเดินทาง (ทางด่วน/จอดรถ)',
      amount: roundMoney(toll.amount),
      date: toll.date,
      title: `${v?.name || 'Vehicle'} — ${toll.title}`,
      note: toll.notes || toll.category,
      suggestedWalletId: v?.suggestedWalletId,
      taxDeductible: false,
      taxCategory: 'other',
      linkedEntityId: toll.tollId,
      status: 'pending_review',
      updatedAt,
    });
  }

  return events.sort((a, b) => b.date.localeCompare(a.date));
}

export function buildUpcomingObligations(params: {
  vehicles: Vehicle[];
  schedules: MaintenanceSchedule[];
  history: MaintenanceLog[];
  pendingTrips: TripLog[];
  asOfDate: string;
  updatedAt?: string;
}): UpcomingObligation[] {
  const updatedAt = params.updatedAt || new Date().toISOString();
  const obligations: UpcomingObligation[] = [];

  for (const vehicle of params.vehicles) {
    const liveOdo = computeLiveEstimatedOdo(vehicle.currentOdoKm, params.pendingTrips, vehicle.vehicleId);
    const vSchedules = params.schedules.filter((s) => s.vehicleId === vehicle.vehicleId && s.active);
    const forecast = forecastMaintenanceBudget({
      schedules: vSchedules,
      history: params.history,
      liveOdoKm: liveOdo,
      asOfDate: params.asOfDate,
    });

    for (const item of forecast.next90DaysItems) {
      const dueDate =
        item.nextDueDate || addDaysIso(params.asOfDate, Math.max(0, Math.round((item.remainingKm || 0) / 40)));
      obligations.push({
        obligationId: `car_hub:ob:${item.schedule.scheduleId}`,
        sourceApp: 'car_hub',
        title: `${vehicle.name}: ${item.schedule.title}`,
        dueDate,
        estimatedAmount: item.estimatedCost,
        confidence: item.confidence,
        remainingKm: item.remainingKm,
        remainingDays: item.remainingDays,
        categoryHint: item.schedule.category === 'tax_insurance' ? 'ต่อภาษี/ประกันรถ' : 'บำรุงรักษารถยนต์',
        updatedAt,
      });
    }
  }

  return obligations.sort((a, b) => a.dueDate.localeCompare(b.dueDate));
}

export interface PresetScheduleTemplate {
  title: string;
  category: MaintenanceSchedule['category'];
  intervalKm: number;
  intervalDays: number;
  baselineCost: number;
  isExactFixedCost?: boolean;
}

export function getPresetSchedulesForPowertrain(powertrain: PowertrainType): PresetScheduleTemplate[] {
  const commonRenewals: PresetScheduleTemplate[] = [
    { title: 'ต่อประกันภัยรถยนต์ (Insurance)', category: 'tax_insurance', intervalKm: 0, intervalDays: 365, baselineCost: 14500, isExactFixedCost: true },
    { title: 'ต่อ พ.ร.บ. & ภาษีรถยนต์ประจำปี', category: 'tax_insurance', intervalKm: 0, intervalDays: 365, baselineCost: 2450, isExactFixedCost: true },
    { title: 'ตรวจสภาพรถ ตรอ. (TRO Inspection)', category: 'tax_insurance', intervalKm: 0, intervalDays: 365, baselineCost: 200, isExactFixedCost: true },
    { title: 'ต่ออายุใบขับขี่ (Driver License)', category: 'tax_insurance', intervalKm: 0, intervalDays: 1825, baselineCost: 505, isExactFixedCost: true },
    { title: 'ตรวจลมยาง PSI (หน้า/หลัง)', category: 'care_cleaning', intervalKm: 1500, intervalDays: 30, baselineCost: 0 },
    { title: 'ล้างรถ & เคลือบสี (Car Wash)', category: 'care_cleaning', intervalKm: 0, intervalDays: 14, baselineCost: 350 },
    { title: 'สลับยาง & ตั้งศูนย์ถ่วงล้อ', category: 'pm_scheduled', intervalKm: 10000, intervalDays: 180, baselineCost: 600 },
    { title: 'เปลี่ยนยางปัดน้ำฝน', category: 'parts_repair', intervalKm: 0, intervalDays: 365, baselineCost: 480 },
    { title: 'เปลี่ยนแบตเตอรี่ 12V', category: 'parts_repair', intervalKm: 0, intervalDays: 730, baselineCost: 2800 },
  ];

  if (powertrain === 'ev') {
    return [
      { title: 'เปลี่ยนน้ำมันเกียร์ทดรอบ EV (Reduction Gear Oil)', category: 'pm_scheduled', intervalKm: 40000, intervalDays: 730, baselineCost: 1800 },
      { title: 'เปลี่ยนน้ำหล่อเย็นแบตเตอรี่ (Battery Coolant)', category: 'pm_scheduled', intervalKm: 60000, intervalDays: 1095, baselineCost: 3200 },
      { title: 'เปลี่ยนน้ำมันเบรก (Brake Fluid DOT4)', category: 'pm_scheduled', intervalKm: 40000, intervalDays: 730, baselineCost: 750 },
      { title: 'เปลี่ยนกรองแอร์ห้องโดยสาร', category: 'pm_scheduled', intervalKm: 20000, intervalDays: 365, baselineCost: 650 },
      ...commonRenewals,
    ];
  }

  if (powertrain === 'motorcycle') {
    return [
      { title: 'เปลี่ยนน้ำมันเครื่องมอเตอร์ไซค์', category: 'pm_scheduled', intervalKm: 3000, intervalDays: 120, baselineCost: 350 },
      { title: 'เปลี่ยนน้ำมันเฟืองท้าย', category: 'pm_scheduled', intervalKm: 6000, intervalDays: 180, baselineCost: 180 },
      { title: 'ตรวจผ้าเบรก & สายพาน/โซ่สเตอร์', category: 'parts_repair', intervalKm: 12000, intervalDays: 365, baselineCost: 950 },
      ...commonRenewals.filter((c) => !c.title.includes('สลับยาง')),
    ];
  }

  return [
    { title: 'เปลี่ยนน้ำมันเครื่อง & ไส้กรอง (Engine Oil)', category: 'pm_scheduled', intervalKm: 10000, intervalDays: 180, baselineCost: 2200 },
    { title: 'เปลี่ยนน้ำมันเกียร์ (ATF / CVT Fluid)', category: 'pm_scheduled', intervalKm: 40000, intervalDays: 730, baselineCost: 2800 },
    { title: 'เปลี่ยนน้ำมันเบรก (Brake Fluid)', category: 'pm_scheduled', intervalKm: 40000, intervalDays: 730, baselineCost: 650 },
    { title: 'เปลี่ยนน้ำยาหม้อน้ำ (Engine Coolant)', category: 'pm_scheduled', intervalKm: 80000, intervalDays: 1095, baselineCost: 1200 },
    { title: 'เปลี่ยนกรองอากาศ & กรองแอร์', category: 'pm_scheduled', intervalKm: 20000, intervalDays: 365, baselineCost: 900 },
    { title: 'ตรวจผ้าเบรกหน้า/หลัง', category: 'parts_repair', intervalKm: 30000, intervalDays: 540, baselineCost: 2400 },
    { title: 'เปลี่ยนหัวเทียน & สายพานหน้าเครื่อง', category: 'parts_repair', intervalKm: 60000, intervalDays: 1095, baselineCost: 2600 },
    ...commonRenewals,
  ];
}
