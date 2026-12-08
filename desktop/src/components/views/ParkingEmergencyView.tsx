import { ExternalLink, MapPin, Phone, ShieldCheck, Timer, UserCheck } from 'lucide-react';
import type { EmergencyDoc, Geofence, ParkingLog, Vehicle } from '../../types/carhub';
import { formatThb } from '../../utils/formatters';

interface ParkingEmergencyViewProps {
  vehicle: Vehicle;
  parkingLogs: ParkingLog[];
  emergencyDocs: EmergencyDoc[];
  geofences: Geofence[];
}

const DOC_BADGE: Record<EmergencyDoc['docType'], string> = {
  insurance: 'ประกันภัย',
  prb: 'พ.ร.บ.',
  roadside: 'ฉุกเฉิน 24 ชม.',
  drivers_license: 'ใบขับขี่',
  registration: 'เล่มทะเบียน',
};

export function ParkingEmergencyView({
  vehicle,
  parkingLogs,
  emergencyDocs,
  geofences,
}: ParkingEmergencyViewProps) {
  const vParking = parkingLogs.filter((p) => p.vehicleId === vehicle.vehicleId);
  const vDocs = emergencyDocs.filter(
    (d) => !d.vehicleId || d.vehicleId === vehicle.vehicleId
  );

  return (
    <div className="space-y-5">
      {/* 2-Second Offline Emergency Docs Wallet */}
      <div className="space-y-3">
        <div className="flex items-center justify-between flex-wrap gap-2">
          <div className="flex items-center gap-2">
            <ShieldCheck className="w-4 h-4 text-emerald-300" />
            <h2 className="text-sm font-semibold text-white">
              กระเป๋าเอกสารฉุกเฉินออฟไลน์ 2 วินาที (Emergency Docs &amp; Driver&apos;s License)
            </h2>
          </div>
          <span className="text-[11px] text-slate-400">
            ข้อมูลจำลอง 100% (Offline-first Ready)
          </span>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {vDocs.map((doc) => {
            const isLicense = doc.docType === 'drivers_license';
            return (
              <div
                key={doc.docId}
                className={`crystal-card rounded-2xl p-4 space-y-2.5 ${
                  isLicense ? 'crystal-card-violet' : 'crystal-card-emerald'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    {isLicense ? (
                      <UserCheck className="w-4 h-4 text-violet-300" />
                    ) : (
                      <ShieldCheck className="w-4 h-4 text-emerald-300" />
                    )}
                    <span className="text-sm font-semibold text-white">{doc.title}</span>
                  </div>
                  <span className="px-2 py-0.5 rounded-full text-[10px] bg-white/10 text-slate-200">
                    {DOC_BADGE[doc.docType]}
                  </span>
                </div>

                <div className="grid grid-cols-2 gap-2 crystal-well rounded-xl p-3 text-xs">
                  <div>
                    <div className="text-[10px] text-slate-400">เลขที่กรมธรรม์ / ใบอนุญาต</div>
                    <div className="font-mono font-semibold text-sky-300 mt-0.5">
                      {doc.policyOrLicenseNo}
                    </div>
                  </div>
                  <div>
                    <div className="text-[10px] text-slate-400">วันหมดอายุ</div>
                    <div className="tabular-nums font-semibold text-amber-200 mt-0.5">
                      {doc.expiryDate}
                    </div>
                  </div>
                  <div>
                    <div className="text-[10px] text-slate-400">ผู้ให้บริการ / หน่วยงาน</div>
                    <div className="text-slate-200 mt-0.5">{doc.providerName}</div>
                  </div>
                  <div>
                    <div className="text-[10px] text-slate-400">สายด่วน</div>
                    <a
                      href={`tel:${doc.hotlinePhone}`}
                      className="inline-flex items-center gap-1 text-emerald-300 font-semibold mt-0.5 hover:underline"
                    >
                      <Phone className="w-3 h-3" /> {doc.hotlinePhone}
                    </a>
                  </div>
                </div>

                {doc.notes && <div className="text-[11px] text-slate-400">{doc.notes}</div>}
              </div>
            );
          })}
        </div>
      </div>

      {/* Parking History & Geofences */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
        <div className="crystal-card rounded-2xl p-5 lg:col-span-2 space-y-3">
          <div className="flex items-center gap-2">
            <MapPin className="w-4 h-4 text-sky-300" />
            <h2 className="text-sm font-semibold text-white">ประวัติจุดจอดรถ (Parking History)</h2>
          </div>

          {vParking.length === 0 ? (
            <div className="crystal-well rounded-xl p-4 text-xs text-slate-400">
              ยังไม่มีประวัติการจอดรถในปีนี้
            </div>
          ) : (
            <div className="space-y-3">
              {[...vParking].reverse().map((p) => {
                const mapsUrl = `https://www.google.com/maps/search/?api=1&query=${p.lat},${p.lng}`;
                return (
                  <div key={p.parkingId} className="crystal-well rounded-xl p-3.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                    <div className="space-y-1">
                      <div className="flex items-center gap-2">
                        <span className="text-xs font-semibold text-white">{p.locationName}</span>
                        {p.isActive && (
                          <span className="px-2 py-0.5 rounded-full text-[10px] bg-emerald-500/20 text-emerald-300">
                            Parked Now
                          </span>
                        )}
                      </div>
                      <div className="text-xs text-sky-300">{p.floorZonePillar}</div>
                      <div className="text-[11px] text-slate-400 flex items-center gap-3 flex-wrap">
                        <span>{p.parkedAt.replace('T', ' ').slice(0, 16)}</span>
                        {p.timerMinutes && (
                          <span className="inline-flex items-center gap-1 text-amber-200">
                            <Timer className="w-3 h-3" /> {p.timerMinutes} นาที
                          </span>
                        )}
                        <span>ค่าจอด: {formatThb(p.parkingFee)}</span>
                      </div>
                    </div>
                    <a
                      href={mapsUrl}
                      target="_blank"
                      rel="noreferrer"
                      className="crystal-btn-ghost rounded-xl px-3 py-1.5 text-xs flex items-center gap-1.5 shrink-0"
                    >
                      <ExternalLink className="w-3.5 h-3.5 text-sky-300" />
                      <span>เปิด Google Maps</span>
                    </a>
                  </div>
                );
              })}
            </div>
          )}
        </div>

        <div className="crystal-card rounded-2xl p-5 space-y-3">
          <h2 className="text-sm font-semibold text-white">Geofences (งดแจ้งเตือนเมื่อจอดที่บ้าน/ที่ทำงาน)</h2>
          <div className="space-y-2">
            {geofences.map((g) => (
              <div key={g.geofenceId} className="crystal-well rounded-xl p-3 text-xs space-y-1">
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-slate-100">{g.name}</span>
                  <span className="px-2 py-0.5 rounded-full text-[10px] bg-white/10 text-slate-300">
                    {g.kind}
                  </span>
                </div>
                <div className="text-[11px] text-slate-400 tabular-nums">
                  ({g.lat.toFixed(4)}, {g.lng.toFixed(4)}) • รัศมี {g.radiusMeters} m
                </div>
                <div className="text-[11px] text-emerald-300">
                  {g.suppressParkingAlert ? '✓ ปิดการแจ้งเตือนอัตโนมัติในพื้นที่' : 'แจ้งเตือนปกติ'}
                </div>
              </div>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}
