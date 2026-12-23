import { CARHUB_SHEET_TABS } from '../utils/constants';

export const CARHUB_DRIVE_CONFIG_FILENAME = 'carhub-config.json';
export const CARHUB_DRIVE_FOLDER_NAME = 'CarHub';

export interface CarHubDriveAppConfig {
  schemaVersion: number;
  spreadsheetId: string;
  gasUrl: string;
  activeYear: number;
  autoCloudSync: boolean;
  updatedAt: string;
  updatedBy: string;
  geminiApiKey?: string;
  googleClientId?: string;
  githubReadToken?: string;
}

export class GoogleAuthExpiredError extends Error {
  constructor(message = 'สิทธิ์เข้าถึง Gmail หมดอายุ กรุณาเข้าสู่ระบบใหม่อีกครั้ง') {
    super(message);
    this.name = 'GoogleAuthExpiredError';
  }
}

export function buildDriveConfigPayload(config: CarHubDriveAppConfig): string {
  return JSON.stringify(config, null, 2);
}

export function parseDriveConfigPayload(raw: string): CarHubDriveAppConfig | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  try {
    const obj = JSON.parse(trimmed) as Partial<CarHubDriveAppConfig>;
    if (!obj || typeof obj !== 'object') return null;
    return {
      schemaVersion: typeof obj.schemaVersion === 'number' ? obj.schemaVersion : 1,
      spreadsheetId: typeof obj.spreadsheetId === 'string' ? obj.spreadsheetId.trim() : '',
      gasUrl: typeof obj.gasUrl === 'string' ? obj.gasUrl.trim() : '',
      activeYear: typeof obj.activeYear === 'number' ? obj.activeYear : 2026,
      autoCloudSync: typeof obj.autoCloudSync === 'boolean' ? obj.autoCloudSync : true,
      updatedAt: typeof obj.updatedAt === 'string' ? obj.updatedAt.trim() : '',
      updatedBy: typeof obj.updatedBy === 'string' ? obj.updatedBy.trim() : '',
      ...(typeof obj.geminiApiKey === 'string' && obj.geminiApiKey.trim()
        ? { geminiApiKey: obj.geminiApiKey.trim() }
        : {}),
      ...(typeof obj.googleClientId === 'string' && obj.googleClientId.trim()
        ? { googleClientId: obj.googleClientId.trim() }
        : {}),
      ...(typeof obj.githubReadToken === 'string' && obj.githubReadToken.trim()
        ? { githubReadToken: obj.githubReadToken.trim() }
        : {}),
    };
  } catch {
    return null;
  }
}

export function parseBatchGetValueRanges(rawJson: {
  valueRanges?: Array<{ range?: string; values?: unknown[][] }>;
}): Record<string, string[][]> {
  const out: Record<string, string[][]> = {};
  const list = rawJson.valueRanges;
  if (!Array.isArray(list)) return out;

  for (const item of list) {
    const rawRange = typeof item.range === 'string' ? item.range : '';
    const bangIdx = rawRange.indexOf('!');
    let title = (bangIdx >= 0 ? rawRange.slice(0, bangIdx) : rawRange).trim();
    if (title.startsWith("'") && title.endsWith("'") && title.length >= 2) {
      title = title.slice(1, -1).replace(/''/g, "'");
    }
    if (!title) continue;
    if (!Array.isArray(item.values)) {
      out[title] = [];
      continue;
    }
    out[title] = item.values.map((row) =>
      Array.isArray(row)
        ? row.map((cell) => (cell === null || cell === undefined ? '' : String(cell)))
        : []
    );
  }
  return out;
}

function checkAuthStatus(res: Response, label: string): void {
  if (res.status === 401) {
    throw new GoogleAuthExpiredError(`สิทธิ์เข้าถึง Google หมดอายุ (${label}) กรุณาเข้าสู่ระบบ Gmail ใหม่อีกครั้ง`);
  }
}

