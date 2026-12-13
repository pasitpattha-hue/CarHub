export const CARHUB_GOOGLE_CLIENT_ID_KEY = 'carhub_google_client_id_v1';
export const CARHUB_GOOGLE_AUTH_KEY = 'carhub_google_auth_v1';
export const CARHUB_ELECTRON_REDIRECT_URI = 'http://127.0.0.1:4185/oauth2callback';

export const CARHUB_GOOGLE_SCOPES = [
  'https://www.googleapis.com/auth/drive.appdata',
  'https://www.googleapis.com/auth/drive.file',
  'https://www.googleapis.com/auth/drive.readonly',
  'https://www.googleapis.com/auth/spreadsheets',
  'https://www.googleapis.com/auth/userinfo.email',
  'https://www.googleapis.com/auth/userinfo.profile',
].join(' ');

export interface GoogleUserProfile {
  email: string;
  name: string;
  picture?: string;
}

export interface GoogleDriveAuthState {
  isSignedIn: boolean;
  accessToken: string | null;
  expiresAt: number | null;
  user: GoogleUserProfile | null;
  clientId: string;
}

interface StoredAuthPayload {
  accessToken: string;
  expiresAt: number;
  user: GoogleUserProfile | null;
}

interface GoogleTokenResponse {
  access_token?: string;
  expires_in?: number;
  error?: string;
  error_description?: string;
}

interface GoogleTokenClient {
  requestAccessToken: (overrideConfig?: { prompt?: string }) => void;
}

interface GoogleAccountsOAuth2 {
  initTokenClient: (config: {
    client_id: string;
    scope: string;
    callback: (response: GoogleTokenResponse) => void;
    error_callback?: (error: { type?: string; message?: string }) => void;
  }) => GoogleTokenClient;
  revoke: (token: string, done?: () => void) => void;
}

declare global {
  interface Window {
    CarHubDesktop?: {
      isElectron?: boolean;
      platform?: string;
      signInWithGoogle?: (params: {
        clientId: string;
        scopes: string;
      }) => Promise<{ accessToken: string; expiresIn?: number }>;
    };
    google?: {
      accounts?: {
        oauth2?: GoogleAccountsOAuth2;
      };
    };
  }
}

let gisLoadPromise: Promise<void> | null = null;

function isBrowser(): boolean {
  return typeof window !== 'undefined' && typeof localStorage !== 'undefined';
}

export function getStoredGoogleClientId(): string {
  if (!isBrowser()) return '';
  try {
    return (localStorage.getItem(CARHUB_GOOGLE_CLIENT_ID_KEY) || '').trim();
  } catch {
    return '';
  }
}

export function setStoredGoogleClientId(clientId: string): void {
  if (!isBrowser()) return;
  const trimmed = clientId.trim();
  try {
    if (trimmed) {
      localStorage.setItem(CARHUB_GOOGLE_CLIENT_ID_KEY, trimmed);
    } else {
      localStorage.removeItem(CARHUB_GOOGLE_CLIENT_ID_KEY);
    }
  } catch {
    // ignore storage errors
  }
}

export function getEnvGoogleClientId(): string {
  try {
    const meta = import.meta as unknown as { env?: Record<string, string | undefined> };
    return (meta.env?.VITE_GOOGLE_CLIENT_ID || '').trim();
  } catch {
    return '';
  }
}

export function getEffectiveGoogleClientId(): string {
  return getStoredGoogleClientId() || getEnvGoogleClientId();
}

function readStoredAuth(): StoredAuthPayload | null {
  if (!isBrowser()) return null;
  try {
    const raw = localStorage.getItem(CARHUB_GOOGLE_AUTH_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as StoredAuthPayload;
    if (!parsed || typeof parsed.accessToken !== 'string' || typeof parsed.expiresAt !== 'number') {
      return null;
    }
    return parsed;
  } catch {
    return null;
  }
}

function writeStoredAuth(payload: StoredAuthPayload | null): void {
  if (!isBrowser()) return;
  try {
    if (payload) {
      localStorage.setItem(CARHUB_GOOGLE_AUTH_KEY, JSON.stringify(payload));
    } else {
      localStorage.removeItem(CARHUB_GOOGLE_AUTH_KEY);
    }
  } catch {
    // ignore storage errors
  }
}

export function clearStoredGoogleAuth(): void {
  writeStoredAuth(null);
}

export function getStoredGoogleAuthState(): GoogleDriveAuthState {
  const stored = readStoredAuth();
  const clientId = getEffectiveGoogleClientId();
  if (!stored) {
    return {
      isSignedIn: false,
      accessToken: null,
      expiresAt: null,
      user: null,
      clientId,
    };
  }
  const notExpired = stored.expiresAt > Date.now() + 60_000;
  return {
    isSignedIn: Boolean(stored.accessToken) && notExpired,
    accessToken: notExpired ? stored.accessToken : null,
    expiresAt: stored.expiresAt,
    user: stored.user,
    clientId,
  };
}

export function getActiveGoogleAccessToken(): string | null {
  const state = getStoredGoogleAuthState();
  return state.isSignedIn ? state.accessToken : null;
}

function loadGisScript(): Promise<void> {
  if (typeof window === 'undefined') {
    return Promise.reject(new Error('Google Sign-In ใช้งานได้เฉพาะบน Desktop/Browser'));
  }
  if (window.google?.accounts?.oauth2) {
    return Promise.resolve();
  }
  if (gisLoadPromise) return gisLoadPromise;

  gisLoadPromise = new Promise<void>((resolve, reject) => {
    const existing = document.querySelector<HTMLScriptElement>(
      'script[src^="https://accounts.google.com/gsi/client"]'
    );
    if (existing) {
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => reject(new Error('โหลด Google Identity Services ไม่สำเร็จ')), {
        once: true,
      });
      return;
    }
    const script = document.createElement('script');
    script.src = 'https://accounts.google.com/gsi/client';
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () => {
      gisLoadPromise = null;
      reject(new Error('โหลด Google Identity Services ไม่สำเร็จ กรุณาตรวจสอบอินเทอร์เน็ต'));
    };
    document.head.appendChild(script);
  });

  return gisLoadPromise;
}

