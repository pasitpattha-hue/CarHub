package com.carhub.app.data.remote

/**
 * Self-contained Google Apps Script Web App template for CarHub 2-Way Sync
 * (Android Mobile <-> Google Sheets YYYY_CarHub <-> Windows Desktop <-> Money Expense Hub).
 *
 * Works BOTH when pasted inside an existing Google Sheet (Extensions > Apps Script)
 * AND when deployed standalone at https://script.google.com (auto-creates /CarHub/2026_CarHub).
 */
object CarHubAppsScriptTemplate {
    fun getCode(): String = """
// === CarHub Unified 12-Tab Sync Hub (Mobile Android + Desktop PC + Money Expense Bridge) ===
// วิธีติดตั้ง (ครั้งเดียว ใช้ได้ทั้งมือถือและคอม):
// 1. เปิด https://script.google.com (หรือใน Google Sheet กด Extensions > Apps Script)
// 2. วางโค้ดนี้ทั้งหมด แล้วกด Deploy > New deployment > เลือกประเภท "Web app"
// 3. ตั้งค่า Execute as: "Me" และ Who has access: "Anyone"
// 4. คัดลอก Web App URL (https://script.google.com/macros/s/.../exec) มาวางใน CarHub (มือถือ & คอม)
// 5. เมื่อซิงค์ครั้งแรก ระบบจะแสดง Spreadsheet ID เพื่อนำไปวางเชื่อมในแอป Money Expense (Hub Center) ได้ทันที

var CARHUB_FOLDER_NAME = 'CarHub';
var TABS = [
  'VEHICLES',
  'FUEL_LOGS',
  'TRIP_LOGS',
  'OBD_TELEMETRY',
  'DTC_LOGS',
  'MAINTENANCE_SCHEDULES',
  'MAINTENANCE_LOGS',
  'PARKING_LOGS',
  'TOLLS_OTHER',
  'EMERGENCY_DOCS',
  'GEOFENCES',
  'ANALYTICS_HUB_OUTBOX'
];

function jsonResponse(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}

function getOrCreateFolder(name) {
  var folders = DriveApp.getFoldersByName(name);
  if (folders.hasNext()) return folders.next();
  return DriveApp.createFolder(name);
}

function resolveSpreadsheet(year, explicitSheetId) {
  if (explicitSheetId && explicitSheetId.length >= 15 && explicitSheetId.indexOf('YOUR_') !== 0) {
    try {
      return SpreadsheetApp.openById(explicitSheetId);
    } catch (e) {}
  }
  try {
    var active = SpreadsheetApp.getActiveSpreadsheet();
    if (active) return active;
  } catch (e2) {}

  var targetYear = year || new Date().getFullYear();
  var wbName = targetYear + '_CarHub';
  var folder = getOrCreateFolder(CARHUB_FOLDER_NAME);
  var files = folder.getFilesByName(wbName);
  if (files.hasNext()) {
    return SpreadsheetApp.openById(files.next().getId());
  }
  var ss = SpreadsheetApp.create(wbName);
  var file = DriveApp.getFileById(ss.getId());
  folder.addFile(file);
  try { DriveApp.getRootFolder().removeFile(file); } catch (e3) {}
  return ss;
}

function getOrCreateSheet(ss, name) {
  var sheet = ss.getSheetByName(name);
  if (!sheet) sheet = ss.insertSheet(name);
  return sheet;
}

function doGet(e) {
  try {
    var year = (e && e.parameter && e.parameter.year) ? Number(e.parameter.year) : new Date().getFullYear();
    var sheetId = (e && e.parameter && e.parameter.spreadsheetId) ? String(e.parameter.spreadsheetId) : '';
    var ss = resolveSpreadsheet(year, sheetId);
    var tz = ss.getSpreadsheetTimeZone() || 'Asia/Bangkok';
    var sheets = {};

    TABS.forEach(function (name) {
      var sheet = ss.getSheetByName(name);
      if (!sheet) {
        sheets[name] = [];
        return;
      }
      var lastRow = sheet.getLastRow();
      var lastCol = sheet.getLastColumn();
      if (lastRow === 0 || lastCol === 0) {
        sheets[name] = [];
        return;
      }
      sheets[name] = sheet.getRange(1, 1, lastRow, lastCol).getValues().map(function (row) {
        return row.map(function (cell) {
          if (cell instanceof Date) {
            var hms = Utilities.formatDate(cell, tz, 'HH:mm:ss');
            return hms === '00:00:00'
              ? Utilities.formatDate(cell, tz, 'yyyy-MM-dd')
              : cell.toISOString();
          }
          return cell === null || cell === undefined ? '' : String(cell);
        });
      });
    });

    return jsonResponse({
      ok: true,
      spreadsheetId: ss.getId(),
      spreadsheetUrl: ss.getUrl(),
      workbookName: ss.getName(),
      sheets: sheets,
      updatedAt: new Date().toISOString()
    });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err) });
  }
}

function doPost(e) {
  try {
    var payload = JSON.parse((e && e.postData && e.postData.contents) ? e.postData.contents : '{}');
    var year = payload.year || new Date().getFullYear();
    var ss = resolveSpreadsheet(year, payload.spreadsheetId || '');
    var sheets = payload.sheets || {};

    TABS.forEach(function (name) {
      var rows = sheets[name];
      if (!Array.isArray(rows)) return;
      var sheet = getOrCreateSheet(ss, name);
      sheet.clearContents();
      if (rows.length > 0 && Array.isArray(rows[0]) && rows[0].length > 0) {
        var colCount = rows[0].length;
        var normalized = rows.map(function (r) {
          var copy = r.slice(0, colCount);
          while (copy.length < colCount) copy.push('');
          return copy;
        });
        sheet.getRange(1, 1, normalized.length, colCount).setValues(normalized);
      }
    });

    return jsonResponse({
      ok: true,
      spreadsheetId: ss.getId(),
      spreadsheetUrl: ss.getUrl(),
      workbookName: ss.getName(),
      updatedAt: new Date().toISOString()
    });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err) });
  }
}
""".trimIndent()
}
