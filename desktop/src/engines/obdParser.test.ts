import { describe, expect, it } from 'vitest';
import {
  decodeObdPidValue,
  evaluateObdAlerts,
  lookupDtc,
  MockObdData,
  parseDtcHexResponse,
  parsePidBitmask,
} from './obdParser';

describe('obdParser', () => {
  it('parses Mode 01 PID bitmask correctly', () => {
    // 0x80000001 -> PID 0101 and PID 0120
    const pids = parsePidBitmask('41 00 80 00 00 01', '0100');
    expect(pids).toContain('0101');
    expect(pids).toContain('0120');

    // Standard example containing 010C (RPM) and 010D (Speed)
    const std = parsePidBitmask('41 00 BE 3E B8 11', '0100');
    expect(std).toContain('010C');
    expect(std).toContain('010D');
    expect(std).toContain('0105');
  });

  it('decodes RPM, Speed, Coolant, Voltage, and ODO PIDs', () => {
    expect(decodeObdPidValue('010C', [0x1b, 0x58])).toBe(1750);
    expect(decodeObdPidValue('010D', [0x46])).toBe(70);
    expect(decodeObdPidValue('0105', [0x82])).toBe(90);
    expect(decodeObdPidValue('0142', [0x37, 0x14])).toBe(14.1);
    expect(decodeObdPidValue('01A6', [0x00, 0x06, 0x7d, 0x7a])).toBe(42533.8);
  });

  it('parses Mode 03 DTC frames and translates TH/EN dictionary', () => {
    const codes = parseDtcHexResponse('43 03 00 04 20 00 00');
    expect(codes).toEqual(['P0300', 'P0420']);
    expect(lookupDtc('P0300').severity).toBe('critical');
    expect(lookupDtc('P0420').descriptionTh).toContain('แคตาไลติก');
  });

  it('triggers Battery <12.1V, Alternator, and Coolant overheat alerts', () => {
    const lowBat = MockObdData.generateTelemetry('v1', 'low_battery');
    const batAlerts = evaluateObdAlerts(lowBat);
    expect(batAlerts.some((a) => a.category === 'battery')).toBe(true);

    const altFault = MockObdData.generateTelemetry('v1', 'alternator_fault');
    const altAlerts = evaluateObdAlerts(altFault);
    expect(altAlerts.some((a) => a.category === 'alternator')).toBe(true);

    const overheat = MockObdData.generateTelemetry('v1', 'overheat');
    const heatAlerts = evaluateObdAlerts(overheat);
    expect(heatAlerts.some((a) => a.category === 'coolant' && a.severity === 'critical')).toBe(true);
  });
});
