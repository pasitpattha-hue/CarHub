const { app, BrowserWindow, Menu, Tray, ipcMain, nativeImage, safeStorage, shell } = require('electron');
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');

const STATIC_PORT = 4185;
const MASTER_SHEET_URL = 'https://docs.google.com/spreadsheets/d/YOUR_CARHUB_SPREADSHEET_ID/edit';

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.txt': 'text/plain; charset=utf-8',
};

let mainWindow = null;
let tray = null;
let staticServer = null;
let activeServerPort = STATIC_PORT;
let isQuitting = false;
const pendingOAuthFlows = new Map();

const gotSingleInstanceLock = app.requestSingleInstanceLock();
if (!gotSingleInstanceLock) {
  app.quit();
}

app.setAppUserModelId('com.carhub.desktop');

function getAssetPath(...segments) {
  return path.join(__dirname, '..', ...segments);
}

function getIconPath(ext = 'ico') {
  const buildPath = getAssetPath('build', `icon.${ext}`);
  if (fs.existsSync(buildPath)) return buildPath;
  const publicPath = getAssetPath('public', `icon.${ext}`);
  if (fs.existsSync(publicPath)) return publicPath;
  return getAssetPath('public', 'icon.ico');
}

function loadLocalRuntimeConfig() {
  const candidates = [];
  try {
    candidates.push(path.join(app.getPath('userData'), 'carhub-local.json'));
  } catch {
    // ignore before ready
  }
  candidates.push(
    path.join(path.dirname(process.execPath), 'carhub-local.json'),
    path.join(__dirname, '..', 'carhub-local.json')
  );

  for (const filePath of candidates) {
    try {
      if (fs.existsSync(filePath)) {
        const raw = JSON.parse(fs.readFileSync(filePath, 'utf8'));
        if (raw && typeof raw === 'object') {
          return {
            spreadsheetId: typeof raw.spreadsheetId === 'string' ? raw.spreadsheetId.trim() : '',
            gasUrl: typeof raw.gasUrl === 'string' ? raw.gasUrl.trim() : '',
            geminiApiKey: typeof raw.geminiApiKey === 'string' ? raw.geminiApiKey.trim() : '',
            googleClientId: typeof raw.googleClientId === 'string' ? raw.googleClientId.trim() : '',
            googleClientSecret:
              typeof raw.googleClientSecret === 'string' ? raw.googleClientSecret.trim() : '',
            activeYear: typeof raw.activeYear === 'number' ? raw.activeYear : undefined,
          };
        }
      }
    } catch {
      // ignore malformed local config
    }
  }
  return { spreadsheetId: '', gasUrl: '', googleClientId: '', googleClientSecret: '' };
}

function resolveOAuthVaultPath() {
  return path.join(app.getPath('userData'), 'carhub-oauth-vault.json');
}

function readOAuthVault() {
  const vaultFile = resolveOAuthVaultPath();
  try {
    if (!fs.existsSync(vaultFile)) {
      return { refreshToken: '', clientSecret: '' };
    }
    const raw = fs.readFileSync(vaultFile, 'utf8');
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object') {
      return { refreshToken: '', clientSecret: '' };
    }
    let jsonText = '';
    if (
      parsed.encrypted === true &&
      typeof parsed.data === 'string' &&
      safeStorage.isEncryptionAvailable()
    ) {
      jsonText = safeStorage.decryptString(Buffer.from(parsed.data, 'base64'));
    } else if (typeof parsed.data === 'string') {
      jsonText = Buffer.from(parsed.data, 'base64').toString('utf8');
    } else {
      return {
        refreshToken: typeof parsed.refreshToken === 'string' ? parsed.refreshToken.trim() : '',
        clientSecret: typeof parsed.clientSecret === 'string' ? parsed.clientSecret.trim() : '',
      };
    }
    const inner = JSON.parse(jsonText);
    return {
      refreshToken: typeof inner?.refreshToken === 'string' ? inner.refreshToken.trim() : '',
      clientSecret: typeof inner?.clientSecret === 'string' ? inner.clientSecret.trim() : '',
    };
  } catch {
    return { refreshToken: '', clientSecret: '' };
  }
}