export async function readDriveAppConfig(
  accessToken: string
): Promise<{ fileId: string; config: CarHubDriveAppConfig } | null> {
  const q = encodeURIComponent(`name = '${CARHUB_DRIVE_CONFIG_FILENAME}' and trashed = false`);
  const listUrl = `https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=${q}&orderBy=modifiedTime%20desc&pageSize=1&fields=files(id,name,modifiedTime)`;
  const listRes = await fetch(listUrl, {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  checkAuthStatus(listRes, 'appDataFolder list');
  if (!listRes.ok) return null;

  const listJson = (await listRes.json()) as { files?: Array<{ id?: string }> };
  const fileId = listJson.files?.[0]?.id?.trim() || '';
  if (!fileId) return null;

  const mediaRes = await fetch(
    `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?alt=media`,
    { headers: { Authorization: `Bearer ${accessToken}` } }
  );
  checkAuthStatus(mediaRes, 'appDataFolder read');
  if (!mediaRes.ok) return null;

  const parsed = parseDriveConfigPayload(await mediaRes.text());
  if (!parsed) return null;
  return { fileId, config: parsed };
}

export async function saveDriveAppConfig(
  accessToken: string,
  config: CarHubDriveAppConfig,
  existingFileId?: string
): Promise<boolean> {
  const payload = buildDriveConfigPayload(config);
  let existingId = (existingFileId || '').trim();
  if (!existingId) {
    try {
      existingId = (await readDriveAppConfig(accessToken))?.fileId || '';
    } catch (err) {
      if (err instanceof GoogleAuthExpiredError) throw err;
    }
  }

  if (existingId) {
    const patchRes = await fetch(
      `https://www.googleapis.com/upload/drive/v3/files/${encodeURIComponent(existingId)}?uploadType=media&fields=id`,
      {
        method: 'PATCH',
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Content-Type': 'application/json; charset=utf-8',
        },
        body: payload,
      }
    );
    checkAuthStatus(patchRes, 'appDataFolder patch');
    return patchRes.ok;
  }

  const boundary = `carhub_cfg_${Date.now()}_${Math.random().toString(16).slice(2)}`;
  const metadata = JSON.stringify({
    name: CARHUB_DRIVE_CONFIG_FILENAME,
    parents: ['appDataFolder'],
  });
  const multipartBody = [
    `--${boundary}`,
    'Content-Type: application/json; charset=UTF-8',
    '',
    metadata,
    `--${boundary}`,
    'Content-Type: application/json; charset=UTF-8',
    '',
    payload,
    `--${boundary}--`,
    '',
  ].join('\r\n');

  const createRes = await fetch(
    'https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id',
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        'Content-Type': `multipart/related; boundary=${boundary}`,
      },
      body: multipartBody,
    }
  );
  checkAuthStatus(createRes, 'appDataFolder create');
  return createRes.ok;
}

export async function findCarHubWorkbookInDrive(
  accessToken: string,
  year: number
): Promise<string | null> {
  const queries = [
    `name = '${year}_CarHub' and mimeType = 'application/vnd.google-apps.spreadsheet' and trashed = false`,
    `name contains '_CarHub' and mimeType = 'application/vnd.google-apps.spreadsheet' and trashed = false`,
  ];
  for (const qRaw of queries) {
    const q = encodeURIComponent(qRaw);
    const url = `https://www.googleapis.com/drive/v3/files?spaces=drive&q=${q}&orderBy=modifiedTime%20desc&pageSize=5&fields=files(id,name,modifiedTime)`;
    const res = await fetch(url, {
      headers: { Authorization: `Bearer ${accessToken}` },
    });
    checkAuthStatus(res, 'Drive search');
    if (!res.ok) continue;
    const json = (await res.json()) as { files?: Array<{ id?: string }> };
    const id = json.files?.[0]?.id?.trim() || '';
    if (id) return id;
  }
  return null;
}

