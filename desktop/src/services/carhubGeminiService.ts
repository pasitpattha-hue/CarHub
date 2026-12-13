const GEMINI_KEY_STORAGE = 'carhub_desktop_gemini_api_key_v1';
const PRIMARY_MODEL = 'gemini-2.5-flash';
const FALLBACK_MODEL = 'gemini-2.5-flash-lite';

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

async function generateWithModel(apiKey: string, model: string, prompt: string): Promise<string> {
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    model
  )}:generateContent?key=${encodeURIComponent(apiKey)}`;

  const res = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      contents: [{ parts: [{ text: prompt }] }],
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

  try {
    return await generateWithModel(apiKey, PRIMARY_MODEL, prompt);
  } catch {
    return await generateWithModel(apiKey, FALLBACK_MODEL, prompt);
  }
}
