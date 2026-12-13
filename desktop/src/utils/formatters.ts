const thbFormatter = new Intl.NumberFormat('th-TH', {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});

export function roundMoney(value: number): number {
  const num = Number(value);
  if (!Number.isFinite(num)) return 0;
  return Math.round((num + Number.EPSILON) * 100) / 100;
}

export function round2(value: number): number {
  const num = Number(value);
  if (!Number.isFinite(num)) return 0;
  return Math.round((num + Number.EPSILON) * 100) / 100;
}

export function formatThb(value: number): string {
  return `฿${thbFormatter.format(roundMoney(value))}`;
}

export function formatNumber(value: number, decimals = 2): string {
  const num = Number(value);
  if (!Number.isFinite(num)) return '0';
  return num.toLocaleString('th-TH', {
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  });
}

export function formatKm(value: number): string {
  const num = Number(value);
  if (!Number.isFinite(num)) return '0 km';
  return `${Math.round(num).toLocaleString('th-TH')} km`;
}

export function extractSpreadsheetId(input: string): string {
  const trimmed = input.trim();
  if (!trimmed || /^YOUR_/i.test(trimmed)) return '';
  if (trimmed.includes('script.google.com') || /^AKfycb/i.test(trimmed)) return '';
  const match = trimmed.match(/\/spreadsheets\/d\/([a-zA-Z0-9-_]+)/);
  if (match && match[1]) {
    return /^AKfycb/i.test(match[1]) || /^YOUR_/i.test(match[1]) ? '' : match[1];
  }
  if (!trimmed.includes('/') && trimmed.length >= 15) return trimmed;
  return '';
}

export function normalizeIsoDate(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  if (/^\d{4}-\d{2}-\d{2}/.test(trimmed)) {
    return trimmed.slice(0, 10);
  }
  const dmy = trimmed.match(/^(\d{1,2})[/-](\d{1,2})[/-](\d{4})/);
  if (dmy) {
    const day = dmy[1].padStart(2, '0');
    const month = dmy[2].padStart(2, '0');
    return `${dmy[3]}-${month}-${day}`;
  }
  return trimmed;
}

export function addDaysIso(isoDate: string, days: number): string {
  const parsed = new Date(`${isoDate.slice(0, 10)}T00:00:00Z`);
  if (Number.isNaN(parsed.getTime())) return isoDate;
  parsed.setUTCDate(parsed.getUTCDate() + days);
  return parsed.toISOString().slice(0, 10);
}

export function diffDaysIso(targetIso: string, fromIso: string): number {
  const target = new Date(`${targetIso.slice(0, 10)}T00:00:00Z`);
  const from = new Date(`${fromIso.slice(0, 10)}T00:00:00Z`);
  if (Number.isNaN(target.getTime()) || Number.isNaN(from.getTime())) return 0;
  return Math.round((target.getTime() - from.getTime()) / (1000 * 60 * 60 * 24));
}
