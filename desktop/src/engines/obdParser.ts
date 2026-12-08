import type { DtcLog, ObdTelemetry } from '../types/carhub';
import { round2 } from '../utils/formatters';

export interface ObdAlert {
  id: string;
  severity: 'warning' | 'critical';
  category: 'battery' | 'alternator' | 'coolant' | 'dtc';
  titleEn: string;
  titleTh: string;
  detail: string;
}

export interface DtcDefinition {
  code: string;
  severity: 'info' | 'warning' | 'critical';
  descriptionEn: string;
  descriptionTh: string;
}

export const DTC_DICTIONARY: Record<string, DtcDefinition> = {
  P0100: {
    code: 'P0100',
    severity: 'warning',
    descriptionEn: 'Mass or Volume Air Flow (MAF) Circuit Malfunction',
    descriptionTh: 'วงจรเซ็นเซอร์วัดปริมาณอากาศ (MAF) ผิดปกติ',
  },
  P0115: {
    code: 'P0115',
    severity: 'warning',
    descriptionEn: 'Engine Coolant Temperature Circuit Malfunction',
    descriptionTh: 'เซ็นเซอร์อุณหภูมิน้ำหล่อเย็น (ECT) ผิดปกติ',
  },
  P0128: {
    code: 'P0128',
    severity: 'warning',
    descriptionEn: 'Coolant Thermostat Below Regulating Temperature',
    descriptionTh: 'วาล์วน้ำหล่อเย็นค้างเปิด อุณหภูมิเครื่องยนต์ต่ำกว่าปกติ',
  },
  P0171: {
    code: 'P0171',
    severity: 'warning',
    descriptionEn: 'System Too Lean (Bank 1)',
    descriptionTh: 'ส่วนผสมอากาศกับน้ำมันบางเกินไป (Bank 1)',
  },
  P0172: {
    code: 'P0172',
    severity: 'warning',
    descriptionEn: 'System Too Rich (Bank 1)',
    descriptionTh: 'ส่วนผสมอากาศกับน้ำมันหนาเกินไป (Bank 1)',
  },
  P0300: {
    code: 'P0300',
    severity: 'critical',
    descriptionEn: 'Random/Multiple Cylinder Misfire Detected',
    descriptionTh: 'พบการจุดระเบิดผิดจังหวะหลายสูบ (Misfire)',
  },
  P0301: {
    code: 'P0301',
    severity: 'critical',
    descriptionEn: 'Cylinder 1 Misfire Detected',
    descriptionTh: 'สูบที่ 1 จุดระเบิดผิดจังหวะ (ตรวจหัวเทียน/คอยล์)',
  },
  P0420: {
    code: 'P0420',
    severity: 'warning',
    descriptionEn: 'Catalyst System Efficiency Below Threshold (Bank 1)',
    descriptionTh: 'ประสิทธิภาพแคตาไลติกคอนเวอร์เตอร์ต่ำกว่าเกณฑ์',
  },
  P0562: {
    code: 'P0562',
    severity: 'critical',
    descriptionEn: 'System Voltage Low',
    descriptionTh: 'แรงดันไฟฟ้าในระบบต่ำผิดปกติ (ตรวจแบตเตอรี่/ไดชาร์จ)',
  },
  P0700: {
    code: 'P0700',
    severity: 'critical',
    descriptionEn: 'Transmission Control System Malfunction',
    descriptionTh: 'ระบบควบคุมเกียร์อัตโนมัติ (TCU) แจ้งเตือนความผิดปกติ',
  },
  C0035: {
    code: 'C0035',
    severity: 'warning',
    descriptionEn: 'Left Front Wheel Speed Sensor Circuit',
    descriptionTh: 'เซ็นเซอร์ความเร็วล้อหน้าซ้าย (ABS) ผิดปกติ',
  },
  U0100: {
    code: 'U0100',
    severity: 'critical',
    descriptionEn: 'Lost Communication With ECM/PCM',
    descriptionTh: 'ขาดการเชื่อมต่อ CAN Bus กับกล่อง ECU/PCM',
  },
};

