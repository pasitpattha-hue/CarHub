import type { EmergencyDoc, MaintenanceCategory } from '../types/carhub';
import { roundMoney } from '../utils/formatters';

const GEMINI_KEY_STORAGE = 'carhub_desktop_gemini_api_key_v1';
const PRIMARY_MODEL = 'gemini-2.5-flash';
const FALLBACK_MODEL = 'gemini-2.5-flash-lite';

export interface ScannedMaintenanceItem {
  title: string;
  category: MaintenanceCategory;
  partsCost: number;
  laborCost: number;
  suggestedIntervalKm: number | null;
  suggestedIntervalMonths: number | null;
  note: string;
}

export interface ScannedMaintenanceReceipt {
  date: string;
  odoKm: number | null;
  workshop: string;
  items: ScannedMaintenanceItem[];
}

export interface ScannedInsurancePolicy {
  docType: EmergencyDoc['docType'];
  title: string;
  policyNumber: string;
  providerName: string;
  hotlinePhone: string;
  startDate: string;
  expiryDate: string;
  premiumAmount: number;
  coverageSummary: string;
}

export function getCarHubGeminiApiKey(): string {
  if (typeof window === 'undefined' || typeof localStorage === 'undefined') return '';
  return (localStorage.getItem(GEMINI_KEY_STORAGE) || '').trim();
}

export function setCarHubGeminiApiKey(apiKey: string): void {
  if (typeof window === 'undefined' || typeof localStorage === 'undefined') return;
  const clean = apiKey.trim();
  if (clean && clean !== 'MY_GEMINI_API_KEY') {
    localStorage.setItem(GEMINI_KEY_STORAGE, clean);
  }
}

export function isCarHubGeminiConfigured(): boolean {
  return Boolean(getCarHubGeminiApiKey());
}

export async function fileToBase64Media(file: File): Promise<{ base64Data: string; mimeType: string }> {
  const mimeType = file.type || (file.name.toLowerCase().endsWith('.pdf') ? 'application/pdf' : 'image/jpeg');
  const buf = await file.arrayBuffer();
  const bytes = new Uint8Array(buf);
  let binary = '';
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
  }
  return { base64Data: btoa(binary), mimeType };
}

type GeminiPart = { text: string } | { inline_data: { mime_type: string; data: string } };

