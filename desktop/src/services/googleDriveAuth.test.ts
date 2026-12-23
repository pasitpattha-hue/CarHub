import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  CARHUB_GOOGLE_AUTH_KEY,
  CARHUB_GOOGLE_CLIENT_ID_KEY,
  ensureFreshGoogleAccessToken,
  getStoredGoogleAuthState,
  signOutGoogleDrive,
} from './googleDriveAuth';

function installSimpleStorage() {
  const store = new Map<string, string>();
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => {
        store.set(k, String(v));
      },
      removeItem: (k: string) => {
        store.delete(k);
      },
      clear: () => {
        store.clear();
      },
    },
  });
}

describe('CarHub googleDriveAuth PKCE refresh', () => {
  beforeEach(() => {
    installSimpleStorage();
    if (typeof (globalThis as { window?: unknown }).window === 'undefined') {
      Object.defineProperty(globalThis, 'window', {
        configurable: true,
        value: globalThis,
      });
    }
    localStorage.setItem(CARHUB_GOOGLE_CLIENT_ID_KEY, 'test-carhub-client.apps.googleusercontent.com');
  });

  afterEach(() => {
    vi.restoreAllMocks();
    delete (window as { CarHubDesktop?: unknown }).CarHubDesktop;
  });

  it('returns existing valid access token without invoking IPC refresh', async () => {
    localStorage.setItem(
      CARHUB_GOOGLE_AUTH_KEY,
      JSON.stringify({
        accessToken: 'fresh-carhub-token',
        expiresAt: Date.now() + 20 * 60_000,
        user: { email: 'user@example.com', name: 'Driver' },
      })
    );
    const refreshMock = vi.fn();
    (window as { CarHubDesktop?: unknown }).CarHubDesktop = {
      isElectron: true,
      refreshGoogleToken: refreshMock,
    };

    const token = await ensureFreshGoogleAccessToken();
    expect(token).toBe('fresh-carhub-token');
    expect(refreshMock).not.toHaveBeenCalled();
  });

  it('silently refreshes expired access token via CarHubDesktop.refreshGoogleToken', async () => {
    localStorage.setItem(
      CARHUB_GOOGLE_AUTH_KEY,
      JSON.stringify({
        accessToken: 'expired-token',
        expiresAt: Date.now() - 5_000,
        user: { email: 'user@example.com', name: 'Driver' },
      })
    );
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify({ email: 'user@example.com', name: 'Driver' }), { status: 200 }))
    );
    const refreshMock = vi.fn(async () => ({
      ok: true,
      accessToken: 'renewed-carhub-token',
      expiresIn: 3600,
      hasRefreshToken: true,
    }));
    (window as { CarHubDesktop?: unknown }).CarHubDesktop = {
      isElectron: true,
      refreshGoogleToken: refreshMock,
    };

    const token = await ensureFreshGoogleAccessToken();
    expect(token).toBe('renewed-carhub-token');
    expect(refreshMock).toHaveBeenCalledTimes(1);
    expect(getStoredGoogleAuthState().accessToken).toBe('renewed-carhub-token');
    expect(getStoredGoogleAuthState().isSignedIn).toBe(true);
  });

  it('returns null cleanly when IPC refresh fails', async () => {
    localStorage.setItem(
      CARHUB_GOOGLE_AUTH_KEY,
      JSON.stringify({
        accessToken: 'expired-token',
        expiresAt: Date.now() - 5_000,
        user: null,
      })
    );
    (window as { CarHubDesktop?: unknown }).CarHubDesktop = {
      isElectron: true,
      refreshGoogleToken: vi.fn(async () => ({ ok: false, error: 'invalid_grant' })),
    };

    expect(await ensureFreshGoogleAccessToken()).toBeNull();
  });

  it('clears stored auth and calls clearGoogleTokens on sign out', async () => {
    localStorage.setItem(
      CARHUB_GOOGLE_AUTH_KEY,
      JSON.stringify({
        accessToken: 'tok-abc',
        expiresAt: Date.now() + 3_600_000,
        user: { email: 'user@example.com', name: 'Driver' },
      })
    );
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 200 })));
    const clearMock = vi.fn(async () => true);
    (window as { CarHubDesktop?: unknown }).CarHubDesktop = {
      isElectron: true,
      clearGoogleTokens: clearMock,
    };

    const next = await signOutGoogleDrive();
    expect(clearMock).toHaveBeenCalledTimes(1);
    expect(next.isSignedIn).toBe(false);
    expect(next.accessToken).toBeNull();
  });
});
