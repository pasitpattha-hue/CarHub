# CarHub — Vehicle Telemetry, TCO & Maintenance Suite (v1.3.3)

**CarHub** is a dual-platform vehicle telemetry, fuel & EV efficiency, OBD-II diagnostics, trip/ODO reconciliation, maintenance forecasting, parking auto-saver, and Money Expense Hub integration suite built with **Android Native (Kotlin + Jetpack Compose + Room + Android Auto)** and **Desktop (React 19 + TypeScript + Vite 6 + Tailwind + Electron)**.

> **CarHub** คือระบบติดตามข้อมูลรถยนต์ครบวงจร ทั้งค่าน้ำมัน/ชาร์จไฟ EV, การปรับเทียบเลขไมล์ GPS กับหน้าปัด (ODO Reconciliation), วินิจฉัย OBD-II & DTC, พยากรณ์งบซ่อมบำรุงล่วงหน้า 30/90/365 วัน, บันทึกจุดจอดรถอัตโนมัติ และส่งรายการค่าใช้จ่ายเข้า **Money Expense Hub**

---

## 1. Repository Architecture / โครงสร้างโปรเจกต์

| Module | Path | Tech Stack |
|---|---|---|
| **Android App + Android Auto** | `app/` | Kotlin, Jetpack Compose Material 3, Room, WorkManager, `androidx.car.app` |
| **Windows Desktop App** | `desktop/` | React 19, TypeScript, Vite 6, Tailwind CSS v4, Recharts, Vitest, oxlint, Electron (Port `4185`) |
| **Google Sheets / Excel Schema** | `YYYY_CarHub` | 12-tab workbook (`2026_CarHub`, `2027_CarHub`, ...) |

---

## 2. 12-Tab `YYYY_CarHub` Workbook Schema

Both Android Google Drive Sync and Desktop Excel (`.xlsx` / `.xml` / Multi-Tab CSV) export the exact same 12-tab contract:

1. `VEHICLES` — Vehicle profile, powertrain (`gasoline | diesel | hybrid | ev | motorcycle`), tank/battery capacity, gauge total ticks, current confirmed ODO, calibration factor, PSI targets, Bluetooth/OBD bindings.
2. `FUEL_LOGS` — Full & partial fill-ups with `ticksBefore` / `ticksAfter` (`0.5` step), EV `energyKwh`, total cost, station.
3. `TRIP_LOGS` — `rawGpsKm`, `obdDistanceKm`, `adjustedOdoKm`, `scaleFactor`, checkpoint start/end ODO, trigger source (`bt_stereo | obd | manual | unlogged_gap`).
4. `OBD_TELEMETRY` — RPM, speed, coolant temp (`°C`), battery/alternator voltage (`V`), fuel level (`%`), engine load, fuel trims, MAF, supported PIDs.
5. `DTC_LOGS` — Active/pending/cleared diagnostic trouble codes with bilingual EN/TH descriptions.
6. `MAINTENANCE_SCHEDULES` — Active fluid, consumable, tire PSI, car wash, and renewal schedules (Insurance, PRB, Tax, TRO inspection, Driver's License).
7. `MAINTENANCE_LOGS` — Service history supporting **Split Parts + Labor** (`partsCost`, `laborCost`, `linkedPartsTxRefId`, `linkedLaborTxRefId`, `partsPreBought`) to avoid double-counting pre-bought parts in Money Expense.
8. `PARKING_LOGS` — Parking location, floor/zone/pillar, lat/lng, timer, fee, photo path / Drive URL.
9. `TOLLS_OTHER` — Easy Pass, M-Flow, parking fees, car wash, fines.
10. `EMERGENCY_DOCS` — 2-second offline cards for Insurance, PRB, Roadside Assistance, Vehicle Registration, and Driver's License.
11. `GEOFENCES` — Home / Work geofences (`suppressParkingAlert` suppresses parking notifications at known home/office spots).
12. `ANALYTICS_HUB_OUTBOX` — Standardized Money Expense Hub bridge containing `HUB_OUTBOX` (`HubLedgerEvent` with `sourceApp: 'car_hub'`) and `UPCOMING_OBLIGATIONS` (30–90 day forecasted obligations).

---

## 3. Core Formulas & Logic / สูตรคำนวณหลัก

### A. 0.5-Step Fuel Gauge Ticks & Calibration (`fuelConsumption.ts`)
- Each fuel log captures `ticksBefore` and `ticksAfter` snapped to `0.5` step granularity (`0..gaugeTotalTicks`).
- Estimated tank volume at a tick reading:
  $$\text{Liters} = \frac{\text{ticks}}{\text{gaugeTotalTicks}} \times \text{tankCapacityLiters} \times \text{calibrationFactor}$$
- Full-to-full chains aggregate partial fills until the next full fill-up for exact `km/L`, while partial fill-ups immediately estimate segment consumption using the tick drop and auto-compute a calibration ratio (`actualLiters / theoreticalTickDeltaLiters`).

### B. 100% Proportional ODO Reconciliation (`odoReconciliation.ts`)
- Whenever a confirmed odometer reading (`newConfirmedOdo`) is logged (e.g., at a fuel stop or manual checkpoint):
  $$\Delta\text{ODO} = \text{newConfirmedOdo} - \text{lastConfirmedOdo}, \quad \text{scaleFactor} = \frac{\Delta\text{ODO}}{\sum g_i}$$
  $$d_i = g_i \times \text{scaleFactor}$$
- Both `rawGpsKm` ($g_i$) and `adjustedOdoKm` ($d_i$) are preserved, with any 0.01 km rounding residual applied to the final trip so $\sum d_i \equiv \Delta\text{ODO}$ (100% exact).
- If $\sum g_i = 0$ and $\Delta\text{ODO} > 0$, an `unlogged_gap` bucket is emitted automatically so no distance is lost.
- **ODO Sanity Guard** alerts on decreasing ODO (`newOdo < lastOdo`), large jumps (`> 2,500 km`), unrealistic efficiency (`< 3` or `> 40 km/L`; `< 1.5` or `> 15 km/kWh` for EV), or GPS/ODO drift (`scaleFactor < 0.70` or `> 1.35`).

### C. Yearly Rollover (`2026_CarHub` → `2027_CarHub`)
- When a new calendar year begins (or manually via **Settings → Yearly Rollover**), CarHub presents a 1-click confirmation banner and creates `2027_CarHub`:
  - **Carried over**: Vehicles (updated to latest Live Estimated ODO), active Maintenance Schedules (`lastDoneOdo` / `lastDoneDate`), Geofences, Emergency Docs, and any active DTCs.
  - **Started fresh**: `FUEL_LOGS`, `TRIP_LOGS`, `OBD_TELEMETRY`, `MAINTENANCE_LOGS`, `PARKING_LOGS`, and `TOLLS_OTHER`.
  - Past years remain accessible anytime via the **Year Switcher** in the header.

---

## 4. Android Auto, OBD-II & Dual-Bluetooth Setup

### Android Auto — "Unknown sources" Note (สำคัญสำหรับแอปนอก Play Store)
Because CarHub is sideloaded via APK (not installed from Google Play Store), Android Auto hides third-party `CarAppService` apps until Developer Mode allows unknown sources:
1. Open **Android Auto** settings on your phone → scroll to **Version** and tap it **10 times** to enable **Developer settings**.
2. Tap the top-right `⋮` menu → **Developer settings**.
3. Enable **Unknown sources** (`ไม่รู้จักแหล่งที่มา`).
4. Connect to your car head unit; **CarHub** will appear in the Android Auto launcher with Live Trip/ODO, 1-Tap Save Parking & Navigate to Car, Maintenance/PSI alerts, Quick Fuel/Wash marker, and OBD Live Health.

> **Real Car Head Unit Note (Play Store Ownership Check):** Modern Android Auto (`PlayGearheadService`) hides plain sideloaded `CarAppService` APKs on real car screens even with *Unknown sources* enabled (whereas the Desktop Head Unit simulator shows them). To show CarHub on a real car head unit / Xlink, either install via **Google Play Console → Internal Testing**, or run `Install-AndroidAuto-APK.bat` (builds debug APK and installs with `adb install -r -i "com.android.vending"`).

### In-Car Android Head Unit (`2000×1200` Cockpit & 50/50 Split-Screen)
- Automatically switches to a **2-Pane Landscape Cockpit** with a Vertical Navigation Rail (`56dp+` touch targets), live Speedometer/Trip Timer cluster, **In-App Touch Numpad** (no fullscreen landscape soft keyboard blocking the road), right-edge `28dp` safe margin for floating `360°`/PIP buttons, and **ACC Power-Cut Trip Checkpointing** (`BOOT_COMPLETED`, `ACTION_SHUTDOWN`, and periodic GPS trip persistence).
- Supports 50/50 split-screen alongside Google Maps (`~1000×1200` px) as well as regular smartphones (`Settings → โหมดจอแอนดรอยด์ในรถ`).

### OBD-II Pairing & Dual-Bluetooth / GPS
- **Supported OBD-II Transports**: Bluetooth Classic SPP (`00001101-0000-1000-8000-00805F9B34FB`), BLE GATT, Wi-Fi TCP (`192.168.0.10:35000`), and built-in **Mock Simulator**.
- **PID Bitmask Scan (`0100–01A0`)**: Decodes `010C` RPM, `010D` Speed, `0105` Coolant Temp, `012F` Fuel Level %, `0142` Voltage, `01A6` ODO, `0104` Load, `0106/0107` Fuel Trim, `0110` MAF.
- **Health Thresholds**: Battery `< 12.1V` (ignition off), Alternator `< 13.4V` or `> 14.8V` (engine running), Coolant `>= 105°C` warning / `>= 112°C` critical.
- **Dual-Bluetooth & Parking Auto-Saver**: Pairs Car Stereo Bluetooth (`ACL_CONNECTED` / `ACL_DISCONNECTED`) alongside OBD-II; when disconnected outside a Home/Work Geofence, automatically saves GPS + parking spot and prompts for Floor/Zone/Pillar, photo, timer, and 1-tap Google Maps walking navigation.

---

## 5. Fuelio CSV Migration (`vehicle-1-sync.csv`)

Use **นำเข้า Fuelio CSV** in Desktop or Settings in Android to import `vehicle-1-sync.csv`:
- Parses all **7 Fuelio sections** (`## Vehicle`, `## Log`, `## CostCategories`, `## Costs`, `## Reminders`, `## FavStations`, `## Tires`).
- Deduplicates repeated cost entries, merges `cost=0 / odo=0` rows into `MAINTENANCE_SCHEDULES`, strips `2011-01-01` placeholder dates, splits historical years into Archive vs Active Year, updates schedule `lastDoneOdo` / `lastDoneDate`, and opens an **Anomaly Review Table** for any ODO jump or efficiency warning before committing.

---

## 6. Privacy & Local Configuration (PUBLIC REPO RULES)

- **Zero PII in Git**: All code, seed data, and tests use **100% dummy vehicles, plates, and logs**.
- **Strictly Gitignored**: `desktop/carhub-local.json`, `carhub-local.json`, `.env`, `*.csv`, `*.apk`, `*.jks`, `*.keystore`, `desktop/dist/`, `desktop/release/`.
- To configure your private Google Spreadsheet ID locally for the Desktop Electron app without committing it to Git, place it in gitignored `desktop/carhub-local.json`:
  ```json
  {
    "spreadsheetId": "YOUR_PRIVATE_SPREADSHEET_ID",
    "gasUrl": "https://script.google.com/macros/s/YOUR_DEPLOYMENT_ID/exec"
  }
  ```
  Electron serves this locally via `GET /carhub-local-config.json` (`Cache-Control: no-store`) on `127.0.0.1:4185`.

---

## 7. Build & Verification Commands

### Desktop (`d:\Develop\CarHub\desktop`)
```bash
npm install
npm run typecheck
npm run lint
npm test
npm run desktop:build
```
- Packaged Windows binary: `desktop/release/win-unpacked/CarHub.exe`
- Desktop shortcut helper: `desktop/Create-Desktop-Shortcut.bat`

### Android (`d:\Develop\CarHub`)
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

---

## 8. OTA Release & Keystore Secret Setup (GitHub Releases)

CarHub includes an automated OTA workflow ([`.github/workflows/release-ota.yml`](.github/workflows/release-ota.yml)) that builds, tests, signs, and attaches `CarHub-vX.Y.Z-android.apk` to a GitHub Release whenever a `v*` tag is pushed (or via `workflow_dispatch`).

1. **Create or use a persistent upload keystore (`my-upload-key.jks`)** so every OTA APK keeps the exact same signing certificate and updates in-place without `INSTALL_FAILED_UPDATE_INCOMPATIBLE`:
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("my-upload-key.jks"))
   ```
2. **Add GitHub Repository Secrets** (`Settings → Secrets and variables → Actions`):
   - `SIGNING_KEYSTORE_BASE64`: base64 output of `my-upload-key.jks`
   - `STORE_PASSWORD`: keystore password
   - `KEY_ALIAS`: key alias (e.g. `upload`)
   - `KEY_PASSWORD`: key password
   - `DEBUG_KEYSTORE_BASE64` *(optional)*: deterministic `debug.keystore` fallback if not using `my-upload-key.jks`
   - `GEMINI_API_KEY` *(optional)*: baked into `BuildConfig.GEMINI_API_KEY` at release build time
3. **Trigger an OTA Release**:
   ```bash
   git tag v1.0.1
   git push origin v1.0.1
   ```
4. **Install OTA on Devices**:
   - **Android Head Unit (`ALPHA FINNIX`)**: **Settings → อัปเดตแอป OTA → เช็กอัปเดตล่าสุด → ดาวน์โหลด → ติดตั้งทับปกติ**
   - **Phone + Android Auto / Xlink**: Download the APK via **Settings → อัปเดตแอป OTA**, then tap **เปิดด้วย UnknownAuto / KingInstaller (คงสิทธิ์ Android Auto)** to keep `com.android.vending` Play Store attribution.

---

## 9. Google Sign-In (Gmail OAuth) & Drive Auto-Restore Setup (Personal / Testing Mode)

CarHub supports **Sign in with Gmail (Google OAuth 2.0)** on both Android and Desktop so fresh installs automatically restore `carhub-config.json` from Google Drive (`appDataFolder`), locate or create `YYYY_CarHub`, and sync all 12 tabs directly via **Google Sheets API v4** (keeping Apps Script URL as an optional fallback).

1. Open Google Cloud Console and create/select a project.
2. Enable **Google Drive API** and **Google Sheets API** under **APIs & Services → Library**.
3. Configure **Google Auth Platform / OAuth consent screen**:
   - Audience: **External**, Publishing status: **Testing** (free for personal use — no Google verification required).
   - Add your Gmail address under **Test users**.
   - Scopes: `drive.appdata`, `drive.file`, `drive.readonly`, `spreadsheets`, `userinfo.email`, `userinfo.profile`.
4. **Android OAuth Client (`com.carhub.app`):**
   - Go to **Clients → Create Client → Android**.
   - Package name: `com.carhub.app`
   - SHA-1 certificate fingerprint: use the SHA-1 from your release keystore (`keytool -list -v -keystore my-upload-key.jks` or `apksigner verify --print-certs ...`). No Client ID or Secret needs to be embedded in the APK.
5. **Desktop OAuth Client (`CarHub.exe`):**
   - Go to **Clients → Create Client → Web application**.
   - Authorized JavaScript origins: `http://127.0.0.1:4185`
   - Authorized redirect URIs: `http://127.0.0.1:4185/oauth2callback`
   - Paste the generated **Client ID** into **Settings → เข้าสู่ระบบด้วย Gmail** in `CarHub.exe` (or store it privately in gitignored `desktop/carhub-local.json` under `"googleClientId"`).