function writeOAuthVault(patch) {
  const vaultFile = resolveOAuthVaultPath();
  const current = readOAuthVault();
  const next = {
    refreshToken:
      patch.refreshToken !== undefined
        ? String(patch.refreshToken || '').trim()
        : current.refreshToken,
    clientSecret:
      patch.clientSecret !== undefined
        ? String(patch.clientSecret || '').trim()
        : current.clientSecret,
  };
  const innerJson = JSON.stringify(next);
  let envelope;
  if (safeStorage.isEncryptionAvailable()) {
    const enc = safeStorage.encryptString(innerJson);
    envelope = { encrypted: true, data: enc.toString('base64') };
  } else {
    envelope = { encrypted: false, data: Buffer.from(innerJson, 'utf8').toString('base64') };
  }
  fs.mkdirSync(path.dirname(vaultFile), { recursive: true });
  fs.writeFileSync(vaultFile, JSON.stringify(envelope), 'utf8');
  return next;
}

function clearOAuthRefreshToken() {
  writeOAuthVault({ refreshToken: '' });
}

function resolveDesktopClientSecret(explicitSecret) {
  const direct = typeof explicitSecret === 'string' ? explicitSecret.trim() : '';
  if (direct) return direct;
  const vault = readOAuthVault();
  if (vault.clientSecret) return vault.clientSecret;
  const cfg = loadLocalRuntimeConfig();
  return typeof cfg.googleClientSecret === 'string' ? cfg.googleClientSecret.trim() : '';
}

function getDesktopOAuthStatusPayload() {
  const vault = readOAuthVault();
  const cfg = loadLocalRuntimeConfig();
  const hasSecretFromConfig = Boolean(
    typeof cfg.googleClientSecret === 'string' && cfg.googleClientSecret.trim()
  );
  return {
    hasRefreshToken: Boolean(vault.refreshToken),
    hasClientSecret: Boolean(vault.clientSecret || hasSecretFromConfig),
  };
}

function generatePkcePair() {
  const codeVerifier = crypto.randomBytes(48).toString('base64url');
  const codeChallenge = crypto.createHash('sha256').update(codeVerifier).digest('base64url');
  return { codeVerifier, codeChallenge };
}

async function exchangeGoogleCodeForTokens({ clientId, clientSecret, code, codeVerifier, redirectUri }) {
  const body = new URLSearchParams({
    client_id: clientId,
    client_secret: clientSecret,
    code,
    code_verifier: codeVerifier,
    redirect_uri: redirectUri,
    grant_type: 'authorization_code',
  });
  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.access_token) {
    throw new Error(
      data.error_description || data.error || `แลก Token กับ Google ไม่สำเร็จ (HTTP ${res.status})`
    );
  }
  return {
    accessToken: String(data.access_token),
    expiresIn: Number(data.expires_in) || 3600,
    refreshToken: typeof data.refresh_token === 'string' ? data.refresh_token.trim() : '',
  };
}

async function refreshGoogleAccessToken({ clientId, clientSecret, refreshToken }) {
  const body = new URLSearchParams({
    client_id: clientId,
    client_secret: clientSecret,
    refresh_token: refreshToken,
    grant_type: 'refresh_token',
  });
  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.access_token) {
    return {
      ok: false,
      error: String(data.error || `http_${res.status}`),
      errorDescription: typeof data.error_description === 'string' ? data.error_description : '',
    };
  }
  return {
    ok: true,
    accessToken: String(data.access_token),
    expiresIn: Number(data.expires_in) || 3600,
    refreshToken: typeof data.refresh_token === 'string' ? data.refresh_token.trim() : '',
  };
}

