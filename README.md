# CarHub — Smart In-Car Cockpit, Telemetry & Maintenance Suite (v1.5.0)

![Release](https://img.shields.io/badge/Version-v1.5.0-10B981?style=flat-square)
![Architecture](https://img.shields.io/badge/Architecture-Local--First%20%E2%80%A2%20Zero%20Server-0EA5E9?style=flat-square)
![Android](https://img.shields.io/badge/Android-10--15%20%2B%20Head%20Unit%20%2B%20Android%20Auto-3DDC84?style=flat-square)
![Desktop](https://img.shields.io/badge/Desktop-Windows%20Electron%20%2B%20React%2019-6366F1?style=flat-square)
![Privacy](https://img.shields.io/badge/Privacy-100%25%20User--Owned%20Data-F59E0B?style=flat-square)

**CarHub** คือผู้ช่วยดูแลรถยนต์และค่าใช้จ่ายยานพาหนะแบบครบวงจรที่ออกแบบมาให้ **ใช้งานบนหน้าจอแอนดรอยด์ติดรถ (Head Unit) มือถือ Android Auto และคอมพิวเตอร์ Windows Desktop ได้จริง** ตั้งแต่วินาทีที่สตาร์ทรถจนถึงสรุปค่าใช้จ่ายปลายปี — **ไม่ต้องพึ่งเซิร์ฟเวอร์กลาง ข้อมูลทุกอย่างอยู่บนเครื่องของคุณ 100%**

> **CarHub** unifies real-time in-car GPS trip tracking, OBD-II diagnostics, 0.5-step fuel/EV efficiency calibration, 100% exact odometer reconciliation, X-Ray maintenance forecasting, AI policy/receipt scanning, and 2-way **Google Drive (`YYYY_CarHub`)** sync across Android phones, aftermarket Android Head Units, Android Auto, and Windows Desktop — with **$0 backend server cost** and **unlimited user scalability**.

---

## 📸 ภาพตัวอย่างหน้าจอจริง (Screenshots)

### 🚘 หน้าจอแอนดรอยด์ติดรถ (Android Head Unit 2-Pane Cockpit)
แบ่งโซนสำหรับรถพวงมาลัยขวา/ซ้ายโดยเฉพาะ: **มุมซ้ายบน**แสดงความเร็วสด + ODO + อุณหภูมิหม้อน้ำ + แบต/ไดชาร์จ + ลมยาง PSI, **มุมซ้ายล่าง**ควบคุมเพลง & สลับแอป `YT Music / YouTube / Spotify` แยกอิสระ, **ฝั่งขวาเต็มจอ**แสดงแผนที่ Heading-Up ที่หมุนตามทิศทางรถพร้อมลูกศรชี้ขึ้นตลอดเวลา

![CarHub Android Head Unit Cockpit](docs/screenshots/android-headunit-cockpit.jpg)

### 💻 Windows Desktop — ภาพรวม TCO, X-Ray สุขภาพชิ้นส่วน & OBD-II AI
| ภาพรวม & TCO (Overview Dashboard) | ซ่อมบำรุง & X-Ray ชิ้นส่วน (Maintenance) | OBD-II Telemetry & DTC AI |
|---|---|---|
| ![Desktop Overview](docs/screenshots/desktop-overview.png) | ![Desktop Maintenance](docs/screenshots/desktop-maintenance.png) | ![Desktop OBD-II](docs/screenshots/desktop-obd.png) |

---

## ✨ ทำไมผู้ขับขี่ถึงเลือกใช้ CarHub? (What It Does)

- **🧭 Smart In-Car Cockpit & Auto-GPS (เปิดจอปุ๊บ จับทริปปั๊บ)**
  - เปิดแอปหรือเชื่อม **Bluetooth เครื่องเสียงรถ** / Android Auto ระบบจะเริ่มจับระยะทาง GPS ทันทีด้วยสิทธิ์ *"ขณะใช้แอป (While using the app)"*
  - แผนที่แบบ **Heading-Up** หมุนพื้นหลังตามหัวรถ พร้อมลูกศรชี้ขึ้นด้านบนเสมอ และปุ่ม **จอดรถ / เติมน้ำมัน** ขนาดใหญ่ (`56dp+`) พร้อม **Touch Numpad ในแอป** กดง่ายไม่ง้อคีย์บอร์ดบังจอ
- **⛽ 0.5-Step Fuel & EV Efficiency + 100% ODO Reconciliation**
  - คำนวณอัตราสิ้นเปลืองแม่นยำทั้งรถน้ำมัน ไฮบริด (`km/L`) และรถยนต์ไฟฟ้า EV (`km/kWh`) รองรับทั้งเติมเต็มถังและเติมบางส่วนด้วยสเกลเกจละเอียด `0.5` ช่อง
  - ปรับเทียบระยะทาง GPS ของทุกทริปย้อนหลังให้ผลรวมตรงกับ **เลขไมล์หน้าปัดรถจริง 100%** พร้อมแจ้งเตือนเมื่อเลขไมล์ผิดปกติ
- **🔧 X-Ray Maintenance + 4 หมวดซ่อมบำรุง + สแกนบิล/กรมธรรม์ด้วย AI**
  - แบ่ง 4 หมวดชัดเจน: *บำรุงรักษาตามระยะ (PM)*, *เปลี่ยนอะไหล่/ซ่อมตามอาการ*, *ดูแล/ล้างรถ*, และ *ตรอ./พ.ร.บ./ประกัน*
  - แจ้งเตือนแบบ **Whichever-Comes-First** (ระยะทาง ODO หรือระยะเวลา ถึงก่อนเตือนก่อน) พร้อมใช้ **Gemini AI** สแกนรูปใบเสร็จอู่และไฟล์ PDF/รูปภาพ **กรมธรรม์ประกันภัย** เพื่อตอบคำถามและแนะนำขั้นตอนเคลมฉุกเฉินทันที
- **🔌 Real OBD-II Diagnostics & Dual-Bluetooth Smart Parking**
  - เชื่อมต่อตัวอ่าน **OBD-II** ได้ทั้ง **Bluetooth SPP**, **BLE GATT**, **Wi-Fi TCP (`192.168.0.10:35000`)** หรือ **Mock Simulator**
  - เตือนความร้อนหม้อน้ำ (`>= 105°C` เตือน / `>= 112°C` วิกฤต), แบตเตอรี่ต่ำ (`< 12.1V`), ไดชาร์จผิดปกติ และอ่านรหัสไฟเครื่องยนต์ DTC 2 ภาษา (EN/TH)
  - ดับเครื่องจอดรถปุ๊บ ระบบบันทึกพิกัด GPS พร้อมให้เลือกชั้น/เสา/ถ่ายรูปเสาจอด/ตั้งเวลา และนำทางเดินกลับหารถใน 1 แตะ (ยกเว้นเมื่อจอดในเขตบ้าน/ที่ทำงานที่ตั้ง Geofence ไว้)
- **🔄 ซิงค์ข้ามหลายอุปกรณ์ (จอรถ ↔ มือถือ ↔ คอม) แบบ Last-Write-Wins**
  - แก้ข้อมูลบนเครื่องไหนล่าสุด ยึดข้อมูลเครื่องนั้นข้ามทุกอุปกรณ์อัตโนมัติ พร้อมระบบ **ตัดทริปขับขี่ซ้อนและรวมจุดจอดซ้ำอัตโนมัติ** เมื่อพกมือถือขึ้นรถที่มีจอแอนดรอยด์
  - เชื่อม **Money Expense Hub** ส่งรายการค่าใช้จ่ายแยกค่าแรง/ค่าอะไหล่ (กันนับซ้ำกรณีซื้ออะไหล่ล่วงหน้า) เข้า `ANALYTICS_HUB_OUTBOX` อัตโนมัติ
- **⛓️🚨 ล็อกหลักฐาน Hash-Chain & แจ้งขนส่ง 1584 + OpenStreetMap (`v1.4.0`)**
  - แตะ **`🚨 ล็อก 1584`** บนหน้าจอรถ ระบบจะดึงคลิปจากโฟลเดอร์ **360° DVR / กล้องหน้ารถ** ตัดช่วงเหตุการณ์ `20 วินาที` แคปภาพนิ่ง คำนวณ **SHA-256 Hash-Chain + Android Keystore ECDSA Signature** กันปลอมแปลง แล้วซิงค์เข้ามือถือผ่าน **Wi-Fi Direct LAN (`:4186`)** หรือ **Google Drive ส่วนตัว** ให้ **Gemini AI** อ่านทะเบียน/ข้อหา และกดส่ง **LINE `@1584DLT`** หรือ **อีเมล `1584`** ได้จากมือถือทันที
  - บันทึกเส้นทาง **`.GPX` (ตัดเขตบ้าน/ที่ทำงาน 200 ม. อัตโนมัติ)** และปุ่มปักหมุด **ที่จอดรถจริง (`underground` / `multi-storey` / ค่าจอด)** ช่วยปรับปรุงแผนที่ **OpenStreetMap** ได้ใน 1 แตะ
- **🗺️ นำทาง OSRM ในแอป + สถานที่ไปบ่อย + เพิ่มสถานที่ขึ้น OpenStreetMap (`v1.5.0`)**
  - วาดเส้นทาง บอกเลี้ยวภาษาไทย ระยะทาง/เวลาถึง (ETA) และคำนวณใหม่เมื่อออกนอกเส้นทางด้วย **OSRM** ในแอปเอง (ทั้งจอรถ มือถือ และ Android Auto — ไม่ต้องสลับไปแอปอื่น) พร้อมตรวจจับสถานที่ที่ไปซ้ำอัตโนมัติ แตะค้างบนแผนที่เพื่อปักหมุดตั้งชื่อ/ประเภท/รายละเอียด และเปิด **OSM iD editor** พร้อมคัดลอกแท็กให้เมื่อจุดนั้นยังไม่มีชื่อบนแผนที่

---

## 🏗️ สถาปัตยกรรม Local-First รองรับผู้ใช้ไม่จำกัด (Zero Backend Server)

CarHub ถูกออกแบบให้ **ทำงานแบบ Local-First 100%** จึงสามารถรองรับผู้ใช้งานพร้อมกันกี่หมื่นหรือกี่แสนคนก็ได้โดย **ไม่มีคอขวดที่เซิร์ฟเวอร์กลาง และไม่มีค่าโฮสต์รายเดือน**:

```mermaid
flowchart LR
    subgraph UserDevices["📱💻 อุปกรณ์ของผู้ใช้แต่ละคน (Local-First 100%)"]
        HU["Android Head Unit / มือถือ\n(Room SQLite + Indexed Queries\n+ 32 MB Map Tile Disk Cache)"]
        PC["Windows Desktop (Electron)\n(Auto-Compacted Local Storage\n+ Export Excel .xlsx/.csv)"]
    end

    subgraph UserOwnedCloud["☁️ คลาวด์ส่วนตัวของผู้ใช้เอง (ไม่ผ่านเซิร์ฟเวอร์กลาง)"]
        GD["Google Drive & Sheets ส่วนตัว\n(YYYY_CarHub 12 Tabs + carhub-config.json)"]
        AI["Gemini API ส่วนตัวของผู้ใช้\n(BYOK — Key เก็บใน Drive appData ส่วนตัว)"]
    end

    CDN["GitHub Releases OTA CDN\n(+ Zero-Rate-Limit Redirect Fallback)"]

    HU <-->|"Direct Google Sheets API v4\n(OAuth 2.0 ส่วนตัว)"| GD
    PC <-->|"Direct Google Sheets API v4\n(OAuth 2.0 ส่วนตัว)"| GD
    HU -.->|"ส่งคำขอ AI โดยตรง"| AI
    PC -.->|"ส่งคำขอ AI โดยตรง"| AI
    CDN -.->|"OTA Update APK"| HU
    CDN -.->|"OTA Release Check"| PC
```

- **Zero Central Server / $0 Infrastructure:** ข้อมูลรถ, พิกัด GPS, รูปจอดรถ และประวัติการเงินทั้งหมดถูกประมวลผลและจัดเก็บในเครื่องของผู้ใช้เอง (Room Database พร้อม SQLite Indexes ระดับตารางบน Android และ Quota-Safe Compaction บน Desktop)
- **Private BYO-Cloud & BYO-Key:** เมื่อผู้ใช้ต้องการซิงค์ข้ามอุปกรณ์หรือให้ AI ช่วยวิเคราะห์ ระบบจะเชื่อมตรงไปยัง **Google Drive / Sheets ของบัญชี Gmail ผู้ใช้เอง** (พร้อมสำรอง `carhub-config.json` และ Gemini API Key ข้ามเครื่องใน `appDataFolder` ที่แอปอื่นมองไม่เห็น)
- **Shared-Network Resilience:** ระบบแผนที่ OSM/Carto บน Android ใช้ Disk Cache ขนาด `32 MB` + Memory LRU Cache ลดการยิง Tile ซ้ำซ้อน และระบบ OTA บน Android มีตัวดึงเวอร์ชันผ่าน HTTP Redirect `/releases/latest` อัตโนมัติหากเครือข่ายรวมถูกจำกัดโควต้า GitHub API

---

## 🚀 เริ่มต้นใช้งานใน 3 ขั้นตอน (Quick Start)

1. **ติดตั้งแอป:**
   - **Android / จอรถ Android 10–15:** ดาวน์โหลดไฟล์ `.apk` ล่าสุดจากหน้า [GitHub Releases](https://github.com/pasitpattha-hue/CarHub/releases/latest)
     - *สำหรับจอแอนดรอยด์ติดรถ:* เปิดไฟล์ APK ติดตั้งทับได้ทันที (และอัปเดตเวอร์ชันถัดไปจาก **ตั้งค่า → อัปเดตแอป OTA** ในแอป)
     - *สำหรับมือถือใช้คู่ Android Auto:* ติดตั้งผ่าน `UnknownAuto` / `KingInstaller` (+ Shizuku) หรือรัน [`Install-AndroidAuto-APK.bat`](Install-AndroidAuto-APK.bat) เพื่อคงสิทธิ์ `com.android.vending`
   - **Windows Desktop:** เปิดโปรแกรม `CarHub.exe` หรือรันในโหมดพัฒนา `cd desktop && npm install && npm run dev`
2. **เพิ่มรถของคุณ:** ตั้งชื่อรถ, เลขไมล์ ODO เริ่มต้น, ขนาดถัง/แบตเตอรี่, จำนวนขีดหน้าปัด และเลือก Bluetooth เครื่องเสียงรถ (เพื่อให้เริ่มจับทริปเฉพาะเมื่อขึ้นรถคันนี้)
3. **เปิดซิงค์ข้ามเครื่อง (ไม่บังคับ):** เข้าสู่ระบบด้วย Gmail เพียงครั้งเดียวทั้งบนมือถือ จอรถ และ Desktop เพื่อสร้างและซิงค์ไฟล์ **`YYYY_CarHub`** ใน Google Drive ของคุณโดยอัตโนมัติ

---

## 📊 โครงสร้างข้อมูล 12 แท็บ (`YYYY_CarHub` Workbook Schema)

ทั้ง Android Google Drive Sync และ Desktop Excel (`.xlsx` / `.xml` / Multi-Tab CSV) ใช้มาตรฐาน 12 แท็บเดียวกัน:

| # | Tab Name | หน้าที่หลัก |
|---|---|---|
| 1 | `VEHICLES` | โปรไฟล์รถ, ระบบเชื้อเพลิง (`gasoline \| diesel \| hybrid \| ev \| motorcycle`), ความจุถัง/kWh, ขีดหน้าปัด, Ratio, เป้า PSI, Bluetooth/OBD |
| 2 | `FUEL_LOGS` | ประวัติเติมน้ำมัน/ชาร์จ EV (`ticksBefore`/`ticksAfter` 0.5 step, `energyKwh`, ปั๊ม/สถานี, ค่าใช้จ่าย) |
| 3 | `TRIP_LOGS` | ระยะ GPS สด (`rawGpsKm`), OBD, ระยะปรับเทียบ (`adjustedOdoKm`), `scaleFactor`, ODO Start/End, แหล่งเริ่มทริป |
| 4 | `OBD_TELEMETRY` | รอบเครื่อง RPM, ความเร็ว, หม้อน้ำ (°C), แบต (V), ระดับเชื้อเพลิง %, โหลดเครื่อง, Fuel Trims, MAF, PID Bitmask |
| 5 | `DTC_LOGS` | โค้ดไฟเครื่องยนต์ (Confirmed/Pending/Cleared) พร้อมคำอธิบาย EN/TH |
| 6 | `MAINTENANCE_SCHEDULES` | ตารางแจ้งเตือนแบบ Whichever-Comes-First (PM, อะไหล่, ล้างรถ, ตรอ./พ.ร.บ./ประกัน, เป้าลมยาง PSI) |
| 7 | `MAINTENANCE_LOGS` | ประวัติซ่อมบำรุง รองรับแยก **ค่าอะไหล่ (`partsCost`) + ค่าแรง (`laborCost`)** และ `partsPreBought` |
| 8 | `PARKING_LOGS` | พิกัดจุดจอด GPS, ชั้น/โซน/เสา, เวลาแจ้งเตือน, รูปถ่าย, trigger source และ LWW `updatedAt` |
| 9 | `TOLLS_OTHER` | ค่าทางด่วน M-Pass / Easy Pass / M-Flow, ค่าจอดรถ, ค่าล้างรถ (รองรับดักจับ Notification อัตโนมัติ) |
| 10 | `EMERGENCY_DOCS` | บัตรฉุกเฉิน 2 วินาทีแบบออฟไลน์ (กรมธรรม์ประกัน, พ.ร.บ., สายด่วนรถยก, ทะเบียนรถ, ใบขับขี่) |
| 11 | `GEOFENCES` | พิกัดเขตบ้าน / ที่ทำงาน สำหรับงดเตือนจอดรถและ Trigger สรุปเลขไมล์ ODO เมื่อขับถึงบ้าน |
| 12 | `ANALYTICS_HUB_OUTBOX` | สะพานเชื่อม **Money Expense Hub** (`HUB_OUTBOX` สำหรับรายการจริง) |

---

## 🧮 สูตรคำนวณหลัก (Core Formulas)

- **0.5-Step Fuel Gauge & Calibration:**
  $$\text{Liters} = \frac{\text{ticks}}{\text{gaugeTotalTicks}} \times \text{tankCapacityLiters} \times \text{calibrationFactor}$$
- **100% Proportional ODO Reconciliation:**
  $$\Delta\text{ODO} = \text{newConfirmedOdo} - \text{lastConfirmedOdo}, \quad \text{scaleFactor} = \frac{\Delta\text{ODO}}{\sum g_i}, \quad d_i = g_i \times \text{scaleFactor}$$
  (ปัดเศษ 0.01 กม. ท้ายทริปให้ $\sum d_i \equiv \Delta\text{ODO}$ แม่นยำ 100% และสร้าง `unlogged_gap` อัตโนมัติหากขับโดยไม่ได้เปิด GPS)
- **Yearly Rollover (`2026_CarHub` → `2027_CarHub`):** ยกยอดรถ (พร้อม ODO ล่าสุด), ตารางซ่อมบำรุงที่ยังใช้งาน, Geofences, บัตรฉุกเฉิน และ DTC ที่ยังไม่ลบ ไปปีใหม่โดยเก็บปีเก่าเป็น Archive ให้สลับดูย้อนหลังได้ตลอด

---

## ⚙️ คู่มือตั้งค่าขั้นสูง (Android Auto, OTA & Google OAuth)

<details>
<summary><strong>1. การตั้งค่า Android Auto ("Unknown sources")</strong></summary>

1. เปิดตั้งค่า **Android Auto** บนมือถือ → เลื่อนลงล่างสุด แตะ **Version** 10 ครั้งเพื่อเปิด **Developer settings**
2. แตะเมนู `⋮` มุมขวาบน → **Developer settings** → เปิด **Unknown sources (`ไม่รู้จักแหล่งที่มา`)**
3. บนจอรถบางรุ่นที่ตรวจสอบสิทธิ์ Play Store (`com.android.vending`) แนะนำติดตั้ง APK ผ่าน `UnknownAuto` / `KingInstaller` (+ Shizuku) หรือใช้ [`Install-AndroidAuto-APK.bat`](Install-AndroidAuto-APK.bat)

</details>

<details>
<summary><strong>2. คู่มือ OBD-II & Dual-Bluetooth</strong></summary>

- **Transports ที่รองรับ:** Bluetooth Classic SPP (`00001101-0000-1000-8000-00805F9B34FB`), BLE GATT, Wi-Fi TCP (`192.168.0.10:35000`), และ Mock Simulator
- **Health Alerts:** แบตเตอรี่ `< 12.1V` (ดับเครื่อง), ไดชาร์จ `< 13.4V` หรือ `> 14.8V` (ติดเครื่อง), หม้อน้ำ `>= 105°C` เตือน / `>= 112°C` วิกฤต

</details>

<details>
<summary><strong>3. คู่มือ Fuelio CSV Migration (<code>vehicle-1-sync.csv</code>)</strong></summary>

ใช้เมนู **นำเข้า Fuelio CSV** เพื่อแปลงไฟล์ทั้ง 7 ส่วน (`Vehicle`, `Log`, `CostCategories`, `Costs`, `Reminders`, `FavStations`, `Tires`) แยกปี Archive อัตโนมัติ, ตัดรายการซ้ำ, และเปิดตารางตรวจสอบความผิดปกติก่อนบันทึกจริง

</details>

<details>
<summary><strong>4. การสร้าง Google OAuth Client สำหรับใช้งานส่วนตัว (ฟรี ไม่ต้อง Verify แอป)</strong></summary>

1. เปิด [Google Cloud Console](https://console.cloud.google.com/) → สร้างโปรเจกต์ใหม่ → เปิด **Google Drive API** และ **Google Sheets API**
2. ตั้งค่า **OAuth consent screen** เป็น **External / Testing** แล้วเพิ่มอีเมลของคุณลงใน **Test users** (Scopes: `drive.appdata`, `drive.file`, `drive.readonly`, `spreadsheets`, `userinfo.email`, `userinfo.profile`)
3. สร้าง **Android OAuth Client (`com.carhub.app`)** โดยใส่ SHA-1 ของ Keystore ที่ใช้เซ็น APK
4. สร้าง **Web Application OAuth Client** สำหรับ Desktop โดยใส่ Authorized Redirect URI: `http://127.0.0.1:4185/oauth2callback` แล้วนำ Client ID ไปวางใน **ตั้งค่า → เข้าสู่ระบบด้วย Gmail** ของแอป Desktop

</details>

<details>
<summary><strong>5. กติกาความเป็นส่วนตัว (Zero-PII Public Repository) & การ Build สำหรับนักพัฒนา</strong></summary>

- **Zero PII in Git:** ข้อมูลจำลอง, รูปภาพ และ Unit Tests ทั้งหมดใน Repo ใช้รถตัวอย่าง 100% (`desktop/carhub-local.json`, `.env`, `*.jks`, `*.apk`, `*.csv` ถูก `.gitignore` ป้องกันไว้อย่างเข้มงวด)
- **Desktop (`./desktop`):**
  ```bash
  cd desktop
  npm install
  npm run typecheck && npm run lint && npm test && npm run build
  ```
- **Android (`./`):**
  ```powershell
  .\gradlew.bat clean testDebugUnitTest assembleDebug
  ```
- **GitHub Releases OTA CI:** Workflow [`.github/workflows/release-ota.yml`](.github/workflows/release-ota.yml) สร้างและเซ็น APK อัตโนมัติเมื่อ push tag `v*` โดยใช้ GitHub Secrets (`SIGNING_KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`)

</details>