async function generatePartsWithModel(apiKey: string, model: string, parts: GeminiPart[]): Promise<string> {
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    model
  )}:generateContent?key=${encodeURIComponent(apiKey)}`;

  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      contents: [{ parts }],
    }),
  });

  if (!res.ok) {
    throw new Error(`Gemini HTTP ${res.status}`);
  }

  const json = (await res.json()) as {
    candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
  };
  const text = json.candidates?.[0]?.content?.parts?.[0]?.text?.trim() || '';
  if (!text) {
    throw new Error('Gemini ตอบกลับว่างเปล่า');
  }
  return text;
}

async function generateWithFallback(apiKey: string, parts: GeminiPart[]): Promise<string> {
  try {
    return await generatePartsWithModel(apiKey, PRIMARY_MODEL, parts);
  } catch {
    return await generatePartsWithModel(apiKey, FALLBACK_MODEL, parts);
  }
}

function stripJsonFence(raw: string): string {
  const trimmed = raw.trim();
  const fenced = trimmed.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fenced?.[1]) return fenced[1].trim();
  const start = trimmed.indexOf('{');
  const end = trimmed.lastIndexOf('}');
  return start >= 0 && end > start ? trimmed.slice(start, end + 1) : trimmed;
}

function mapCategoryString(raw: string): MaintenanceCategory {
  const v = (raw || '').trim().toLowerCase();
  if (
    v === 'tax_insurance' ||
    v.includes('tax') ||
    v.includes('insur') ||
    v.includes('prb') ||
    v.includes('ตรอ') ||
    v.includes('พ.ร.บ') ||
    v.includes('ประกัน') ||
    v.includes('ภาษี')
  ) {
    return 'tax_insurance';
  }
  if (v === 'care_cleaning' || v.includes('care') || v.includes('wash') || v.includes('clean') || v.includes('ล้าง')) {
    return 'care_cleaning';
  }
  if (v === 'parts_repair' || v.includes('part') || v.includes('repair') || v.includes('ซ่อม') || v.includes('อะไหล่')) {
    return 'parts_repair';
  }
  return 'pm_scheduled';
}

export function parseMaintenanceReceiptJson(
  rawText: string,
  fallbackDate = new Date().toISOString().slice(0, 10)
): ScannedMaintenanceReceipt {
  const parsed = JSON.parse(stripJsonFence(rawText)) as {
    date?: unknown;
    odoKm?: unknown;
    workshop?: unknown;
    items?: Array<Record<string, unknown>>;
  };

  const dateStr = typeof parsed.date === 'string' && parsed.date.trim() ? parsed.date.trim().slice(0, 10) : fallbackDate;
  const odoRaw = Number(parsed.odoKm);
  const odoKm = Number.isFinite(odoRaw) && odoRaw > 0 ? roundMoney(odoRaw) : null;
  const workshop = typeof parsed.workshop === 'string' ? parsed.workshop.trim() : '';

  const items: ScannedMaintenanceItem[] = Array.isArray(parsed.items)
    ? parsed.items
        .map((it): ScannedMaintenanceItem | null => {
          const title = typeof it.title === 'string' ? it.title.trim() : '';
          if (!title) return null;
          const partsVal = Number(it.partsCost);
          const laborVal = Number(it.laborCost);
          const kmVal = Number(it.suggestedIntervalKm);
          const monthsVal = Number(it.suggestedIntervalMonths);
          return {
            title,
            category: mapCategoryString(typeof it.category === 'string' ? it.category : 'pm_scheduled'),
            partsCost: Number.isFinite(partsVal) && partsVal >= 0 ? roundMoney(partsVal) : 0,
            laborCost: Number.isFinite(laborVal) && laborVal >= 0 ? roundMoney(laborVal) : 0,
            suggestedIntervalKm: it.suggestedIntervalKm != null && Number.isFinite(kmVal) && kmVal > 0 ? kmVal : null,
            suggestedIntervalMonths:
              it.suggestedIntervalMonths != null && Number.isFinite(monthsVal) && monthsVal > 0
                ? Math.round(monthsVal)
                : null,
            note: typeof it.note === 'string' ? it.note.trim() : '',
          };
        })
        .filter((x): x is ScannedMaintenanceItem => x !== null)
    : [];

  return { date: dateStr, odoKm, workshop, items };
}

export function parseInsurancePolicyJson(
  rawText: string,
  fallbackDate = new Date().toISOString().slice(0, 10)
): ScannedInsurancePolicy {
  const parsed = JSON.parse(stripJsonFence(rawText)) as Record<string, unknown>;
  const dtRaw = typeof parsed.docType === 'string' ? parsed.docType.toUpperCase() : 'INSURANCE';
  const docType: EmergencyDoc['docType'] = dtRaw.includes('PRB')
    ? 'prb'
    : dtRaw.includes('REG')
      ? 'registration'
      : 'insurance';
  const startDate =
    typeof parsed.startDate === 'string' && parsed.startDate.trim()
      ? parsed.startDate.trim().slice(0, 10)
      : fallbackDate;
  const expYear = Number(startDate.slice(0, 4)) || new Date().getFullYear();
  const defaultExpiry = `${expYear + 1}${startDate.slice(4)}`;
  const expiryDate =
    typeof parsed.expiryDate === 'string' && parsed.expiryDate.trim()
      ? parsed.expiryDate.trim().slice(0, 10)
      : defaultExpiry;
  const premVal = Number(parsed.premiumAmount);

  return {
    docType,
    title:
      typeof parsed.title === 'string' && parsed.title.trim()
        ? parsed.title.trim()
        : 'กรมธรรม์ประกันภัยรถยนต์',
    policyNumber: typeof parsed.policyNumber === 'string' ? parsed.policyNumber.trim() : '',
    providerName: typeof parsed.provider === 'string' ? parsed.provider.trim() : '',
    hotlinePhone: typeof parsed.hotlinePhone === 'string' ? parsed.hotlinePhone.trim() : '',
    startDate,
    expiryDate,
    premiumAmount: Number.isFinite(premVal) && premVal >= 0 ? roundMoney(premVal) : 0,
    coverageSummary: typeof parsed.coverageSummary === 'string' ? parsed.coverageSummary.trim() : '',
  };
}

export async function analyzeVehicleTopicWithGemini(params: {
  vehicleLabel: string;
  odoKm: number;
  topic: string;
}): Promise<string> {
  const apiKey = getCarHubGeminiApiKey();
  if (!apiKey) {
    throw new Error('ยังไม่ได้ตั้งค่า GEMINI_API_KEY ใน carhub-local.json หรือตั้งค่า');
  }

  const prompt = [
    'คุณคือผู้เชี่ยวชาญวิเคราะห์รถยนต์และระบบ OBD-II ประจำแอป CarHub',
    `รถ: ${params.vehicleLabel} (เลขไมล์ ${params.odoKm.toLocaleString()} km)`,
    `หัวข้อ/รหัส DTC ที่ต้องการวิเคราะห์: ${params.topic}`,
    'สรุปสั้น กระชับ เข้าใจง่ายเป็นภาษาไทย 3 หัวข้อ:',
    '1) สาเหตุหลักที่เป็นไปได้',
    '2) ความเร่งด่วน (ขับต่อได้หรือไม่)',
    '3) แนวทางตรวจเช็กและช่วงงบประมาณเบื้องต้นในไทย',
  ].join('\n');

  return generateWithFallback(apiKey, [{ text: prompt }]);
}

export async function analyzeMaintenanceReceiptWithGemini(params: {
  base64Data: string;
  mimeType: string;
  vehicleLabel: string;
  currentOdoKm: number;
  fallbackDate?: string;
}): Promise<ScannedMaintenanceReceipt> {
  const apiKey = getCarHubGeminiApiKey();
  if (!apiKey) {
    throw new Error('ยังไม่ได้ตั้งค่า GEMINI_API_KEY ใน carhub-local.json หรือตั้งค่า');
  }
  const fb = params.fallbackDate || new Date().toISOString().slice(0, 10);
  const prompt = `อ่านใบเสร็จ/บิลซ่อมรถหรือล้างรถสำหรับรถ "${params.vehicleLabel}" (เลขไมล์อ้างอิง ${Math.round(
    params.currentOdoKm
  )} km)