async function findOrCreateCarHubFolder(accessToken: string): Promise<string | null> {
  const q = encodeURIComponent(
    `name = '${CARHUB_DRIVE_FOLDER_NAME}' and mimeType = 'application/vnd.google-apps.folder' and trashed = false`
  );
  const findRes = await fetch(
    `https://www.googleapis.com/drive/v3/files?spaces=drive&q=${q}&pageSize=1&fields=files(id,name)`,
    { headers: { Authorization: `Bearer ${accessToken}` } }
  );
  if (findRes.ok) {
    const json = (await findRes.json()) as { files?: Array<{ id?: string }> };
    const id = json.files?.[0]?.id?.trim() || '';
    if (id) return id;
  }
  const createRes = await fetch('https://www.googleapis.com/drive/v3/files?fields=id', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${accessToken}`,
      'Content-Type': 'application/json; charset=utf-8',
    },
    body: JSON.stringify({
      name: CARHUB_DRIVE_FOLDER_NAME,
      mimeType: 'application/vnd.google-apps.folder',
    }),
  });
  if (!createRes.ok) return null;
  const created = (await createRes.json()) as { id?: string };
  return created.id?.trim() || null;
}

export async function createCarHubWorkbookInDrive(
  accessToken: string,
  year: number
): Promise<string | null> {
  const createRes = await fetch(
    'https://sheets.googleapis.com/v4/spreadsheets?fields=spreadsheetId',
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        'Content-Type': 'application/json; charset=utf-8',
      },
      body: JSON.stringify({
        properties: { title: `${year}_CarHub` },
        sheets: CARHUB_SHEET_TABS.map((title) => ({ properties: { title } })),
      }),
    }
  );
  checkAuthStatus(createRes, 'Sheets create');
  if (!createRes.ok) return null;

  const created = (await createRes.json()) as { spreadsheetId?: string };
  const spreadsheetId = created.spreadsheetId?.trim() || '';
  if (!spreadsheetId) return null;

  // Best-effort move into /CarHub folder
  try {
    const folderId = await findOrCreateCarHubFolder(accessToken);
    if (folderId) {
      const metaRes = await fetch(
        `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(spreadsheetId)}?fields=parents`,
        { headers: { Authorization: `Bearer ${accessToken}` } }
      );
      let prevParents = '';
      if (metaRes.ok) {
        const metaJson = (await metaRes.json()) as { parents?: string[] };
        prevParents = Array.isArray(metaJson.parents) ? metaJson.parents.join(',') : '';
      }
      const removeParam = prevParents ? `&removeParents=${encodeURIComponent(prevParents)}` : '';
      await fetch(
        `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(spreadsheetId)}?addParents=${encodeURIComponent(folderId)}${removeParam}&fields=id`,
        {
          method: 'PATCH',
          headers: {
            Authorization: `Bearer ${accessToken}`,
            'Content-Type': 'application/json; charset=utf-8',
          },
          body: '{}',
        }
      );
    }
  } catch {
    // ignore folder move failures
  }

  return spreadsheetId;
}

export async function pullTwelveTabsViaSheetsApi(
  accessToken: string,
  spreadsheetId: string
): Promise<{ existingTitles: Set<string>; sheets: Record<string, string[][]> } | null> {
  const metaRes = await fetch(
    `https://sheets.googleapis.com/v4/spreadsheets/${encodeURIComponent(
      spreadsheetId
    )}?fields=spreadsheetId,sheets.properties.title`,
    { headers: { Authorization: `Bearer ${accessToken}` } }
  );
  checkAuthStatus(metaRes, 'Sheets metadata');
  if (metaRes.status === 404) return null;
  if (!metaRes.ok) {
    throw new Error(`Google Sheets API HTTP ${metaRes.status}`);
  }

  const metaJson = (await metaRes.json()) as {
    sheets?: Array<{ properties?: { title?: string } }>;
  };
  const existingTitles = new Set<string>();
  for (const s of metaJson.sheets ?? []) {
    const title = s.properties?.title?.trim();
    if (title) existingTitles.add(title);
  }

  const targetTabs = CARHUB_SHEET_TABS.filter((tab) => existingTitles.has(tab));
  if (targetTabs.length === 0) {
    return { existingTitles, sheets: {} };
  }

  const rangesQuery = targetTabs
    .map((tab) => `ranges=${encodeURIComponent(`'${tab}'`)}`)
    .join('&');
  const batchRes = await fetch(
    `https://sheets.googleapis.com/v4/spreadsheets/${encodeURIComponent(
      spreadsheetId
    )}/values:batchGet?${rangesQuery}&valueRenderOption=UNFORMATTED_VALUE&dateTimeRenderOption=FORMATTED_STRING`,
    { headers: { Authorization: `Bearer ${accessToken}` } }
  );
  checkAuthStatus(batchRes, 'Sheets batchGet');
  if (!batchRes.ok) {
    throw new Error(`Google Sheets batchGet HTTP ${batchRes.status}`);
  }

  const batchJson = (await batchRes.json()) as {
    valueRanges?: Array<{ range?: string; values?: unknown[][] }>;
  };
  return {
    existingTitles,
    sheets: parseBatchGetValueRanges(batchJson),
  };
}

export async function pushTwelveTabsViaSheetsApi(
  accessToken: string,
  spreadsheetId: string,
  existingTitles: Set<string>,
  sheetsPayload: Record<string, string[][]>,
  previousRowCounts: Record<string, number> = {}
): Promise<void> {
  const tabNames = Object.keys(sheetsPayload);
  const missingTabs = tabNames.filter((t) => !existingTitles.has(t));

  if (missingTabs.length > 0) {
    const addRes = await fetch(
      `https://sheets.googleapis.com/v4/spreadsheets/${encodeURIComponent(spreadsheetId)}:batchUpdate`,
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Content-Type': 'application/json; charset=utf-8',
        },
        body: JSON.stringify({
          requests: missingTabs.map((title) => ({ addSheet: { properties: { title } } })),
        }),
      }
    );
    checkAuthStatus(addRes, 'Sheets addSheet');
    if (!addRes.ok) {
      throw new Error(`เพิ่มแท็บ Google Sheet ไม่สำเร็จ (HTTP ${addRes.status})`);
    }
  }

  // Write-first: update values starting at A1 BEFORE clearing any trailing rows so
  // another device pulling mid-sync (or a dropped connection) never sees a blank sheet.
  const data = tabNames
    .filter((tab) => (sheetsPayload[tab]?.length ?? 0) > 0)
    .map((tab) => ({
      range: `'${tab}'!A1`,
      majorDimension: 'ROWS',
      values: sheetsPayload[tab],
    }));

  const updateRes = await fetch(
    `https://sheets.googleapis.com/v4/spreadsheets/${encodeURIComponent(
      spreadsheetId
    )}/values:batchUpdate`,
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        'Content-Type': 'application/json; charset=utf-8',
      },
      body: JSON.stringify({
        valueInputOption: 'RAW',
        data,
      }),
    }
  );
  checkAuthStatus(updateRes, 'Sheets batchUpdate');
  if (!updateRes.ok) {
    throw new Error(`อัปเดตข้อมูลขึ้น Google Sheet ไม่สำเร็จ (HTTP ${updateRes.status})`);
  }

  const trailingClearRanges = tabNames.reduce<string[]>((acc, tab) => {
    const prevCount = previousRowCounts[tab] ?? 0;
    const newCount = Math.max(1, sheetsPayload[tab]?.length ?? 0);
    if (prevCount > newCount) {
      acc.push(`'${tab}'!A${newCount + 1}:Z${prevCount}`);
    }
    return acc;
  }, []);

  if (trailingClearRanges.length > 0) {
    const clearRes = await fetch(
      `https://sheets.googleapis.com/v4/spreadsheets/${encodeURIComponent(
        spreadsheetId
      )}/values:batchClear`,
      {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Content-Type': 'application/json; charset=utf-8',
        },
        body: JSON.stringify({
          ranges: trailingClearRanges,
        }),
      }
    );
    checkAuthStatus(clearRes, 'Sheets batchClear');
    if (!clearRes.ok) {
      throw new Error(`ล้างแถวส่วนเกินบน Google Sheet ไม่สำเร็จ (HTTP ${clearRes.status})`);
    }
  }
}