export async function fetchGoogleUserProfile(accessToken: string): Promise<GoogleUserProfile | null> {
  try {
    const res = await fetch('https://www.googleapis.com/oauth2/v3/userinfo', {
      headers: { Authorization: `Bearer ${accessToken}` },
    });
    if (!res.ok) return null;
    const data = (await res.json()) as { email?: string; name?: string; picture?: string };
    if (!data.email && !data.name) return null;
    return {
      email: (data.email || '').trim(),
      name: (data.name || data.email || '').trim(),
      picture: data.picture,
    };
  } catch {
    return null;
  }
}

async function requestTokenViaBrowserGis(clientId: string): Promise<{ accessToken: string; expiresIn: number }> {
  await loadGisScript();
  const oauth2 = window.google?.accounts?.oauth2;
  if (!oauth2) {
    throw new Error('ไม่สามารถเริ่มต้น Google OAuth client ในเบราว์เซอร์ได้');
  }
  return new Promise<{ accessToken: string; expiresIn: number }>((resolve, reject) => {
    const client = oauth2.initTokenClient({
      client_id: clientId,
      scope: CARHUB_GOOGLE_SCOPES,
      callback: (res) => {
        if (res.error || !res.access_token) {
          reject(new Error(res.error_description || res.error || 'ยกเลิกการเข้าสู่ระบบ Gmail'));
          return;
        }
        resolve({
          accessToken: res.access_token,
          expiresIn: typeof res.expires_in === 'number' && res.expires_in > 0 ? res.expires_in : 3600,
        });
      },
      error_callback: (err) => {
        reject(new Error(err?.message || 'การเข้าสู่ระบบ Gmail ถูกปิดก่อนเสร็จสมบูรณ์'));
      },
    });
    client.requestAccessToken({ prompt: 'select_account' });
  });
}

export async function signInWithGoogleDrive(clientIdOverride?: string): Promise<GoogleDriveAuthState> {
  const effectiveId = (clientIdOverride ?? getEffectiveGoogleClientId()).trim();
  if (!effectiveId) {
    throw new Error('กรุณาวาง Google OAuth Web Client ID ในตั้งค่าก่อนเข้าสู่ระบบ Gmail');
  }
  if (clientIdOverride && clientIdOverride.trim()) {
    setStoredGoogleClientId(clientIdOverride.trim());
  }

  let tokenResult: { accessToken: string; expiresIn?: number };
  if (typeof window !== 'undefined' && window.CarHubDesktop?.signInWithGoogle) {
    tokenResult = await window.CarHubDesktop.signInWithGoogle({
      clientId: effectiveId,
      scopes: CARHUB_GOOGLE_SCOPES,
    });
  } else {
    tokenResult = await requestTokenViaBrowserGis(effectiveId);
  }

  const expiresInSec = typeof tokenResult.expiresIn === 'number' && tokenResult.expiresIn > 0 ? tokenResult.expiresIn : 3600;
  const expiresAt = Date.now() + expiresInSec * 1000;
  const profile = await fetchGoogleUserProfile(tokenResult.accessToken);
  writeStoredAuth({
    accessToken: tokenResult.accessToken,
    expiresAt,
    user: profile,
  });

  return getStoredGoogleAuthState();
}

export async function signOutGoogleDrive(): Promise<GoogleDriveAuthState> {
  const stored = readStoredAuth();
  if (stored?.accessToken) {
    try {
      await fetch(`https://oauth2.googleapis.com/revoke?token=${encodeURIComponent(stored.accessToken)}`, {
        method: 'POST',
      });
    } catch {
      // ignore network revoke errors
    }
  }
  clearStoredGoogleAuth();
  return getStoredGoogleAuthState();
}