แยกเป็นรายการย่อย ๆ ให้ครบทุกบรรทัด และตอบเป็น JSON Object เท่านั้น:
{
  "date": "YYYY-MM-DD (ถ้าไม่พบใช้ ${fb})",
  "odoKm": null หรือเลขไมล์ในบิล,
  "workshop": "ชื่ออู่/ศูนย์/ร้าน",
  "items": [
    {
      "title": "ชื่อชิ้นส่วนหรืองาน เช่น Engine Coolant, ถ่ายน้ำมันเครื่อง, ปีกนก, ล้างรถ",
      "category": "pm_scheduled | parts_repair | care_cleaning | tax_insurance",
      "partsCost": ค่าอะไหล่ (บาท),
      "laborCost": ค่าแรง (บาท),
      "suggestedIntervalKm": null หรือรอบ กม.,
      "suggestedIntervalMonths": null หรือรอบเดือน,
      "note": "หมายเหตุสั้น ๆ"
    }
  ]
}`;

  const raw = await generateWithFallback(apiKey, [
    { text: prompt },
    { inline_data: { mime_type: params.mimeType, data: params.base64Data } },
  ]);
  return parseMaintenanceReceiptJson(raw, fb);
}

export async function analyzeInsurancePolicyWithGemini(params: {
  base64Data: string;
  mimeType: string;
  vehicleLabel: string;
  fallbackDate?: string;
}): Promise<ScannedInsurancePolicy> {
  const apiKey = getCarHubGeminiApiKey();
  if (!apiKey) {
    throw new Error('ยังไม่ได้ตั้งค่า GEMINI_API_KEY ใน carhub-local.json หรือตั้งค่า');
  }
  const fb = params.fallbackDate || new Date().toISOString().slice(0, 10);
  const prompt = `อ่านเอกสารกรมธรรม์ประกันภัยรถยนต์ หรือ พ.ร.บ. สำหรับรถ "${params.vehicleLabel}"
