export const DEFAULT_SPREADSHEET_ID = 'YOUR_CARHUB_SPREADSHEET_ID';
export const DEFAULT_GAS_URL = 'https://script.google.com/macros/s/YOUR_CARHUB_GAS_DEPLOYMENT_ID/exec';
export const GOOGLE_DRIVE_FOLDER = '/CarHub/';
export const DEFAULT_ACTIVE_YEAR = 2026;
export const DEFAULT_WALLET_ID = 'wallet_car_main';

export const CARHUB_SHEET_TABS = [
  'VEHICLES',
  'FUEL_LOGS',
  'TRIP_LOGS',
  'OBD_TELEMETRY',
  'DTC_LOGS',
  'MAINTENANCE_SCHEDULES',
  'MAINTENANCE_LOGS',
  'PARKING_LOGS',
  'TOLLS_OTHER',
  'EMERGENCY_DOCS',
  'GEOFENCES',
  'ANALYTICS_HUB_OUTBOX',
] as const;

export const STORAGE_KEYS = {
  dataset: 'carhub_desktop_dataset_v1',
  sheetId: 'carhub_sheet_id',
  gasUrl: 'carhub_gas_url',
  lastSync: 'carhub_last_sync',
  selectedVehicleId: 'carhub_selected_vehicle_id',
} as const;

export function getWorkbookNameForYear(year: number): string {
  return `${year}_CarHub`;
}
