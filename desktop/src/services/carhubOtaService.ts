export const CARHUB_DESKTOP_VERSION = '1.4.2';
export const CARHUB_GITHUB_RELEASES_API =
  'https://api.github.com/repos/pasitpattha-hue/CarHub/releases/latest';
export const CARHUB_GITHUB_RELEASES_URL =
  'https://github.com/pasitpattha-hue/CarHub/releases';

export interface DesktopOtaReleaseInfo {
  tagName: string;
  versionName: string;
  currentVersionName: string;
  isUpdateAvailable: boolean;
  changelog: string;
  releaseUrl: string;
  apkDownloadUrl?: string;
  apkFileName?: string;
  noReleasePublishedYet: boolean;
}

export function normalizeVersionTag(rawTag: string): string {
  return rawTag.trim().replace(/^[vV]/, '').trim();
}

interface ParsedSemVer {
  core: number[];
  pre: string[];
}

function parseSemVer(raw: string): ParsedSemVer {
  const withoutBuild = normalizeVersionTag(raw).split('+')[0]?.trim() || '0';
  const dashIdx = withoutBuild.indexOf('-');
  const coreStr = dashIdx >= 0 ? withoutBuild.slice(0, dashIdx) : withoutBuild;
  const preStr = dashIdx >= 0 ? withoutBuild.slice(dashIdx + 1) : '';

  const core = coreStr.split('.').map((seg) => {
    const match = /^\d+/.exec(seg);
    return match ? Number.parseInt(match[0], 10) : 0;
  });

  const pre = preStr ? preStr.split('.').filter(Boolean) : [];
  return { core: core.length > 0 ? core : [0], pre };
}

export function compareSemVer(remoteVersion: string, localVersion: string): number {
  const r = parseSemVer(remoteVersion);
  const l = parseSemVer(localVersion);
  const maxLen = Math.max(r.core.length, l.core.length);
  for (let i = 0; i < maxLen; i += 1) {
    const rv = r.core[i] ?? 0;
    const lv = l.core[i] ?? 0;
    if (rv !== lv) return rv > lv ? 1 : -1;
  }

  if (r.pre.length === 0 && l.pre.length === 0) return 0;
  if (r.pre.length === 0) return 1;
  if (l.pre.length === 0) return -1;

  const maxPre = Math.max(r.pre.length, l.pre.length);
  for (let i = 0; i < maxPre; i += 1) {
    const rp = r.pre[i];
    const lp = l.pre[i];
    if (rp === undefined) return -1;
    if (lp === undefined) return 1;

    const rNum = /^\d+$/.test(rp) ? Number.parseInt(rp, 10) : null;
    const lNum = /^\d+$/.test(lp) ? Number.parseInt(lp, 10) : null;
    if (rNum !== null && lNum !== null) {
      if (rNum !== lNum) return rNum > lNum ? 1 : -1;
    } else if (rNum !== null) {
      return -1;
    } else if (lNum !== null) {
      return 1;
    } else if (rp !== lp) {
      return rp > lp ? 1 : -1;
    }
  }
  return 0;
}

export function isNewerVersion(remoteTagOrVersion: string, currentVersion: string): boolean {
  return compareSemVer(remoteTagOrVersion, currentVersion) > 0;
}

export function parseReleaseTagFromRedirectUrl(locationUrl: string): string | null {
  const match = /\/releases\/tag\/([^/?#]+)/i.exec(locationUrl.trim());
  return match && match[1] ? match[1] : null;
}

export function buildDeterministicApkDownloadUrl(tagName: string): string {
  const cleanTag = tagName.trim().replace(/^v?/i, 'v');
  return `https://github.com/pasitpattha-hue/CarHub/releases/download/${cleanTag}/CarHub-${cleanTag}-android.apk`;
}

interface GithubReleaseAssetPayload {
  name?: string;
  browser_download_url?: string;
}

export interface GithubReleaseApiPayload {
  tag_name?: string;
  body?: string;
  html_url?: string;
  assets?: GithubReleaseAssetPayload[];
}

export function parseGithubReleasePayload(
  payload: GithubReleaseApiPayload,
  currentVersion: string = CARHUB_DESKTOP_VERSION
): DesktopOtaReleaseInfo {
  const tagName = (payload.tag_name || '').trim();
  const versionName = normalizeVersionTag(tagName) || normalizeVersionTag(currentVersion);
  const currentVersionName = normalizeVersionTag(currentVersion);
  const apkAsset = (payload.assets || []).find(
    (asset) =>
      typeof asset.name === 'string' &&
      asset.name.toLowerCase().endsWith('.apk') &&
      typeof asset.browser_download_url === 'string' &&
      asset.browser_download_url.length > 0
  );

  return {
    tagName: tagName || `v${currentVersionName}`,
    versionName,
    currentVersionName,
    isUpdateAvailable: Boolean(tagName) && isNewerVersion(versionName, currentVersionName),
    changelog: (payload.body || '').trim() || 'ไม่มีรายละเอียดการเปลี่ยนแปลง',
    releaseUrl: (payload.html_url || '').trim() || CARHUB_GITHUB_RELEASES_URL,
    apkDownloadUrl: apkAsset?.browser_download_url,
    apkFileName: apkAsset?.name,
    noReleasePublishedYet: false,
  };
}

export async function checkLatestGithubRelease(
  currentVersion: string = CARHUB_DESKTOP_VERSION
): Promise<DesktopOtaReleaseInfo> {
  const res = await fetch(CARHUB_GITHUB_RELEASES_API, {
    headers: { Accept: 'application/vnd.github+json' },
  });

  if (res.status === 404) {
    const cleanCur = normalizeVersionTag(currentVersion);
    return {
      tagName: `v${cleanCur}`,
      versionName: cleanCur,
      currentVersionName: cleanCur,
      isUpdateAvailable: false,
      changelog: 'ยังไม่มี Release ที่เผยแพร่บน GitHub (สร้าง Tag vX.Y.Z เพื่อเริ่ม OTA)',
      releaseUrl: CARHUB_GITHUB_RELEASES_URL,
      noReleasePublishedYet: true,
    };
  }

  if (res.status === 403 || res.status === 429) {
    throw new Error(
      `GitHub API ชั่วคราวเต็มโควต้า (HTTP ${res.status}) สามารถกดปุ่ม "เปิด GitHub Release" เพื่อดาวน์โหลดไฟล์ล่าสุดได้โดยตรง`
    );
  }

  if (!res.ok) {
    throw new Error(`GitHub API HTTP ${res.status}`);
  }

  const data = (await res.json()) as GithubReleaseApiPayload;
  return parseGithubReleasePayload(data, currentVersion);
}