function escapeHtmlText(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function buildStaticOAuthResultHtml({ ok, title, desc }) {
  return `<!DOCTYPE html>
<html lang="th">
<head>
  <meta charset="UTF-8" />
  <title>CarHub Google Sign-In</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; background: #0b1120; color: #e2e8f0; display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; }
    .card { background: #1e293b; border: 1px solid #334155; border-radius: 16px; padding: 28px 32px; max-width: 440px; text-align: center; box-shadow: 0 20px 50px rgba(0,0,0,.4); }
    h1 { font-size: 18px; margin: 0 0 10px; color: ${ok ? '#34d399' : '#f87171'}; }
    p { font-size: 14px; line-height: 1.5; color: #cbd5e1; margin: 0; }
  </style>
</head>
<body>
  <div class="card">
    <h1>${escapeHtmlText(title)}</h1>
    <p>${escapeHtmlText(desc)}</p>
  </div>
  ${ok ? '<script>setTimeout(function () { window.close(); }, 1200);</script>' : ''}
</body>
</html>`;
}

const PERSONAL_OS_CURRENT_APP = 'car_hub';
const PERSONAL_OS_APPS = {
  money_expense: {
    label: 'Money Expense',
    localUrl: 'http://127.0.0.1:4173',
    releaseUrl: 'https://github.com/pasitpattha-hue/Money-Expense/releases/latest',
    exeCandidates: () => [
      path.resolve(path.dirname(process.execPath), '..', '..', '..', '..', 'Money Expense', 'release', 'win-unpacked', 'Money Expense.exe'),
      path.resolve(__dirname, '..', '..', '..', 'Money Expense', 'release', 'win-unpacked', 'Money Expense.exe'),
      'D:\\Develop\\Money Expense\\release\\win-unpacked\\Money Expense.exe',
    ],
  },
  health_hub: {
    label: 'HealthHub Crystal',
    localUrl: 'http://127.0.0.1:4183',
    releaseUrl: 'https://github.com/pasitpattha-hue/HealthHub/releases/latest',
    exeCandidates: () => [
      path.resolve(path.dirname(process.execPath), '..', '..', '..', '..', 'HealthHub', 'desktop', 'release', 'win-unpacked', 'HealthHub Crystal.exe'),
      path.resolve(__dirname, '..', '..', '..', 'HealthHub', 'desktop', 'release', 'win-unpacked', 'HealthHub Crystal.exe'),
      'D:\\Develop\\HealthHub\\desktop\\release\\win-unpacked\\HealthHub Crystal.exe',
    ],
  },
  car_hub: {
    label: 'CarHub',
    localUrl: 'http://127.0.0.1:4185',
    releaseUrl: 'https://github.com/pasitpattha-hue/CarHub/releases/latest',
    exeCandidates: () => [
      process.execPath,
      path.resolve(__dirname, '..', 'release', 'win-unpacked', 'CarHub.exe'),
      'D:\\Develop\\CarHub\\desktop\\release\\win-unpacked\\CarHub.exe',
    ],
  },
  condo_pop: {
    label: 'CondoPop',
    localUrl: 'http://127.0.0.1:5173',
    releaseUrl: 'https://github.com/pasitpattha-hue/Condo-Pop/releases/latest',
    exeCandidates: () => [],
  },
};

function findInstalledAppExe(appId) {
  const entry = PERSONAL_OS_APPS[appId];
  if (!entry) return null;
  for (const candidate of entry.exeCandidates()) {
    try {
      if (candidate && fs.existsSync(candidate) && fs.statSync(candidate).isFile()) {
        return candidate;
      }
    } catch {
      // ignore inaccessible path
    }
  }
  return null;
}

function probeLocalUrl(url, timeoutMs = 600) {
  return new Promise((resolve) => {
    try {
      const req = http.request(url, { method: 'HEAD', timeout: timeoutMs }, (res) => {
        res.resume();
        resolve((res.statusCode || 0) >= 200 && (res.statusCode || 0) < 500);
      });
      req.on('timeout', () => {
        req.destroy();
        resolve(false);
      });
      req.on('error', () => resolve(false));
      req.end();
    } catch {
      resolve(false);
    }
  });
}

async function getPersonalOsAppsStatus() {
  const status = {};
  for (const appId of Object.keys(PERSONAL_OS_APPS)) {
    const entry = PERSONAL_OS_APPS[appId];
    const exePath = appId === PERSONAL_OS_CURRENT_APP ? process.execPath : findInstalledAppExe(appId);
    const localReachable = exePath ? false : await probeLocalUrl(entry.localUrl, 450);
    status[appId] = {
      appId,
      label: entry.label,
      isCurrent: appId === PERSONAL_OS_CURRENT_APP,
      installed: Boolean(exePath),
      localReachable,
      releaseUrl: entry.releaseUrl,
    };
  }
  return status;
}

async function launchPersonalOsApp(appId) {
  if (typeof appId !== 'string' || !Object.prototype.hasOwnProperty.call(PERSONAL_OS_APPS, appId)) {
    return { ok: false, method: 'invalid', message: 'ไม่พบแอปที่ระบุใน Personal OS' };
  }
  if (appId === PERSONAL_OS_CURRENT_APP) {
    showMainWindow();
    return { ok: true, method: 'self' };
  }
  const entry = PERSONAL_OS_APPS[appId];
  const exePath = findInstalledAppExe(appId);
  if (exePath) {
    try {
      const child = spawn(exePath, [], { detached: true, stdio: 'ignore', windowsHide: false });
      child.unref();
      return { ok: true, method: 'exe', path: exePath };
    } catch (err) {
      return {
        ok: false,
        method: 'unavailable',
        releaseUrl: entry.releaseUrl,
        message: err instanceof Error ? err.message : `ไม่สามารถเปิด ${entry.label} ได้`,
      };
    }
  }
  const reachable = await probeLocalUrl(entry.localUrl, 600);
  if (reachable) {
    await shell.openExternal(entry.localUrl);
    return { ok: true, method: 'url', url: entry.localUrl };
  }
  return {
    ok: false,
    method: 'unavailable',
    releaseUrl: entry.releaseUrl,
    message: `ยังไม่พบ ${entry.label} ในเครื่อง (สามารถดาวน์โหลดจาก GitHub Releases ได้)`,
  };
}

function getMasterSheetUrl() {
  const cfg = loadLocalRuntimeConfig();
  if (cfg.spreadsheetId && cfg.spreadsheetId !== 'YOUR_CARHUB_SPREADSHEET_ID') {
    return `https://docs.google.com/spreadsheets/d/${cfg.spreadsheetId}/edit`;
  }
  return MASTER_SHEET_URL;
}

function renderOAuthCallbackHtml() {
  return `<!DOCTYPE html>
<html lang="th">
<head>
  <meta charset="UTF-8" />
  <title>CarHub Google Sign-In</title>
  <style>
    body { font-family: system-ui, -apple-system, sans-serif; background: #0b1120; color: #e2e8f0; display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; }
    .card { background: #1e293b; border: 1px solid #334155; border-radius: 16px; padding: 28px 32px; max-width: 440px; text-align: center; box-shadow: 0 20px 50px rgba(0,0,0,.4); }
    h1 { font-size: 18px; margin: 0 0 10px; color: #38bdf8; }
    p { font-size: 14px; line-height: 1.5; color: #cbd5e1; margin: 0; }
  </style>
</head>
<body>
  <div class="card">
    <h1 id="title">กำลังยืนยันตัวตนกับ CarHub...</h1>
    <p id="msg">โปรดรอสักครู่ ระบบกำลังส่งสิทธิ์กลับไปยังโปรแกรม CarHub</p>
  </div>
  <script>
    (function () {
      var hashParams = new URLSearchParams(window.location.hash ? window.location.hash.slice(1) : '');
      var queryParams = new URLSearchParams(window.location.search || '');
      var payload = {
        accessToken: hashParams.get('access_token') || '',
        expiresIn: Number(hashParams.get('expires_in') || 3600),
        state: hashParams.get('state') || queryParams.get('state') || '',
        error: hashParams.get('error') || queryParams.get('error') || '',
        errorDescription: hashParams.get('error_description') || queryParams.get('error_description') || ''
      };
      fetch('/oauth2callback-finish', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload)
      }).then(function () {
        var titleEl = document.getElementById('title');
        var msgEl = document.getElementById('msg');
        if (payload.error) {
          titleEl.textContent = 'การเข้าสู่ระบบไม่สำเร็จ';
          msgEl.textContent = payload.errorDescription || payload.error;
        } else {
          titleEl.textContent = 'เข้าสู่ระบบ Gmail สำเร็จแล้ว!';
          msgEl.textContent = 'สามารถปิดแท็บเบราว์เซอร์นี้ แล้วกลับไปใช้งานโปรแกรม CarHub ได้ทันทีครับ';
        }
      }).catch(function () {
        document.getElementById('title').textContent = 'เกิดข้อผิดพลาดในการเชื่อมต่อ CarHub';
        document.getElementById('msg').textContent = 'กรุณาปิดหน้านี้แล้วลองเข้าสู่ระบบใหม่อีกครั้งในโปรแกรม CarHub';
      });
    })();
  </script>
</body>
</html>`;
}

function startStaticServer(distDir) {
  return new Promise((resolve, reject) => {
    const resolvedDistDir = path.resolve(distDir);
    const indexHtmlPath = path.join(resolvedDistDir, 'index.html');

    const server = http.createServer((req, res) => {
      let pathname = '/';
      let reqUrl = null;
      try {
        reqUrl = new URL(req.url || '/', 'http://127.0.0.1');
        pathname = decodeURIComponent(reqUrl.pathname || '/');
      } catch {
        res.writeHead(400, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end('Bad Request');
        return;
      }

      if (req.method === 'POST' && pathname === '/oauth2callback-finish') {
        let rawBody = '';
        let aborted = false;
        req.on('data', (chunk) => {
          rawBody += chunk;
          if (rawBody.length > 16384) {
            aborted = true;
            res.writeHead(413, { 'Content-Type': 'application/json; charset=utf-8' });
            res.end(JSON.stringify({ ok: false }));
            req.destroy();
          }
        });
        req.on('end', () => {
          if (aborted) return;
          try {
            const parsed = JSON.parse(rawBody || '{}');
            const state = typeof parsed.state === 'string' ? parsed.state : '';
            const pending = pendingOAuthFlows.get(state);
            if (pending) {
              clearTimeout(pending.timer);
              pendingOAuthFlows.delete(state);
              if (parsed.error) {
                pending.reject(new Error(parsed.errorDescription || parsed.error));
              } else if (typeof parsed.accessToken === 'string' && parsed.accessToken) {
                pending.resolve({
                  accessToken: parsed.accessToken,
                  expiresIn: typeof parsed.expiresIn === 'number' && parsed.expiresIn > 0 ? parsed.expiresIn : 3600,
                });
              } else {
                pending.reject(new Error('Google did not return an access token'));
              }
              showMainWindow();
            }
          } catch {
            // ignore malformed payload
          }
          res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
          res.end(JSON.stringify({ ok: true }));
        });
        return;
      }

      if (req.method !== 'GET' && req.method !== 'HEAD') {
        res.writeHead(405, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end('Method Not Allowed');
        return;
      }

      if (pathname === '/oauth2callback') {
        const codeParam = reqUrl ? reqUrl.searchParams.get('code')?.trim() || '' : '';
        const stateParam = reqUrl ? reqUrl.searchParams.get('state')?.trim() || '' : '';
        const errorParam = reqUrl ? reqUrl.searchParams.get('error')?.trim() || '' : '';
        const errorDescParam = reqUrl ? reqUrl.searchParams.get('error_description')?.trim() || '' : '';

        if (req.method === 'GET' && stateParam && (codeParam || errorParam)) {
          const flow = pendingOAuthFlows.get(stateParam);
          if (flow && flow.mode === 'code') {
            pendingOAuthFlows.delete(stateParam);
            clearTimeout(flow.timer);
            showMainWindow();

            if (errorParam || !codeParam) {
              const message = errorDescParam || errorParam || 'ไม่ได้รับสิทธิ์การเข้าถึงจาก Google';
              flow.reject(new Error(message));
              res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
              res.end(
                buildStaticOAuthResultHtml({
                  ok: false,
                  title: 'การเข้าสู่ระบบไม่สำเร็จ',
                  desc: message,
                })
              );
              return;
            }

            exchangeGoogleCodeForTokens({
              clientId: flow.clientId,
              clientSecret: flow.clientSecret,
              code: codeParam,
              codeVerifier: flow.codeVerifier,
              redirectUri: flow.redirectUri,
            })
              .then((tokens) => {
                if (tokens.refreshToken) {
                  writeOAuthVault({ refreshToken: tokens.refreshToken });
                }
                const hasRefreshToken = Boolean(
                  tokens.refreshToken || readOAuthVault().refreshToken
                );
                flow.resolve({
                  accessToken: tokens.accessToken,
                  expiresIn: tokens.expiresIn,
                  hasRefreshToken,
                });
                res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
                res.end(
                  buildStaticOAuthResultHtml({
                    ok: true,
                    title: 'เข้าสู่ระบบ Gmail สำเร็จแล้ว!',
                    desc: hasRefreshToken
                      ? 'เปิดใช้งานต่ออายุอัตโนมัติ (Refresh Token) เรียบร้อยแล้ว แท็บนี้จะปิดอัตโนมัติ'
                      : 'สามารถปิดแท็บเบราว์เซอร์นี้ แล้วกลับไปใช้งานโปรแกรม CarHub ได้ทันทีครับ',
                  })
                );
              })
              .catch((err) => {
                const msg = err instanceof Error ? err.message : 'แลก Token กับ Google ไม่สำเร็จ';
                flow.reject(new Error(msg));
                res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
                res.end(
                  buildStaticOAuthResultHtml({
                    ok: false,
                    title: 'การเข้าสู่ระบบไม่สำเร็จ',
                    desc: msg,
                  })
                );
              });
            return;
          }
        }

        const html = renderOAuthCallbackHtml();
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
        res.end(req.method === 'HEAD' ? undefined : html);
        return;
      }

      const normalizedRel = path.posix.normalize(pathname).replace(/^\/+/, '');
      const candidatePath = path.resolve(resolvedDistDir, normalizedRel || 'index.html');

      if (!candidatePath.startsWith(resolvedDistDir + path.sep) && candidatePath !== resolvedDistDir) {
        res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end('Forbidden');
        return;
      }

      if (pathname === '/carhub-local-config.json') {
        const cfg = loadLocalRuntimeConfig();
        const { googleClientSecret: _hiddenSecret, ...safeCfg } = cfg;
        void _hiddenSecret;
        res.writeHead(200, {
          'Content-Type': 'application/json; charset=utf-8',
          'Cache-Control': 'no-store',
        });
        res.end(req.method === 'HEAD' ? undefined : JSON.stringify(safeCfg));
        return;
      }

      let fileToServe = candidatePath;
      let existsAsFile = false;
      try {
        const stat = fs.statSync(fileToServe);
        if (stat.isDirectory()) {
          fileToServe = path.join(fileToServe, 'index.html');
          existsAsFile = fs.existsSync(fileToServe) && fs.statSync(fileToServe).isFile();
        } else if (stat.isFile()) {
          existsAsFile = true;
        }
      } catch {
        existsAsFile = false;
      }

      if (!existsAsFile && !path.extname(pathname) && fs.existsSync(indexHtmlPath)) {
        fileToServe = indexHtmlPath;
        existsAsFile = true;
      }

      if (!existsAsFile) {
        res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end('Not Found');
        return;
      }

      const ext = path.extname(fileToServe).toLowerCase();
      const contentType = MIME_TYPES[ext] || 'application/octet-stream';
      res.writeHead(200, { 'Content-Type': contentType });

      if (req.method === 'HEAD') {
        res.end();
        return;
      }

      const stream = fs.createReadStream(fileToServe);
      stream.on('error', () => {
        if (!res.headersSent) {
          res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
        }
        res.end('Internal Server Error');
      });
      stream.pipe(res);
    });

    const onError = (err) => {
      if (err && err.code === 'EADDRINUSE') {
        server.removeListener('error', onError);
        server.once('error', reject);
        server.listen(0, '127.0.0.1');
      } else {
        reject(err);
      }
    };

    server.once('error', onError);
    server.once('listening', () => {
      server.removeListener('error', onError);
      const addr = server.address();
      const port = typeof addr === 'object' && addr ? addr.port : STATIC_PORT;
      resolve({ server, port });
    });

    server.listen(STATIC_PORT, '127.0.0.1');
  });
}

function showMainWindow() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (mainWindow.isMinimized()) {
    mainWindow.restore();
  }
  mainWindow.show();
  mainWindow.focus();
}

function createWindow(appUrl) {
  const icoPath = getIconPath('ico');
  const pngPath = getIconPath('png');
  const iconPath = fs.existsSync(icoPath) ? icoPath : fs.existsSync(pngPath) ? pngPath : undefined;

  Menu.setApplicationMenu(null);

  mainWindow = new BrowserWindow({
    width: 1380,
    height: 890,
    minWidth: 420,
    minHeight: 620,
    title: 'CarHub',
    icon: iconPath,
    autoHideMenuBar: true,
    show: false,
    backgroundColor: '#060911',
    webPreferences: {
      preload: path.join(__dirname, 'preload.cjs'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });

  mainWindow.once('ready-to-show', () => {
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.show();
    }
  });

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    try {
      if (url === 'about:blank') {
        return { action: 'allow' };
      }
      const parsed = new URL(url);
      if (parsed.protocol === 'http:' || parsed.protocol === 'https:') {
        shell.openExternal(url).catch(() => undefined);
      }
    } catch {
      // Ignore malformed URLs
    }
    return { action: 'deny' };
  });

  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  mainWindow.loadURL(appUrl);
}

function createTray() {
  const pngPath = getIconPath('png');
  const icoPath = getIconPath('ico');
  const rawIconPath = fs.existsSync(pngPath) ? pngPath : icoPath;
  if (!fs.existsSync(rawIconPath)) return;

  let trayImage = nativeImage.createFromPath(rawIconPath);
  if (!trayImage.isEmpty()) {
    trayImage = trayImage.resize({ width: 16, height: 16 });
  }

  tray = new Tray(trayImage);
  tray.setToolTip('CarHub — Vehicle Telemetry & Maintenance');

  const contextMenu = Menu.buildFromTemplate([
    {
      label: 'เปิด CarHub',
      click: () => showMainWindow(),
    },
    {
      label: 'ซ่อนไปที่ Tray',
      click: () => {
        if (mainWindow && !mainWindow.isDestroyed()) {
          mainWindow.hide();
        }
      },
    },
    {
      label: 'เปิด Google Sheets (CarHub)',
      click: () => {
        shell.openExternal(getMasterSheetUrl()).catch(() => undefined);
      },
    },
    {
      label: 'Personal OS Apps',
      submenu: [
        {
          label: 'Money Expense',
          click: () => {
            launchPersonalOsApp('money_expense').catch(() => undefined);
          },
        },
        {
          label: 'HealthHub Crystal',
          click: () => {
            launchPersonalOsApp('health_hub').catch(() => undefined);
          },
        },
        {
          label: 'CondoPop',
          click: () => {
            launchPersonalOsApp('condo_pop').catch(() => undefined);
          },
        },
      ],
    },
    { type: 'separator' },
    {
      label: 'ปิดโปรแกรม (Exit)',
      click: () => {
        isQuitting = true;
        app.quit();
      },
    },
  ]);

  tray.setContextMenu(contextMenu);
  tray.on('double-click', () => showMainWindow());
}

if (gotSingleInstanceLock) {
  app.on('second-instance', () => {
    showMainWindow();
  });

  app.whenReady().then(async () => {
    const distDir = getAssetPath('dist');
    const { server: startedStatic, port } = await startStaticServer(distDir);
    staticServer = startedStatic;
    activeServerPort = port;

    ipcMain.handle('carhub:google-oauth', async (_event, payload) => {
      const clientId = payload && typeof payload.clientId === 'string' ? payload.clientId.trim() : '';
      const scopes = payload && typeof payload.scopes === 'string' ? payload.scopes.trim() : '';
      const loginHint = payload && typeof payload.loginHint === 'string' ? payload.loginHint.trim() : '';
      const explicitSecret =
        payload && typeof payload.clientSecret === 'string' ? payload.clientSecret.trim() : '';
      if (!clientId || !scopes) {
        throw new Error('กรุณาระบุ Google OAuth Client ID ก่อนเข้าสู่ระบบ');
      }
      if (explicitSecret) {
        writeOAuthVault({ clientSecret: explicitSecret });
      }
      const clientSecret = resolveDesktopClientSecret(explicitSecret);
      const state = crypto.randomBytes(24).toString('hex');
      const redirectUri = `http://127.0.0.1:${activeServerPort}/oauth2callback`;
      const authUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
      authUrl.searchParams.set('client_id', clientId);
      authUrl.searchParams.set('redirect_uri', redirectUri);
      authUrl.searchParams.set('scope', scopes);
      authUrl.searchParams.set('include_granted_scopes', 'true');
      authUrl.searchParams.set('state', state);
      if (loginHint) {
        authUrl.searchParams.set('login_hint', loginHint);
      }

      let flowEntryExtra = { mode: 'token' };
      if (clientSecret) {
        const { codeVerifier, codeChallenge } = generatePkcePair();
        authUrl.searchParams.set('response_type', 'code');
        authUrl.searchParams.set('access_type', 'offline');
        authUrl.searchParams.set('code_challenge', codeChallenge);
        authUrl.searchParams.set('code_challenge_method', 'S256');
        const hasRefreshToken = Boolean(readOAuthVault().refreshToken);
        if (!hasRefreshToken || !loginHint) {
          authUrl.searchParams.set('prompt', 'consent');
        }
        flowEntryExtra = {
          mode: 'code',
          clientId,
          clientSecret,
          codeVerifier,
          redirectUri,
        };
      } else {
        authUrl.searchParams.set('response_type', 'token');
        authUrl.searchParams.set('prompt', 'select_account');
      }

      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          pendingOAuthFlows.delete(state);
          reject(new Error('หมดเวลาการเข้าสู่ระบบ Gmail (180 วินาที) กรุณาลองใหม่'));
        }, 180000);
        pendingOAuthFlows.set(state, { resolve, reject, timer, ...flowEntryExtra });
        shell.openExternal(authUrl.toString()).catch((err) => {
          clearTimeout(timer);
          pendingOAuthFlows.delete(state);
          reject(err);
        });
      });
    });

    ipcMain.handle('carhub:google-oauth-refresh', async (_event, params) => {
      const clientId =
        (typeof params?.clientId === 'string' ? params.clientId.trim() : '') ||
        (typeof loadLocalRuntimeConfig().googleClientId === 'string'
          ? loadLocalRuntimeConfig().googleClientId.trim()
          : '');
      const vault = readOAuthVault();
      const clientSecret = resolveDesktopClientSecret();
      if (!clientId || !clientSecret || !vault.refreshToken) {
        return { ok: false, error: 'not_configured' };
      }
      const res = await refreshGoogleAccessToken({
        clientId,
        clientSecret,
        refreshToken: vault.refreshToken,
      });
      if (!res.ok) {
        if (res.error === 'invalid_grant') {
          clearOAuthRefreshToken();
        }
        return { ok: false, error: res.error };
      }
      if (res.refreshToken) {
        writeOAuthVault({ refreshToken: res.refreshToken });
      }
      return {
        ok: true,
        accessToken: res.accessToken,
        expiresIn: res.expiresIn,
        hasRefreshToken: true,
      };
    });

    ipcMain.handle('carhub:google-oauth-status', () => {
      return getDesktopOAuthStatusPayload();
    });

    ipcMain.handle('carhub:google-oauth-save-secret', (_event, secret) => {
      writeOAuthVault({ clientSecret: typeof secret === 'string' ? secret : '' });
      return getDesktopOAuthStatusPayload();
    });

    ipcMain.handle('carhub:google-oauth-clear', () => {
      clearOAuthRefreshToken();
      return true;
    });

    ipcMain.handle('carhub:google-oauth-redirect-uri', () => {
      return `http://127.0.0.1:${activeServerPort}/oauth2callback`;
    });

    ipcMain.handle('personalos:launch-app', (_event, appId) => {
      return launchPersonalOsApp(appId);
    });

    ipcMain.handle('personalos:apps-status', () => {
      return getPersonalOsAppsStatus();
    });

    createTray();
    createWindow(`http://127.0.0.1:${port}`);
  });

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin' || isQuitting) {
      app.quit();
    }
  });

  app.on('before-quit', () => {
    isQuitting = true;
    if (tray) {
      tray.destroy();
      tray = null;
    }
    if (staticServer) {
      try {
        staticServer.close();
      } catch {
        // Ignore close errors
      }
      staticServer = null;
    }
  });
}