export function lookupDtc(code: string): DtcDefinition {
  const normalized = code.trim().toUpperCase();
  return (
    DTC_DICTIONARY[normalized] || {
      code: normalized,
      severity: 'warning',
      descriptionEn: `Generic Diagnostic Trouble Code (${normalized})`,
      descriptionTh: `รหัสข้อผิดพลาดทั่วไป (${normalized}) — ตรวจสอบด้วยคู่มือศูนย์บริการ`,
    }
  );
}

/**
 * Parses Mode 01 PID bitmask response (e.g. "41 00 BE 3E B8 11" for basePid 0x00, 0x20, 0x40...).
 */
export function parsePidBitmask(hexResponse: string, basePidHex = '0100'): string[] {
  const cleaned = hexResponse.replace(/[^0-9A-Fa-f]/g, '').toUpperCase();
  // Expect header "41XX" (4 hex chars) + 8 hex chars (4 bytes = 32 bits)
  const payload = cleaned.startsWith('41') && cleaned.length >= 12 ? cleaned.slice(4, 12) : cleaned.slice(0, 8);
  if (payload.length < 8) return [];

  const baseOffset = parseInt(basePidHex.slice(2, 4), 16) || 0;
  const mask = parseInt(payload, 16) >>> 0;
  const supported: string[] = [];

  for (let bit = 0; bit < 32; bit++) {
    if ((mask & (1 << (31 - bit))) !== 0) {
      const pidNum = baseOffset + bit + 1;
      supported.push(`01${pidNum.toString(16).toUpperCase().padStart(2, '0')}`);
    }
  }
  return supported;
}

/**
 * Decodes standard OBD-II Mode 01 response bytes into engineering units.
 */
export function decodeObdPidValue(pidHex: string, hexBytes: number[]): number | null {
  const pid = pidHex.trim().toUpperCase();
  const [a = 0, b = 0, c = 0, d = 0] = hexBytes;
  switch (pid) {
    case '0104': // Engine Load %
    case '012F': // Fuel Tank Level %
      return round2((a * 100) / 255);
    case '0105': // Coolant Temp C
      return a - 40;
    case '0106': // Short term fuel trim %
    case '0107': // Long term fuel trim %
      return round2(((a - 128) * 100) / 128);
    case '010C': // RPM
      return round2((256 * a + b) / 4);
    case '010D': // Speed km/h
      return a;
    case '0110': // MAF g/s
      return round2((256 * a + b) / 100);
    case '0142': // Control module voltage V
      return round2((256 * a + b) / 1000);
    case '01A6': // Odometer km (0.1 km resolution)
      return round2(((a * 16777216 + b * 65536 + c * 256 + d) >>> 0) / 10);
    default:
      return null;
  }
}

/**
 * Decodes Mode 03/07 DTC hex response (e.g. "43 03 00 04 20" or "43 01 71 00 00") into DTC strings.
 */
export function parseDtcHexResponse(hexResponse: string): string[] {
  const tokens = hexResponse
    .trim()
    .toUpperCase()
    .split(/\s+/)
    .filter((t) => /^[0-9A-F]{2}$/.test(t));

  if (tokens.length < 3) return [];
  const dataTokens = tokens[0] === '43' || tokens[0] === '47' ? tokens.slice(1) : tokens;
  const prefixes = ['P', 'C', 'B', 'U'];
  const codes: string[] = [];

  for (let i = 0; i + 1 < dataTokens.length; i += 2) {
    const b1 = parseInt(dataTokens[i], 16);
    const b2 = parseInt(dataTokens[i + 1], 16);
    if (b1 === 0 && b2 === 0) continue;
    const prefix = prefixes[(b1 >> 6) & 0x03];
    const d1 = (b1 >> 4) & 0x03;
    const d2 = b1 & 0x0f;
    const d3 = (b2 >> 4) & 0x0f;
    const d4 = b2 & 0x0f;
    codes.push(
      `${prefix}${d1}${d2.toString(16).toUpperCase()}${d3.toString(16).toUpperCase()}${d4.toString(16).toUpperCase()}`
    );
  }
  return codes;
}

/**
 * Evaluates Battery (<12.1V), Alternator (<13.4V or >14.8V when running), and Coolant (>=105C) alerts.
 */
