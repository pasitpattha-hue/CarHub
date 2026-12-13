import { describe, expect, it } from 'vitest';
import {
  parseInsurancePolicyJson,
  parseMaintenanceReceiptJson,
} from './carhubGeminiService';

describe('carhubGeminiService JSON parsers', () => {
  it('parses fenced multi-item maintenance receipt JSON into 4 CarHub categories', () => {
    const raw = `\`\`\`json
{
  "date": "2026-12-10",
  "odoKm": 240150,
  "workshop": "B-Quik Demo",
  "items": [
    {
      "title": "Engine Coolant",
      "category": "pm_scheduled",
      "partsCost": 450,
      "laborCost": 150,
      "suggestedIntervalKm": 40000,
      "suggestedIntervalMonths": 24,
      "note": "ถ่ายน้ำยาหล่อเย็น"
    },
    {
      "title": "เปลี่ยนปีกนก",
      "category": "parts_repair",
      "partsCost": 2800,
      "laborCost": 600,
      "suggestedIntervalKm": null,
      "suggestedIntervalMonths": null,
      "note": ""
    },
    {
      "title": "ล้างรถ",
      "category": "care_cleaning",
      "partsCost": 250,
      "laborCost": 0,
      "suggestedIntervalKm": null,
      "suggestedIntervalMonths": null,
      "note": ""
    }
  ]
}
\`\`\``;

    const receipt = parseMaintenanceReceiptJson(raw, '2026-12-01');
    expect(receipt.date).toBe('2026-12-10');
    expect(receipt.odoKm).toBe(240150);
    expect(receipt.workshop).toBe('B-Quik Demo');
    expect(receipt.items).toHaveLength(3);
    expect(receipt.items[0].category).toBe('pm_scheduled');
    expect(receipt.items[0].partsCost).toBe(450);
    expect(receipt.items[0].suggestedIntervalKm).toBe(40000);
    expect(receipt.items[1].category).toBe('parts_repair');
    expect(receipt.items[2].category).toBe('care_cleaning');
  });

  it('parses insurance policy JSON and preserves coverage summary', () => {
    const raw = JSON.stringify({
      docType: 'INSURANCE_CLASS1',
      title: 'ประกันภัยชั้น 1 ซ่อมอู่',
      policyNumber: 'POL-DEMO-2026',
      provider: 'Demo Insurance Co.',
      hotlinePhone: '1557',
      startDate: '2026-05-01',
      expiryDate: '2027-05-01',
      premiumAmount: 12850,
      coverageSummary: 'ทุนประกัน 350,000 บาท Excess 1,000 บาท',
    });

    const policy = parseInsurancePolicyJson(raw, '2026-01-01');
    expect(policy.docType).toBe('insurance');
    expect(policy.policyNumber).toBe('POL-DEMO-2026');
    expect(policy.hotlinePhone).toBe('1557');
    expect(policy.expiryDate).toBe('2027-05-01');
    expect(policy.premiumAmount).toBe(12850);
    expect(policy.coverageSummary).toContain('Excess');
  });
});
