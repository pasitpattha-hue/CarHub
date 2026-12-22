export type PowertrainType = 'gasoline' | 'diesel' | 'hybrid' | 'ev' | 'motorcycle';

export type WorkspaceView =
  | 'overview'
  | 'fuel'
  | 'trips'
  | 'maintenance'
  | 'obd'
  | 'parking';

export type SourceApp = 'money_expense' | 'health_hub' | 'condo_prop' | 'car_hub';

export type TaxDeductionCategory =
  | 'mortgage_interest'
  | 'health_insurance'
  | 'life_insurance'
  | 'parent_health_insurance'
  | 'ssf_rmf_thaiesg'
  | 'easy_ereceipt'
  | 'donation'
  | 'other';

export interface Vehicle {
  vehicleId: string;
  name: string;
  makeModel: string;
  year: number;
  plateNumber: string;
  powertrain: PowertrainType;
  tankCapacityLiters: number;
  batteryCapacityKwh?: number;
  gaugeTotalTicks: number;
  gaugeAllowHalfTicks?: boolean;
  initialOdoKm?: number;
  currentOdoKm: number;
  calibrationFactor: number;
  frontPsiTarget: number;
  rearPsiTarget: number;
  btDeviceName: string;
  obdDeviceAddress: string;
  obdProtocol: 'bt_spp' | 'ble_gatt' | 'wifi_tcp' | 'mock';
  suggestedWalletId?: string;
  updatedAt?: string;
}

export interface FuelLog {
  fuelLogId: string;
  vehicleId: string;
  date: string;
  odoKm: number;
  liters: number;
  energyKwh?: number;
  pricePerUnit: number;
  totalCost: number;
  isFullTank: boolean;
  ticksBefore: number;
  ticksAfter: number;
  station: string;
  fuelGrade: string;
  missedPrevious?: boolean;
  externalRefId?: string;
  notes?: string;
}

export interface TripLog {
  tripId: string;
  vehicleId: string;
  date: string;
  startTime: string;
  endTime: string;
  originLabel: string;
  destinationLabel: string;
  rawGpsKm: number;
  obdDistanceKm?: number;
  adjustedOdoKm: number;
  scaleFactor: number;
  checkpointStartOdo: number;
  checkpointEndOdo?: number;
  triggerSource: 'bt_stereo' | 'obd' | 'android_auto' | 'head_unit' | 'manual' | 'unlogged_gap';
  isReconciled: boolean;
  updatedAt?: string;
}

export interface ObdTelemetry {
  telemetryId: string;
  vehicleId: string;
  timestamp: string;
  rpm: number;
  speedKmh: number;
  coolantTempC: number;
  batteryVoltageV: number;
  fuelLevelPct: number;
  odometerKm?: number;
  engineLoadPct: number;
  shortFuelTrimPct: number;
  longFuelTrimPct: number;
  mafGramsPerSec: number;
  supportedPids: string[];
}

export interface DtcLog {
  dtcId: string;
  vehicleId: string;
  code: string;
  status: 'active' | 'pending' | 'cleared';
  detectedAt: string;
  clearedAt?: string;
  descriptionEn: string;
  descriptionTh: string;
  severity: 'info' | 'warning' | 'critical';
}

export type MaintenanceCategory =
  | 'pm_scheduled'
  | 'parts_repair'
  | 'care_cleaning'
  | 'tax_insurance';

export interface MaintenanceSchedule {
  scheduleId: string;
  vehicleId: string;
  title: string;
  category: MaintenanceCategory;
  intervalKm: number;
  intervalDays: number;
  lastDoneOdo: number;
  lastDoneDate: string;
  baselineCost: number;
  isExactFixedCost?: boolean;
  frontPsiRecorded?: number;
  rearPsiRecorded?: number;
  active: boolean;
  notes?: string;
  updatedAt?: string;
}

export interface MaintenanceLog {
  maintenanceId: string;
  vehicleId: string;
  scheduleId?: string;
  date: string;
  odoKm: number;
  title: string;
  category: MaintenanceCategory;
  partsCost: number;
  laborCost: number;
  totalCost: number;
  linkedPartsTxRefId?: string;
  linkedLaborTxRefId?: string;
  partsPreBought?: boolean;
  skipHubOutbox?: boolean;
  workshop: string;
  frontPsiAfter?: number;
  rearPsiAfter?: number;
  taxDeductible?: boolean;
  taxCategory?: TaxDeductionCategory;
  notes?: string;
  updatedAt?: string;
}

export interface ParkingLog {
  parkingId: string;
  vehicleId: string;
  parkedAt: string;
  locationName: string;
  floorZonePillar: string;
  lat: number;
  lng: number;
  localPhotoPath?: string;
  driveUrl?: string;
  timerMinutes?: number;
  parkingFee: number;
  isActive: boolean;
  updatedAt?: string;
}

export interface TollOtherLog {
  tollId: string;
  vehicleId: string;
  date: string;
  category: 'm_pass' | 'easy_pass' | 'm_flow' | 'parking_fee' | 'car_wash' | 'fine' | 'other';
  title: string;
  amount: number;
  externalRefId?: string;
  notes?: string;
}

export interface EmergencyDoc {
  docId: string;
  vehicleId?: string;
  docType: 'insurance' | 'prb' | 'roadside' | 'drivers_license' | 'registration';
  title: string;
  policyOrLicenseNo: string;
  providerName: string;
  hotlinePhone: string;
  expiryDate: string;
  notes?: string;
}

export interface Geofence {
  geofenceId: string;
  name: string;
  kind: 'home' | 'work' | 'frequent' | 'other';
  lat: number;
  lng: number;
  radiusMeters: number;
  suppressParkingAlert: boolean;
  category?: string;
  note?: string;
  osmSubmittedAt?: string;
  updatedAt?: string;
}

export interface HubLedgerEvent {
  externalRefId: string;
  sourceApp: 'car_hub';
  sourceYear: number;
  type: 'income' | 'expense';
  subCategory: string;
  amount: number;
  date: string;
  title: string;
  note: string;
  suggestedWalletId?: string;
  taxDeductible: boolean;
  taxCategory: TaxDeductionCategory;
  linkedEntityId: string;
  status: 'auto_posted' | 'pending_review' | 'reconciled' | 'voided';
  updatedAt: string;
}

export interface UpcomingObligation {
  obligationId: string;
  sourceApp: 'car_hub';
  title: string;
  dueDate: string;
  estimatedAmount: number;
  confidence: 'exact' | 'historical_avg' | 'baseline';
  remainingKm: number | null;
  remainingDays: number | null;
  categoryHint: string;
  updatedAt: string;
}

export interface CarHubYearData {
  year: number;
  vehicles: Vehicle[];
  fuelLogs: FuelLog[];
  tripLogs: TripLog[];
  obdTelemetry: ObdTelemetry[];
  dtcLogs: DtcLog[];
  maintenanceSchedules: MaintenanceSchedule[];
  maintenanceLogs: MaintenanceLog[];
  parkingLogs: ParkingLog[];
  tollsOther: TollOtherLog[];
  emergencyDocs: EmergencyDoc[];
  geofences: Geofence[];
}

export interface CarHubDataset {
  activeYear: number;
  yearArchives: Record<number, CarHubYearData>;
  dismissedRolloverPromptYear?: number;
}

export type ToastType = 'success' | 'error' | 'info';

export interface ToastItem {
  id: number;
  message: string;
  type: ToastType;
}
