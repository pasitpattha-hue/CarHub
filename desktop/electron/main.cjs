const { app, BrowserWindow, Menu, Tray, ipcMain, nativeImage, shell } = require('electron');
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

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
            activeYear: typeof raw.activeYear === 'number' ? raw.activeYear : undefined,
          };
        }
      }
    } catch {
      // ignore malformed local config
    }
  }
  return { spreadsheetId: '', gasUrl: '' };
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
      try {
        const reqUrl = new URL(req.url || '/', 'http://127.0.0.1');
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
        res.writeHead(200, {
          'Content-Type': 'application/json; charset=utf-8',
          'Cache-Control': 'no-store',
        });
        res.end(req.method === 'HEAD' ? undefined : JSON.stringify(cfg));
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
      if (!clientId || !scopes) {
        throw new Error('กรุณาระบุ Google OAuth Client ID ก่อนเข้าสู่ระบบ');
      }
      const state = crypto.randomBytes(16).toString('hex');
      const redirectUri = `http://127.0.0.1:${activeServerPort}/oauth2callback`;
      const authUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
      authUrl.searchParams.set('client_id', clientId);
      authUrl.searchParams.set('redirect_uri', redirectUri);
      authUrl.searchParams.set('response_type', 'token');
      authUrl.searchParams.set('scope', scopes);
      authUrl.searchParams.set('include_granted_scopes', 'true');
      authUrl.searchParams.set('prompt', 'select_account');
      authUrl.searchParams.set('state', state);

      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          pendingOAuthFlows.delete(state);
          reject(new Error('หมดเวลาการเข้าสู่ระบบ Gmail (180 วินาที) กรุณาลองใหม่'));
        }, 180000);
        pendingOAuthFlows.set(state, { resolve, reject, timer });
        shell.openExternal(authUrl.toString()).catch((err) => {
          clearTimeout(timer);
          pendingOAuthFlows.delete(state);
          reject(err);
        });
      });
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