ตอบเป็น JSON Object เท่านั้น:
{
  "docType": "INSURANCE_CLASS1 | PRB | OTHER",
  "title": "ชื่อแผนประกัน/พ.ร.บ.",
  "policyNumber": "เลขที่กรมธรรม์",
  "provider": "บริษัทประกันภัย",
  "hotlinePhone": "เบอร์สายด่วน 24 ชม.",
  "startDate": "YYYY-MM-DD (ถ้าไม่พบใช้ ${fb})",
  "expiryDate": "YYYY-MM-DD",
  "premiumAmount": เบี้ยประกันรวม (บาท),
  "coverageSummary": "สรุปเงื่อนไขสำคัญภาษาไทย: ทุนประกัน, ซ่อมอู่/ห้าง, ค่าเสียหายส่วนแรก (Deductible/Excess), บุคคลภายนอก, น้ำท่วม/ไฟไหม้/กระจก, บริการรถยกลาก และข้อยกเว้นสำคัญ"
}`;

  const raw = await generateWithFallback(apiKey, [
    { text: prompt },
    { inline_data: { mime_type: params.mimeType, data: params.base64Data } },
  ]);
  return parseInsurancePolicyJson(raw, fb);
}

export async function askInsuranceIncidentAdvisorWithGemini(params: {
  vehicleLabel: string;
  odoKm: number;
  policies: EmergencyDoc[];
  incidentDescription: string;
}): Promise<string> {
  const apiKey = getCarHubGeminiApiKey();
  if (!apiKey) {
    throw new Error('ยังไม่ได้ตั้งค่า GEMINI_API_KEY ใน carhub-local.json หรือตั้งค่า');
  }
  const policyText =
    params.policies.length === 0
      ? 'ยังไม่มีข้อมูลกรมธรรม์ที่บันทึกไว้ในเครื่อง'
      : params.policies
          .map(
            (p) =>
              `- [${p.docType}] ${p.title} | เลขที่: ${p.policyOrLicenseNo} | บริษัท: ${p.providerName} | สายด่วน: ${p.hotlinePhone} | หมดอายุ: ${p.expiryDate} | เงื่อนไข: ${p.notes || '-'}`
          )
          .join('\n');

  const prompt = [
    'คุณคือผู้ช่วยฉุกเฉินด้านประกันภัยและอุบัติเหตุรถยนต์ประจำแอป CarHub',
    `รถ: ${params.vehicleLabel} (เลขไมล์ ${params.odoKm.toLocaleString()} km)`,
    'ข้อมูลกรมธรรม์และเอกสารที่มี:',
    policyText,
    `เหตุการณ์/ปัญหาที่พบ: ${params.incidentDescription}`,
    'ตอบเป็นภาษาไทยชัดเจน 3 หัวข้อ:',
    '1) สิทธิ์ความคุ้มครอง & ค่าเสียหายส่วนแรกตามกรมธรรม์ที่มี',
    '2) ขั้นตอนที่ต้องทำทันที ณ จุดเกิดเหตุ',
    '3) เบอร์สายด่วนที่ควรโทรตอนนี้',
  ].join('\n');

  return generateWithFallback(apiKey, [{ text: prompt }]);
}