export function evaluateObdAlerts(telemetry: ObdTelemetry, activeDtcs: DtcLog[] = []): ObdAlert[] {
  const alerts: ObdAlert[] = [];
  const engineRunning = telemetry.rpm >= 450;

  if (!engineRunning && telemetry.batteryVoltageV > 0 && telemetry.batteryVoltageV < 12.1) {
    alerts.push({
      id: `bat-low-${telemetry.telemetryId}`,
      severity: 'critical',
      category: 'battery',
      titleEn: 'Low 12V Battery Voltage',
      titleTh: 'แบตเตอรี่ 12V แรงดันต่ำ (< 12.1V)',
      detail: `Measured ${telemetry.batteryVoltageV.toFixed(2)} V while ignition/idle off.`,
    });
  }

  if (engineRunning && (telemetry.batteryVoltageV < 13.4 || telemetry.batteryVoltageV > 14.8)) {
    alerts.push({
      id: `alt-fault-${telemetry.telemetryId}`,
      severity: 'critical',
      category: 'alternator',
      titleEn: 'Alternator Charging Fault',
      titleTh: 'ระบบชาร์จไฟ / ไดชาร์จผิดปกติ',
      detail: `Measured ${telemetry.batteryVoltageV.toFixed(2)} V at ${telemetry.rpm} RPM (normal 13.4–14.8 V).`,
    });
  }

  if (telemetry.coolantTempC >= 105) {
    alerts.push({
      id: `coolant-hot-${telemetry.telemetryId}`,
      severity: telemetry.coolantTempC >= 112 ? 'critical' : 'warning',
      category: 'coolant',
      titleEn: telemetry.coolantTempC >= 112 ? 'Coolant Overheat CRITICAL' : 'Coolant Temp Elevated',
      titleTh: telemetry.coolantTempC >= 112 ? 'ความร้อนน้ำหล่อเย็นสูงวิกฤต!' : 'อุณหภูมิน้ำหล่อเย็นสูงเกินปกติ',
      detail: `Coolant ${telemetry.coolantTempC}°C (threshold 105°C warning / 112°C critical).`,
    });
  }

  for (const dtc of activeDtcs.filter((d) => d.status === 'active')) {
    alerts.push({
      id: `dtc-${dtc.dtcId}`,
      severity: dtc.severity === 'critical' ? 'critical' : 'warning',
      category: 'dtc',
      titleEn: `Active DTC ${dtc.code}`,
      titleTh: `โค้ดปัญหา ${dtc.code}: ${dtc.descriptionTh}`,
      detail: dtc.descriptionEn,
    });
  }

  return alerts;
}

export type MockObdScenario = 'normal' | 'low_battery' | 'overheat' | 'alternator_fault';

export const MockObdData = {
  generateTelemetry(vehicleId: string, scenario: MockObdScenario = 'normal', odoKm = 42510): ObdTelemetry {
    const base: ObdTelemetry = {
      telemetryId: `obd-${scenario}-${Date.now()}`,
      vehicleId,
      timestamp: new Date().toISOString(),
      rpm: 1850,
      speedKmh: 62,
      coolantTempC: 89,
      batteryVoltageV: 14.1,
      fuelLevelPct: 68.5,
      odometerKm: odoKm,
      engineLoadPct: 34.2,
      shortFuelTrimPct: 1.56,
      longFuelTrimPct: -0.78,
      mafGramsPerSec: 12.4,
      supportedPids: parsePidBitmask('41 00 BE 3E B8 11', '0100'),
    };

    if (scenario === 'low_battery') {
      return { ...base, rpm: 0, speedKmh: 0, batteryVoltageV: 11.75, coolantTempC: 38, engineLoadPct: 0 };
    }
    if (scenario === 'overheat') {
      return { ...base, rpm: 2450, speedKmh: 45, coolantTempC: 114, engineLoadPct: 72.5 };
    }
    if (scenario === 'alternator_fault') {
      return { ...base, rpm: 1650, speedKmh: 40, batteryVoltageV: 12.45 };
    }
    return base;
  },
};
