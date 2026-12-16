import { describe, expect, it } from 'vitest';
import {
  buildDeterministicApkDownloadUrl,
  isNewerVersion,
  normalizeVersionTag,
  parseGithubReleasePayload,
  parseReleaseTagFromRedirectUrl,
} from './carhubOtaService';

describe('carhubOtaService', () => {
  it('normalizes version tags cleanly', () => {
    expect(normalizeVersionTag('v1.0.1')).toBe('1.0.1');
    expect(normalizeVersionTag(' V2.3.4-rc.1 ')).toBe('2.3.4-rc.1');
  });

  it('compares semantic versions and pre-release suffixes accurately', () => {
    expect(isNewerVersion('1.0.1', '1.0.0')).toBe(true);
    expect(isNewerVersion('v1.10.0', '1.2.0')).toBe(true);
    expect(isNewerVersion('v1.0.0', '1.0.0')).toBe(false);
    expect(isNewerVersion('1.0.0', '1.0.1')).toBe(false);

    expect(isNewerVersion('1.0.1-beta.1', '1.0.0')).toBe(true);
    expect(isNewerVersion('1.0.1-beta.2', '1.0.1-beta.1')).toBe(true);
    expect(isNewerVersion('1.0.1', '1.0.1-beta.2')).toBe(true);
    expect(isNewerVersion('1.0.0-alpha.1', '1.0.0')).toBe(false);
  });

  it('parses GitHub release JSON payload and finds the APK asset', () => {
    const info = parseGithubReleasePayload(
      {
        tag_name: 'v1.0.2',
        body: 'In-car cockpit improvements',
        html_url: 'https://github.com/pasitpattha-hue/CarHub/releases/tag/v1.0.2',
        assets: [
          { name: 'notes.txt', browser_download_url: 'https://example.com/notes.txt' },
          {
            name: 'CarHub-v1.0.2-android.apk',
            browser_download_url: 'https://example.com/CarHub-v1.0.2-android.apk',
          },
        ],
      },
      '1.0.0'
    );

    expect(info.tagName).toBe('v1.0.2');
    expect(info.versionName).toBe('1.0.2');
    expect(info.isUpdateAvailable).toBe(true);
    expect(info.apkFileName).toBe('CarHub-v1.0.2-android.apk');
    expect(info.apkDownloadUrl).toBe('https://example.com/CarHub-v1.0.2-android.apk');
  });

  it('extracts tag and builds deterministic APK URL from redirect fallback', () => {
    expect(
      parseReleaseTagFromRedirectUrl('https://github.com/pasitpattha-hue/CarHub/releases/tag/v1.3.8')
    ).toBe('v1.3.8');
    expect(parseReleaseTagFromRedirectUrl('https://github.com/pasitpattha-hue/CarHub/releases')).toBeNull();
    expect(buildDeterministicApkDownloadUrl('1.3.8')).toBe(
      'https://github.com/pasitpattha-hue/CarHub/releases/download/v1.3.8/CarHub-v1.3.8-android.apk'
    );
  });
});
