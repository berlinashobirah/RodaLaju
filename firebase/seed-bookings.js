/**
 * Seed koleksi "bookings" RodaLaju: SEMUA skenario, tiap skenario 2-3 pesanan, lengkap dengan
 * Berita Acara Serah Terima (handover) dan Pengembalian (checkin). Tanpa foto odometer.
 *
 *   node seed-bookings.js             -> hapus seed lama (seed == true) lalu tulis seed baru
 *   node seed-bookings.js --dry       -> hanya tampilkan rencana + cek bentrok (tanpa Firebase)
 *   node seed-bookings.js --clean     -> hapus semua pesanan seed (beserta slot kalender & blokir denda)
 *   node seed-bookings.js --reset     -> hapus SEMUA bookings + car_calendar (minta konfirmasi), lalu seed
 *   node seed-bookings.js --beda-penyewa -> pesanan dibagi ke beberapa penyewa (bawaan: semua atas nama akun utama)
 *   node seed-bookings.js --preview   -> simpan contoh gambar tanda tangan & bukti transfer ke ./seed-preview
 *
 * Env opsional:
 *   BERLIN_UID / BERLIN_NAME   akun penyewa utama (bawaan: users.name == "Berlin")
 *   BLOCK_BERLIN=1             pesanan denda (penalty_due) ikut dipasang ke akun utama, bukan ke penyewa lain
 *
 * Catatan:
 *  - Tanggal dihitung dari SEKARANG (WIB), jadi jalankan ulang sebelum demo supaya "hari ini" tetap pas.
 *  - Bawaan: semua pesanan atas nama akun utama, termasuk 6 pesanan denda. Selama ada penalty_due,
 *    aplikasi memblokir pemesanan baru dari akun itu. Pakai --beda-penyewa bila perlu membuat pesanan baru.
 *  - ID pesanan tetap (hash dari kode skenario), aman dijalankan berulang.
 */
const path = require("path");
const fs = require("fs");
const zlib = require("zlib");
const crypto = require("crypto");
const readline = require("readline");

const argv = process.argv.slice(2);
const has = (f) => argv.includes(f);
const SPLIT = has("--beda-penyewa");   // bawaan: SEMUA pesanan atas nama akun utama (Berlin)
const DRY = has("--dry"), CLEAN = has("--clean"), RESET = has("--reset"), PREVIEW = has("--preview");

// ======================================================================================
// Tarif (sama dengan PricingConfig.DEFAULTS & PricingPolicy di aplikasi)
// ======================================================================================
const PRICE = { DRIVER_IN: 150000, DRIVER_OUT: 250000, OUT_PCT: 35, PER_KM: 20000 };
const PEN = { TOLERANCE_H: 1, LATE_PER_H: 50000, FUEL_STRIP: 20000, SCRATCH_PANEL: 300000, STAIN: 50000, LOST_KEY: 1500000, LOST_STNK: 500000, DENT_MIN: 500000 };
const VOUCHERS = { ROADTRIP25: 25 };
const PAYMENT_WINDOW_MS = 24 * 3600 * 1000;

// ======================================================================================
// Waktu (semua dihitung WIB)
// ======================================================================================
const H = 3600e3, D = 24 * H, WIB = 7 * H, MIN = 60e3;
const NOW = Date.now();
const TODAY0 = Math.floor((NOW + WIB) / D) * D - WIB;                 // 00:00 WIB hari ini (epoch)
const clk = (hhmm) => { const [h, m] = hhmm.split(":").map(Number); return (h * 60 + m) * MIN; };
const at = (offDays, hhmm) => TODAY0 + offDays * D + clk(hhmm);
const ymd = (ms) => new Date(ms + WIB).toISOString().slice(0, 10);
const hhmm = (ms) => new Date(ms + WIB).toISOString().slice(11, 16);
const round15 = (ms) => Math.round(ms / (15 * MIN)) * 15 * MIN;
const rp = (n) => "Rp" + String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ".");
const dur = (m) => (m >= 60 ? `${Math.floor(m / 60)}j ${m % 60}m` : `${m}m`);
const todayYmd = ymd(NOW);
const dueMs = Math.min(Math.ceil((NOW - TODAY0 + 2 * H) / (15 * MIN)) * 15 * MIN, clk("23:45")); // jam kembali "hari ini" (belum telat)

// ======================================================================================
// Mobil (dari cars-seed.json) + plat & warna tetap per mobil
// ======================================================================================
const CARS = Object.fromEntries(require("./cars-seed.json").map((c) => [c.id, c]));
const cityOf = (car) => car.location.split(",").pop().trim();
const PLATE_PREFIX = { Bogor: "F", Bandung: "D" };
const LETTERS = ["KRM", "TJD", "UBA", "PXW", "SLN", "BDR", "FKH", "GRN", "NTC", "WZA"];
const COLORS = ["Putih", "Hitam", "Silver", "Abu-abu", "Putih", "Hitam", "Merah Marun", "Biru Tua"];
const plateOf = (car) => `${PLATE_PREFIX[cityOf(car)] || "B"} ${1100 + ((car.id * 731) % 8800)} ${LETTERS[car.id % 10]}`;
const colorOf = (car) => COLORS[car.id % COLORS.length];

// Titik pengantaran per kota showroom (koordinat showroom sama dengan ShowroomCatalog di aplikasi)
const SHOWROOM = {
  "Jakarta Selatan": [-6.2607, 106.8137], "Jakarta Pusat": [-6.1963, 106.8309], "Jakarta Barat": [-6.1925, 106.7699],
  Tangerang: [-6.2244, 106.6077], Bekasi: [-6.1885, 106.9798], Depok: [-6.3725, 106.8323],
  Bogor: [-6.595, 106.806], Bandung: [-6.8846, 107.6136],
};
const DEST = {
  "Jakarta Selatan": ["Apartemen Kalibata City Tower Ebony, Jl. Raya Kalibata, Jakarta Selatan", -6.2556, 106.85],
  "Jakarta Pusat": ["Apartemen Thamrin Executive, Jl. KH Mas Mansyur, Tanah Abang, Jakarta Pusat", -6.2056, 106.8175],
  "Jakarta Barat": ["Jl. Daan Mogot Km 11 No. 20, Cengkareng, Jakarta Barat", -6.147, 106.735],
  Tangerang: ["Perumahan Gading Serpong Blok M No. 5, Tangerang", -6.238, 106.629],
  Bekasi: ["Perumahan Grand Wisata Blok AA No. 7, Tambun Selatan, Bekasi", -6.3076, 107.0498],
  Depok: ["Perumahan Cinere Estate Blok C No. 3, Depok", -6.33, 106.78],
  Bogor: ["Jl. Raya Tajur No. 30, Bogor Timur, Bogor", -6.625, 106.83],
  Bandung: ["Jl. Setiabudi No. 112, Coblong, Bandung", -6.862, 107.595],
};
function haversine(a, b) {
  const r = (x) => (x * Math.PI) / 180, R = 6371;
  const dLat = r(b[0] - a[0]), dLng = r(b[1] - a[1]);
  const x = Math.sin(dLat / 2) ** 2 + Math.cos(r(a[0])) * Math.cos(r(b[0])) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(x));
}
function encodePolyline(pts) {           // format OSRM presisi 5 (dibaca Polyline.decode di aplikasi)
  let pl = 0, pg = 0, s = "";
  const e = (v) => { v = v < 0 ? ~(v << 1) : v << 1; let o = ""; while (v >= 0x20) { o += String.fromCharCode((0x20 | (v & 0x1f)) + 63); v >>= 5; } return o + String.fromCharCode(v + 63); };
  for (const [la, lo] of pts) { const a = Math.round(la * 1e5), b = Math.round(lo * 1e5); s += e(a - pl) + e(b - pg); pl = a; pg = b; }
  return s;
}
function deliveryOf(car) {
  const city = cityOf(car), from = SHOWROOM[city], [addr, lat, lng] = DEST[city];
  const km = Math.round(haversine(from, [lat, lng]) * 1.3 * 10) / 10;
  const mid = [(from[0] + lat) / 2 + 0.002, (from[1] + lng) / 2 - 0.002];
  return { address: addr, lat, lng, km, minutes: Math.max(8, Math.round((km / 24) * 60)), route: encodePolyline([from, mid, [lat, lng]]) };
}

// ======================================================================================
// Gambar: foto mobil asli (car-photos), tanda tangan & bukti transfer dibuat sendiri (PNG)
// ======================================================================================
const crcT = (() => { const t = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; })();
const crc32 = (b) => { let c = ~0; for (const x of b) c = crcT[(c ^ x) & 255] ^ (c >>> 8); return (~c) >>> 0; };
function pngChunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const td = Buffer.concat([Buffer.from(type), data]);
  const crc = Buffer.alloc(4); crc.writeUInt32BE(crc32(td));
  return Buffer.concat([len, td, crc]);
}
function encodePng(w, h, rgba) {
  const raw = Buffer.alloc((w * 4 + 1) * h);
  for (let y = 0; y < h; y++) { raw[y * (w * 4 + 1)] = 0; rgba.copy(raw, y * (w * 4 + 1) + 1, y * w * 4, (y + 1) * w * 4); }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), pngChunk("IHDR", ihdr), pngChunk("IDAT", zlib.deflateSync(raw)), pngChunk("IEND", Buffer.alloc(0))]);
}
class Canvas {
  constructor(w, h, bg) { this.w = w; this.h = h; this.px = Buffer.alloc(w * h * 4); if (bg) for (let i = 0; i < w * h; i++) this.px.set(bg, i * 4); }
  blend(x, y, c, a) {
    if (x < 0 || y < 0 || x >= this.w || y >= this.h || a <= 0) return;
    const i = (y * this.w + x) * 4, p = this.px, oa = p[i + 3] / 255, na = a + oa * (1 - a);
    for (let k = 0; k < 3; k++) p[i + k] = Math.round((c[k] * a + p[i + k] * oa * (1 - a)) / (na || 1));
    p[i + 3] = Math.round(na * 255);
  }
  dot(cx, cy, r, c) {
    for (let y = Math.floor(cy - r - 1); y <= Math.ceil(cy + r + 1); y++) for (let x = Math.floor(cx - r - 1); x <= Math.ceil(cx + r + 1); x++)
      this.blend(x, y, c, Math.min(1, Math.max(0, r + 0.5 - Math.hypot(x + 0.5 - cx, y + 0.5 - cy))));
  }
  line(x1, y1, x2, y2, r, c) { const n = Math.ceil(Math.hypot(x2 - x1, y2 - y1)) + 1; for (let i = 0; i <= n; i++) this.dot(x1 + ((x2 - x1) * i) / n, y1 + ((y2 - y1) * i) / n, r, c); }
  rect(x, y, w, h, c) { for (let j = y; j < y + h; j++) for (let i = x; i < x + w; i++) this.blend(i, j, c, 1); }
  png() { return encodePng(this.w, this.h, this.px); }
}
const hash32 = (s) => { let h = 2166136261; for (const ch of s) { h ^= ch.charCodeAt(0); h = Math.imul(h, 16777619); } return h >>> 0; };
const rng = (seed) => () => { seed |= 0; seed = (seed + 0x6d2b79f5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };

const sigCache = new Map();
function signaturePng(name) {                // tanda tangan "tulisan tangan" deterministik dari nama
  if (sigCache.has(name)) return sigCache.get(name);
  const R = rng(hash32(name)), c = new Canvas(360, 140), ink = [22, 34, 110];
  const pts = [[24, 80 + R() * 20]];
  const n = 7 + Math.floor(R() * 3);
  for (let i = 1; i <= n; i++) pts.push([24 + (i * 300) / n + R() * 14, 38 + R() * 70]);
  const P = (i) => pts[Math.max(0, Math.min(pts.length - 1, i))];
  let prev = null;
  for (let i = 0; i < pts.length - 1; i++) for (let t = 0; t <= 1; t += 1 / 36) {
    const [p0, p1, p2, p3] = [P(i - 1), P(i), P(i + 1), P(i + 2)];
    const f = (k) => 0.5 * ((2 * p1[k]) + (-p0[k] + p2[k]) * t + (2 * p0[k] - 5 * p1[k] + 4 * p2[k] - p3[k]) * t * t + (-p0[k] + 3 * p1[k] - 3 * p2[k] + p3[k]) * t ** 3);
    const cur = [f(0), f(1)]; if (prev) c.line(prev[0], prev[1], cur[0], cur[1], 1.7 + R() * 0.3, ink); prev = cur;
  }
  const y = 112 + R() * 10; c.line(40, y, 320, y - 8 + R() * 6, 1.5, ink);   // garis bawah
  const out = c.png(); sigCache.set(name, out); return out;
}
function receiptPng(seedStr, amount) {       // gambar "bukti transfer" sederhana
  const R = rng(hash32(seedStr + amount)), c = new Canvas(300, 520, [250, 250, 250, 255]);
  c.rect(0, 0, 300, 96, [24, 128, 86, 255]);
  c.dot(150, 150, 30, [24, 128, 86]); c.dot(150, 150, 25, [250, 250, 250]);
  c.line(137, 150, 147, 161, 3.2, [24, 128, 86]); c.line(147, 161, 165, 139, 3.2, [24, 128, 86]);
  c.rect(90, 30, 120, 12, [255, 255, 255, 255]); c.rect(110, 54, 80, 8, [200, 235, 218, 255]);
  c.rect(60, 208, 180, 14, [60, 60, 60, 255]);
  for (let i = 0; i < 6; i++) { const y = 256 + i * 40; c.rect(28, y, 60 + R() * 30, 8, [170, 170, 170, 255]); c.rect(300 - 28 - (80 + R() * 60), y, 80 + R() * 60, 9, [90, 90, 90, 255]); c.rect(28, y + 22, 244, 1, [225, 225, 225, 255]); }
  c.rect(28, 506, 244, 6, [24, 128, 86, 255]);
  return c.png();
}
const PHOTO_DIR = path.join(__dirname, "car-photos");
const PHOTO_FILES = fs.existsSync(PHOTO_DIR) ? fs.readdirSync(PHOTO_DIR).filter((f) => /\.(jpe?g|png|webp)$/i.test(f)) : [];
const PNG_1PX = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8/5+hHgAHggJ/PchI7wAAAABJRU5ErkJggg==", "base64");
function carPhoto(carId, i) {                // i: 0..3 = sudut; "thumb" = foto kecil
  const mine = PHOTO_FILES.filter((f) => new RegExp(`^${carId}_`).test(f));
  const files = mine.filter((f) => !/thumb/.test(f)).sort();
  const f = i === "thumb" ? mine.find((x) => /thumb/.test(x)) || files[0] : files[i % Math.max(1, files.length)];
  const file = f || PHOTO_FILES[0];
  if (!file) return { data: PNG_1PX.toString("base64"), contentType: "image/png" };
  const ext = path.extname(file).toLowerCase();
  return { data: fs.readFileSync(path.join(PHOTO_DIR, file)).toString("base64"), contentType: ext === ".png" ? "image/png" : ext === ".webp" ? "image/webp" : "image/jpeg" };
}
const T = (ms) => ({ __ts: ms });             // penanda Timestamp, diubah saat menulis
const imgDoc = (img, takenMs) => ({ data: img.data, contentType: img.contentType, takenAt: takenMs ? T(takenMs) : null, createdAt: T(takenMs || NOW) });
const pngDoc = (buf, ms) => ({ data: buf.toString("base64"), contentType: "image/png", takenAt: null, createdAt: T(ms) });

// ======================================================================================
// Skenario. Tiap kode (k) = satu pesanan. own: main = akun utama, rot = penyewa lain, pen = penyewa khusus denda
//  st  : waiting_payment | waiting_verification | rejected | confirmed | ongoing | penalty_due | completed | cancelled | expired
//  drv : pakai sopir   dlv: diantar ke alamat   out: luar kota   vch: voucher   g: jaminan
//  asg : (confirmed) driver sudah ditugaskan     ds : deliveryStatus   pen: nasib pembayaran denda
//  ho  : {fuel, c} BBM awal & indeks catatan kondisi   ci: {late(menit), short(strip), scratch, dent, stain, lostStnk, lostKey, note}
// ======================================================================================
const SC = [
  // 1. Menunggu pembayaran
  { k: "WP1", st: "waiting_payment", own: "main", car: [14, 19], p: at(5, "09:00"), d: 2, ago: 2 },
  { k: "WP2", st: "waiting_payment", own: "rot", car: [16, 20], p: at(3, "08:00"), d: 1, drv: 1, dlv: 1, ago: 21 },
  { k: "WP3", st: "waiting_payment", own: "rot", car: [27, 26], p: at(6, "10:00"), d: 3, out: 1, ago: 5 },
  // 2. Menunggu verifikasi pembayaran (admin: Verifikasi)
  { k: "WV1", st: "waiting_verification", own: "main", car: [24, 25], p: at(2, "09:00"), d: 2, pay: "va_bca", ago: 6 },
  { k: "WV2", st: "waiting_verification", own: "rot", car: [18, 17], p: at(2, "07:00"), d: 2, drv: 1, pay: "qris", ago: 4 },
  { k: "WV3", st: "waiting_verification", own: "rot", car: [21, 22], p: at(1, "13:00"), d: 1, dlv: 1, pay: "cash", ago: 3 },
  // 3. Bukti pembayaran ditolak
  { k: "RJ1", st: "rejected", own: "main", car: [4, 5], p: at(4, "09:00"), d: 2, pay: "qris", ago: 30 },
  { k: "RJ2", st: "rejected", own: "rot", car: [15, 30], p: at(3, "09:00"), d: 2, drv: 1, pay: "va_mandiri", ago: 27 },
  // 4. Tugaskan Driver (dibayar, dengan sopir, belum ada driver)
  { k: "AD1", st: "confirmed", own: "main", car: [3, 2], p: at(1, "08:00"), d: 2, drv: 1, pay: "va_bca" },
  { k: "AD2", st: "confirmed", own: "rot", car: [5, 18], p: at(2, "10:00"), d: 1, drv: 1, dlv: 1, pay: "qris" },
  { k: "AD3", st: "confirmed", own: "rot", car: [8, 9, 12], p: round15(NOW + 5 * H), d: 3, drv: 1, out: 1, vch: "ROADTRIP25", g: "CORPORATE", pay: "va_mandiri" },
  // 5. Dikonfirmasi, menunggu hari pengambilan
  { k: "CF1", st: "confirmed", own: "main", car: [17, 19], p: at(1, "09:00"), d: 2, pay: "va_bri" },
  { k: "CF2", st: "confirmed", own: "rot", car: [10, 11], p: at(2, "11:00"), d: 3, dlv: 1, vch: "ROADTRIP25", g: "MOTORCYCLE", pay: "qris" },
  { k: "CF3", st: "confirmed", own: "rot", car: [4, 16], p: at(3, "08:00"), d: 2, drv: 1, dlv: 1, asg: 1, pay: "va_bca" },
  // 6. Serah terima HARI INI (admin: Serah Terima)
  { k: "HO1", st: "confirmed", own: "main", car: [1, 21], p: at(0, "08:00"), d: 2, pay: "va_bca" },
  { k: "HO2", st: "confirmed", own: "rot", car: [20, 22], p: at(0, "10:00"), d: 2, dlv: 1, pay: "qris" },
  { k: "HO3", st: "confirmed", own: "rot", car: [7, 13], p: at(0, "12:00"), d: 1, drv: 1, dlv: 1, asg: 1, pay: "va_mandiri" },
  // 7. Sedang berjalan
  { k: "ON1", st: "ongoing", own: "main", car: [2, 15], p: at(-1, "09:00"), d: 4, pay: "va_bri", ho: { fuel: 8, c: 1 } },
  { k: "ON2", st: "ongoing", own: "rot", car: [6, 14], p: at(0, "06:30"), d: 1, drv: 1, dlv: 1, ds: "on_the_way", pay: "qris", ho: { fuel: 8, c: 0 } },
  { k: "ON3", st: "ongoing", own: "rot", car: [12, 8], p: at(-1, "10:00"), d: 3, drv: 1, dlv: 1, ds: "arrived", pay: "va_bca", ho: { fuel: 7, c: 2 } },
  // 8. Jatuh tempo kembali HARI INI (admin: Pengembalian, belum telat)
  { k: "DT1", st: "ongoing", own: "main", car: [23, 29], p: TODAY0 + dueMs - 2 * D, d: 2, pay: "va_mandiri", ho: { fuel: 8, c: 3 } },
  { k: "DT2", st: "ongoing", own: "rot", car: [9, 13], p: TODAY0 + Math.min(dueMs + 30 * MIN, clk("23:45")) - 1 * D, d: 1, drv: 1, pay: "va_bri", ho: { fuel: 8, c: 0 } },
  // 9. Terlambat kembali (admin: Pengembalian, daftar "terlambat")
  { k: "LT1", st: "ongoing", own: "main", car: [26, 28], p: at(-4, "09:00"), d: 3, pay: "va_bca", ho: { fuel: 8, c: 4 } },
  { k: "LT2", st: "ongoing", own: "rot", car: [11, 7], p: at(-3, "15:00"), d: 2, drv: 1, dlv: 1, ds: "arrived", pay: "qris", ho: { fuel: 6, c: 1 } },
  // 10. Selesai tanpa denda
  { k: "CP1", st: "completed", own: "main", car: [1, 19], p: at(-12, "09:00"), d: 3, pay: "va_bca", ho: { fuel: 8, c: 0 }, ci: { late: -25 } },
  { k: "CP2", st: "completed", own: "rot", car: [5, 4], p: at(-20, "08:00"), d: 2, drv: 1, dlv: 1, pay: "va_mandiri", ho: { fuel: 8, c: 3 }, ci: { late: -15 } },
  { k: "CP3", st: "completed", own: "rot", car: [16, 17], p: at(-33, "10:00"), d: 4, pay: "qris", ho: { fuel: 7, c: 1 }, ci: { late: 40, note: "Telat 40 menit, masih dalam toleransi 1 jam" } },
  // 11. Selesai, denda sudah dilunasi
  { k: "PD1", st: "completed", own: "main", car: [14, 24], p: at(-28, "09:00"), d: 3, pay: "va_bca", ho: { fuel: 8, c: 0 }, ci: { late: 190, short: 2 }, pen: "verified", penPay: "va_bca" },
  { k: "PD2", st: "completed", own: "rot", car: [18, 20], p: at(-45, "10:00"), d: 5, pay: "qris", ho: { fuel: 8, c: 2 }, ci: { late: -10, scratch: 2, stain: 1, note: "Baret di bumper belakang dan pintu kanan belakang" }, pen: "verified", penPay: "qris" },
  // 12. Denda belum dibayar (belum kirim bukti)
  { k: "PN1", st: "penalty_due", own: "pen", car: [6, 10], p: at(-6, "09:00"), d: 2, pay: "va_mandiri", ho: { fuel: 8, c: 0 }, ci: { late: 320, short: 3 }, pen: "none" },
  { k: "PN2", st: "penalty_due", own: "pen", car: [11, 13], p: at(-9, "09:00"), d: 3, drv: 1, dlv: 1, pay: "va_bri", ho: { fuel: 8, c: 4 }, ci: { late: 15, dent: 1200000, stain: 1, lostStnk: 1, note: "Penyok di pintu kiri depan, cat terkelupas" }, pen: "none" },
  // 13. Bukti denda terkirim, menunggu verifikasi (admin: Verifikasi Denda)
  { k: "PW1", st: "penalty_due", own: "pen", car: [27, 28], p: at(-7, "10:00"), d: 2, pay: "va_bca", ho: { fuel: 8, c: 0 }, ci: { late: 130, short: 1 }, pen: "waiting", penPay: "va_bri" },
  { k: "PW2", st: "penalty_due", own: "pen", car: [3, 2], p: at(-10, "08:00"), d: 2, drv: 1, pay: "qris", ho: { fuel: 8, c: 1 }, ci: { late: 90, scratch: 3, note: "Baret panjang di sisi kiri (3 panel)" }, pen: "waiting", penPay: "qris" },
  // 14. Bukti denda ditolak
  { k: "PR1", st: "penalty_due", own: "pen", car: [29, 30], p: at(-8, "09:00"), d: 1, pay: "va_bri", ho: { fuel: 8, c: 0 }, ci: { late: -20, short: 4, stain: 1 }, pen: "rejected", penPay: "va_mandiri" },
  { k: "PR2", st: "penalty_due", own: "pen", car: [22, 23], p: at(-11, "11:00"), d: 2, pay: "qris", ho: { fuel: 7, c: 3 }, ci: { late: 240, lostKey: 1 }, pen: "rejected", penPay: "qris" },
  // 15. Dibatalkan penyewa (cx = berapa jam sebelum ambil pembatalan dilakukan)
  { k: "CX1", st: "cancelled", own: "main", car: [25, 26], p: at(4, "09:00"), d: 2, pay: "va_bca", cx: 96 },
  { k: "CX2", st: "cancelled", own: "rot", car: [19, 21], p: at(1, "09:00"), d: 2, pay: "va_mandiri", cx: 30 },
  { k: "CX3", st: "cancelled", own: "rot", car: [15, 30], p: at(-1, "09:00"), d: 1, pay: "qris", cx: 8 },
  // 16. Kedaluwarsa (tidak dibayar > 24 jam)
  { k: "EX1", st: "expired", own: "main", car: [24, 25], p: at(1, "09:00"), d: 2, ago: 40 },
  { k: "EX2", st: "expired", own: "rot", car: [20, 16], p: at(-1, "09:00"), d: 1, drv: 1, ago: 100 },
];
const PAY_CYCLE = ["va_bca", "va_mandiri", "va_bri", "qris"];

// Variasi catatan kondisi saat serah terima (kunci = bagian bodi)
const COND = [
  {},
  { left: { text: "Baret halus ±2 cm di pintu kiri belakang", photo: true } },
  { front: { text: "Lecet kecil di bumper depan sisi kanan", photo: true }, tires: { text: "Ban depan kanan mulai aus, masih layak jalan", photo: false } },
  { interior: { text: "Noda kecil di karpet baris kedua", photo: true } },
  { right: { text: "Penyok kecil ±1 cm di pintu kanan depan", photo: true }, glass: { text: "Goresan tipis di kaca belakang", photo: false } },
];
const PARTS = ["front", "right", "left", "glass", "tires", "interior"];
const ANGLES = ["front", "right", "left", "rear_cabin"];
const BANKS = { va_bca: ["BCA", "8277"], va_mandiri: ["MDR", "8910"], va_bri: ["BRI", "1029"] };
function vaNumber(method, id) {       // sama dengan PaymentInfo.vaNumber
  const b = BANKS[method]; if (!b) return null;
  let h = 1125899906842597n;
  for (const c of id + b[0]) h = BigInt.asIntN(64, 31n * h + BigInt(c.charCodeAt(0)));
  const m = 1_000_000_000_000n;
  return b[1] + (((h % m) + m) % m).toString().padStart(12, "0");
}
const orderCode = (id, ms) => `RNT-${ymd(ms).replace(/-/g, "")}-${id.slice(0, 6).toUpperCase()}`;
const bookingId = (k) => crypto.createHash("md5").update("rodalaju-seed-" + k).digest("hex").slice(0, 20);

// ======================================================================================
// Perencanaan: pilih mobil tanpa bentrok, penyewa, driver
// ======================================================================================
const FAKE_CUSTOMERS = ["Andi Pratama", "Siti Rahmawati", "Budi Santoso", "Dewi Lestari", "Rizky Ramadhan", "Maya Anggraini", "Fajar Nugroho", "Putri Wulandari"]
  .map((name, i) => ({ uid: `seed_user_${i + 1}`, name, fake: true }));
const FAKE_DRIVERS = [["Agus Setiawan", 4.9, 212], ["Hendra Wijaya", 4.8, 164], ["Rudi Hartono", 4.7, 131], ["Joko Susilo", 4.9, 305], ["Dimas Prakoso", 4.6, 88], ["Yusuf Maulana", 4.8, 120]]
  .map(([name, rating, trips], i) => ({ id: `seed_driver_${i + 1}`, name, rating, trips, specialty: ["Dalam kota", "Luar kota", "Keluarga", "Bisnis", "Dalam kota", "Wisata"][i], phone: null }));

const BLOCKING = new Set(["waiting_payment", "waiting_verification", "confirmed", "ongoing", "penalty_due", "completed"]);

function plan(ctx) {
  const carUse = {}, drvUse = {}, rot = { i: 0 }, pen = { i: 0 };
  const rows = [];
  SC.forEach((s, idx) => {
    const ret = s.p + s.d * D;
    // mobil
    let carId = null;
    const free = (id) => !(carUse[id] || []).some(([a, b]) => s.p < b && a < ret);
    for (const id of [...s.car, ...Object.keys(CARS).map(Number)]) if (CARS[id] && free(id)) { carId = id; break; }
    if (carId == null) throw new Error(`Tidak ada mobil kosong untuk ${s.k}`);
    if (BLOCKING.has(s.st) && s.st !== "rejected") (carUse[carId] ||= []).push([s.p, ret]);
    // penyewa
    let cust;
    if (!SPLIT || s.own === "main" || (s.own === "pen" && ctx.blockMain)) cust = ctx.main;
    else if (s.own === "pen") cust = ctx.others[pen.i++ % ctx.others.length];
    else cust = ctx.others[rot.i++ % ctx.others.length];
    rows.push({ s, idx, carId, ret, cust });
  });
  // driver: hanya untuk pesanan yang memang sudah punya driver
  const needsDriver = (r) => r.s.drv && (["ongoing", "penalty_due", "completed"].includes(r.s.st) || (r.s.st === "confirmed" && r.s.asg));
  let di = 0; const warnings = [];
  for (const r of rows.filter(needsDriver)) {
    const a = ymd(r.s.p), b = ymd(r.ret);
    const clash = (dr) => (drvUse[dr.id] || []).some(([x, y]) => a <= y && x <= b);
    let pick = null;
    for (let t = 0; t < ctx.drivers.length; t++) { const d = ctx.drivers[(di + t) % ctx.drivers.length]; if (!clash(d)) { pick = d; di = (di + t + 1) % ctx.drivers.length; break; } }
    if (!pick) { pick = ctx.drivers[di++ % ctx.drivers.length]; warnings.push(`Driver ${pick.name} bentrok pada ${r.s.k} (jumlah driver kurang)`); }
    (drvUse[pick.id] ||= []).push([a, b]);
    r.driver = pick;
  }
  return { rows, warnings };
}

// ======================================================================================
// Membangun dokumen satu pesanan
// ======================================================================================
function build(r, ctx) {
  const { s, carId, ret, cust } = r, car = CARS[carId], id = bookingId(s.k);
  const selfDrive = !s.drv, out = !!s.out, dlv = !!s.dlv;
  const dl = dlv ? deliveryOf(car) : null;
  const rent = car.pricePerDay * s.d;
  const driverFee = selfDrive ? 0 : (out ? PRICE.DRIVER_OUT : PRICE.DRIVER_IN) * s.d;
  const outFee = out && selfDrive ? Math.floor((rent * PRICE.OUT_PCT) / 100) : 0;
  const delFee = dl ? Math.max(1, Math.ceil(dl.km)) * PRICE.PER_KM : 0;
  const disc = s.vch ? Math.floor(((rent + driverFee + outFee + delFee) * VOUCHERS[s.vch]) / 100) : 0;
  const total = rent + driverFee + outFee + delFee - disc;

  const created = s.ago != null ? NOW - s.ago * H : Math.min(s.p - (40 + (r.idx % 5) * 3) * H, NOW - 5 * H);
  const code = orderCode(id, created);
  const pay = s.pay || (["waiting_payment", "expired"].includes(s.st) ? null : PAY_CYCLE[r.idx % PAY_CYCLE.length]);
  const verifiedAt = created + 2 * H;
  const clock = hhmm(s.p);
  const docs = [];                                   // [subkoleksi, id, data]
  const b = {
    seed: true, seedScenario: s.k,
    userId: cust.uid, userName: cust.name, carId, carName: car.name, plate: plateOf(car), carColor: colorOf(car),
    pickupDate: ymd(s.p), returnDate: ymd(ret), pickupTime: clock, returnTime: clock, days: s.d,
    selfDrive, deliverToAddress: dlv, address: dl ? dl.address : car.location, outOfTown: out,
    voucher: s.vch || null, guarantee: s.g || "KTP_SIM", pricePerDay: car.pricePerDay,
    deliveryKm: dl ? dl.km : null, destLat: dl ? dl.lat : null, destLng: dl ? dl.lng : null,
    deliveryRoute: dl ? dl.route : null, deliveryMinutes: dl ? dl.minutes : null,
    rent, driverFee, outOfTownFee: outFee, deliveryFee: delFee, discount: disc, total,
    status: "pending", createdAt: T(created),
  };

  // ---- pembayaran ----
  const payInfo = (method, status, amount, subMs, verMs) => ({
    userId: cust.uid, method, amount, orderCode: code, vaNumber: vaNumber(method, id),
    hasProof: method !== "cash", status, submittedAt: T(subMs), ...(verMs ? { verifiedAt: T(verMs) } : {}),
  });
  const proof = (method, status, amount, subMs) => ({ userId: cust.uid, status, data: receiptPng(id + method, amount).toString("base64"), contentType: "image/png", submittedAt: T(subMs) });
  const paid = ["confirmed", "ongoing", "penalty_due", "completed", "cancelled"].includes(s.st);
  if (s.st === "waiting_verification" || s.st === "rejected") {
    const st = s.st === "rejected" ? "rejected" : "waiting_verification";
    docs.push(["payment", "info", payInfo(pay, st, total, created + 30 * MIN)]);
    if (pay !== "cash") docs.push(["payment", "proof", proof(pay, st, total, created + 30 * MIN)]);
  }
  if (paid) {
    docs.push(["payment", "info", payInfo(pay, "verified", total, created + 30 * MIN, verifiedAt)]);
    if (pay !== "cash") docs.push(["payment", "proof", proof(pay, "verified", total, created + 30 * MIN)]);
    b.paymentVerifiedAt = T(verifiedAt); b.status = s.st === "cancelled" ? "cancelled" : "confirmed";
    if (ctx.adminUid) b.verifiedBy = ctx.adminUid;
  }
  if (s.st === "expired") b.status = "pending";       // kedaluwarsa diturunkan aplikasi dari createdAt (> 24 jam)

  // ---- driver ----
  if (r.driver) {
    const d = r.driver;
    Object.assign(b, { driverId: d.id, driverName: d.name, driverRating: d.rating ?? null, driverTrips: d.trips ?? null, driverNote: d.specialty ?? null, driverPhone: d.phone ?? null, driverAssignedAt: T(verifiedAt + 2 * H) });
  }
  if (dl && s.st === "confirmed") b.deliveryEta = `${dl.minutes} menit`;

  // ---- serah terima (BAST) ----
  const handedOver = ["ongoing", "penalty_due", "completed"].includes(s.st);
  const ho = s.ho || { fuel: 8, c: 0 };
  let handoverMs = null, toDriver = false;
  if (handedOver) {
    toDriver = dlv && !selfDrive;
    handoverMs = Math.min(toDriver ? s.p - 20 * MIN : s.p, NOW - 15 * MIN);
    const recv = toDriver ? r.driver.name : cust.name;
    const cond = COND[ho.c % COND.length];
    const conditions = Object.fromEntries(PARTS.map((p) => [p, cond[p] ? { ok: false, note: cond[p].text, photo: cond[p].photo } : { ok: true }]));
    const dir = "handover";
    docs.push([dir, "info", {
      fuelBars: ho.fuel, fuelMax: 8, conditions, photos: ANGLES,
      docs: { stnk: true, toolkit: true, keys: true, guarantee: true },
      customerName: cust.name, handoverTo: toDriver ? "driver" : "customer", receiverName: recv,
      adminName: ctx.adminName, adminUid: ctx.adminUid ?? null, createdAt: T(handoverMs),
    }]);
    ANGLES.forEach((a, i) => docs.push([dir, `photo_${a}`, imgDoc(carPhoto(carId, i), handoverMs - (4 - i) * MIN)]));
    for (const p of PARTS) if (cond[p] && cond[p].photo) docs.push([dir, `damage_${p}`, imgDoc(carPhoto(carId, "thumb"), handoverMs - MIN)]);
    docs.push([dir, "sign_customer", pngDoc(signaturePng(recv), handoverMs)]);
    docs.push([dir, "sign_admin", pngDoc(signaturePng(ctx.adminName), handoverMs)]);
    Object.assign(b, { status: "ongoing", handoverAt: T(handoverMs), handoverFuelBars: ho.fuel, handoverNotes: Object.keys(cond).length, handoverTo: toDriver ? "driver" : "customer" });
    if (ctx.adminUid) b.handoverBy = ctx.adminUid;
    if (toDriver) b.deliveryStatus = s.ds || "arrived";
  }

  // ---- pengembalian (BAST) ----
  let penaltyDue = 0, penaltyTotal = 0, returnedMs = null;
  if (s.st === "penalty_due" || s.st === "completed") {
    const c = s.ci || {}, deadline = ret;
    returnedMs = deadline + (c.late || 0) * MIN;
    const lateMinutes = Math.max(0, c.late || 0);
    const billable = lateMinutes - PEN.TOLERANCE_H * 60, lateHours = billable > 0 ? Math.ceil(billable / 60) : 0;
    const short = c.short || 0, dmg = c.dent ? "dent" : c.scratch ? "scratch" : "none";
    const charges = [];
    if (lateHours > 0) charges.push({ title: "Keterlambatan Pengembalian", detail: `Terlambat ${dur(lateMinutes)}, toleransi ${PEN.TOLERANCE_H} jam (${lateHours} jam × ${rp(PEN.LATE_PER_H)})`, amount: lateHours * PEN.LATE_PER_H });
    if (short > 0) charges.push({ title: "Selisih Tingkat BBM", detail: `${short} strip × ${rp(PEN.FUEL_STRIP)}`, amount: short * PEN.FUEL_STRIP });
    if (dmg === "scratch") charges.push({ title: "Kerusakan Bodi", detail: `${c.scratch} panel × ${rp(PEN.SCRATCH_PANEL)}`, amount: c.scratch * PEN.SCRATCH_PANEL });
    if (dmg === "dent") charges.push({ title: "Kerusakan Bodi", detail: "Penyok / cat rusak (sesuai bengkel)", amount: Math.max(c.dent, PEN.DENT_MIN) });
    if (c.stain) charges.push({ title: "Kebersihan Kabin", detail: "Noda jok / karpet", amount: PEN.STAIN });
    const lossItems = [c.lostStnk && "STNK asli", c.lostKey && "Kunci & remote"].filter(Boolean);
    const lossFee = (c.lostStnk ? PEN.LOST_STNK : 0) + (c.lostKey ? PEN.LOST_KEY : 0);
    if (lossFee > 0) charges.push({ title: "Kehilangan Kelengkapan", detail: lossItems.join(", "), amount: lossFee });
    penaltyTotal = charges.reduce((n, x) => n + x.amount, 0);
    const fuelEnd = ho.fuel - short;
    const dir = "checkin";
    docs.push([dir, "info", {
      startKm: null, endKm: null, usedKm: null,                                   // tanpa odometer
      fuelStart: ho.fuel, fuelEnd, lateMinutes, lateHours,
      damage: dmg, scratchPanels: c.scratch || 0, dentAmount: c.dent || 0, damageNote: dmg !== "none" ? c.note || null : null,
      stain: !!c.stain, missing: { stnk: !!c.lostStnk, keys: !!c.lostKey, toolkit: false },
      charges, total: penaltyTotal, due: penaltyTotal,
      customerName: cust.name, adminName: ctx.adminName, adminUid: ctx.adminUid ?? null, createdAt: T(returnedMs),
    }]);
    if (dmg !== "none") docs.push([dir, "damage", imgDoc(carPhoto(carId, 2), returnedMs - 2 * MIN)]);
    docs.push([dir, "sign_customer", pngDoc(signaturePng(cust.name), returnedMs)]);
    docs.push([dir, "sign_admin", pngDoc(signaturePng(ctx.adminName), returnedMs)]);
    penaltyDue = penaltyTotal;
    Object.assign(b, { status: penaltyTotal > 0 ? "penalty_due" : "completed", returnedAt: T(returnedMs), returnFuelBars: fuelEnd, penaltyTotal, penaltyDue, lateMinutes });
    if (ctx.adminUid) b.returnedBy = ctx.adminUid;
    if (toDriver && !b.deliveryStatus) b.deliveryStatus = "arrived";

    // pembayaran denda
    const penStatus = { waiting: "waiting_verification", rejected: "rejected", verified: "verified" }[s.pen];
    if (penStatus) {
      const subMs = returnedMs + 3 * H, m = s.penPay || "qris";
      docs.push(["penalty_payment", "info", { userId: cust.uid, method: m, amount: penaltyTotal, orderCode: code, vaNumber: vaNumber(m, id), hasProof: true, status: penStatus, submittedAt: T(subMs), ...(penStatus === "verified" ? { verifiedAt: T(subMs + 2 * H) } : {}) }]);
      docs.push(["penalty_payment", "proof", { userId: cust.uid, status: penStatus, data: receiptPng(id + "pen" + m, penaltyTotal).toString("base64"), contentType: "image/png", submittedAt: T(subMs) }]);
      if (penStatus === "verified") { Object.assign(b, { status: "completed", penaltyDue: 0, penaltyPaidAt: T(subMs + 2 * H) }); if (ctx.adminUid) b.penaltyVerifiedBy = ctx.adminUid; penaltyDue = 0; }
    }
    if (s.st === "completed" && penaltyTotal > 0 && !s.pen) throw new Error(`${s.k}: completed tapi punya denda tanpa pelunasan`);
    if (s.st === "penalty_due" && penaltyTotal === 0) throw new Error(`${s.k}: penalty_due tapi denda 0`);
  }

  // ---- dibatalkan ----
  if (s.st === "cancelled") {
    const cancelledAt = Math.min(s.p - s.cx * H, NOW - 2 * H);
    b.cancelledAt = T(cancelledAt); b.cancelledBy = "customer";
    b.refundEstimate = s.cx > 48 ? Math.max(0, total - 25000) : s.cx >= 24 ? Math.floor(total / 2) : 0;
    b.createdAt = T(Math.min(created, cancelledAt - 6 * H));
  }
  const busy = ["waiting_payment", "waiting_verification", "confirmed", "ongoing"].includes(s.st);
  const slot = busy && ret >= TODAY0 ? { from: b.pickupDate, to: b.returnDate, userId: cust.uid, holdUntil: s.st === "waiting_payment" ? created + PAYMENT_WINDOW_MS : 0 } : null;
  return { id, code, car, b, docs, slot, total, penaltyDue, penaltyTotal, shownStatus: b.status === "pending" ? (s.st === "rejected" ? "rejected" : s.st) : b.status };
}

// aksi admin yang muncul di "Perlu Tindakan" (sama dengan AdminRepository.actionOf)
function actionOf(r, x) {
  const s = r.s, st = x.shownStatus, pickup = x.b.pickupDate, ret = x.b.returnDate;
  if (st === "waiting_verification") return "Verifikasi Pembayaran";
  if (st === "penalty_due" && s.pen === "waiting") return "Verifikasi Denda";
  if (st === "confirmed" && s.drv && !s.asg) return "Tugaskan Driver";
  if (st === "ongoing" && ret <= todayYmd) return "Pengembalian";
  if (st === "confirmed" && pickup <= todayYmd) return "Serah Terima";
  return null;
}

// ======================================================================================
// Firebase
// ======================================================================================
const ask = (q) => new Promise((res) => { const rl = readline.createInterface({ input: process.stdin, output: process.stdout }); rl.question(q, (a) => { rl.close(); res(a.trim()); }); });

async function main() {
  if (PREVIEW) {
    const dir = path.join(__dirname, "seed-preview"); fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, "ttd-1.png"), signaturePng("Berlin"));
    fs.writeFileSync(path.join(dir, "ttd-2.png"), signaturePng("Admin RodaLaju"));
    fs.writeFileSync(path.join(dir, "bukti-transfer.png"), receiptPng("demo", 1250000));
    console.log("Contoh gambar disimpan di", dir); return;
  }

  let db = null, FieldValue, Timestamp;
  if (!DRY) {
    const { initializeApp, cert } = require("firebase-admin/app");
    const fs2 = require("firebase-admin/firestore");
    FieldValue = fs2.FieldValue; Timestamp = fs2.Timestamp;
    initializeApp({ credential: cert(require(path.join(__dirname, "serviceAccountKey.json"))) });
    db = fs2.getFirestore();
  }
  const conv = (v) => {
    if (v && typeof v === "object" && "__ts" in v) return Timestamp.fromMillis(v.__ts);
    if (Array.isArray(v)) return v.map(conv);
    if (v && typeof v === "object") return Object.fromEntries(Object.entries(v).map(([k, x]) => [k, conv(x)]));
    return v;
  };

  async function cleanSeed() {
    const snap = await db.collection("bookings").where("seed", "==", true).get();
    for (const d of snap.docs) {
      await db.collection("car_calendar").doc(String(d.get("carId"))).set({ slots: { [d.id]: FieldValue.delete() } }, { merge: true }).catch(() => {});
      const us = await db.collection("users").where("penaltyBookingId", "==", d.id).get();
      for (const u of us.docs) await u.ref.update({ penaltyBlocked: FieldValue.delete(), penaltyBookingId: FieldValue.delete(), penaltyBlockedAt: FieldValue.delete() });
      await db.recursiveDelete(d.ref);
    }
    return snap.size;
  }

  if (CLEAN) { console.log(`Dihapus ${await cleanSeed()} pesanan seed.`); return; }

  // ---- penyewa, admin, driver ----
  const ctx = { main: { uid: "berlin_dry", name: "Berlin" }, others: [], drivers: FAKE_DRIVERS, adminUid: null, adminName: "Admin RodaLaju", blockMain: process.env.BLOCK_BERLIN === "1" };
  const realOthers = [];
  if (db) {
    const mainName = process.env.BERLIN_NAME || "Berlin";
    if (process.env.BERLIN_UID) {
      const d = await db.collection("users").doc(process.env.BERLIN_UID).get();
      if (!d.exists) throw new Error(`users/${process.env.BERLIN_UID} tidak ditemukan`);
      ctx.main = { uid: d.id, name: d.get("name") || mainName };
    } else {
      const q = await db.collection("users").where("name", "==", mainName).get();
      if (q.empty) throw new Error(`User dengan name == "${mainName}" tidak ditemukan. Set BERLIN_UID=<uid>.`);
      ctx.main = { uid: q.docs[0].id, name: q.docs[0].get("name") };
    }
    const users = await db.collection("users").get();
    for (const u of users.docs) {
      if (u.id === ctx.main.uid || !u.get("name")) continue;
      const role = u.get("role") || "customer";
      if (role === "admin") { if (!ctx.adminUid) { ctx.adminUid = u.id; ctx.adminName = u.get("name"); } continue; }
      realOthers.push({ uid: u.id, name: u.get("name"), real: true });
    }
    const dr = (await db.collection("drivers").get()).docs.filter((d) => !["off", "leave", "izin"].includes(String(d.get("status") || "").toLowerCase()) && d.get("name"));
    if (dr.length) {
      ctx.drivers = [];
      for (const d of dr) {
        const phone = await db.collection("drivers").doc(d.id).collection("private").doc("info").get().then((x) => x.get("phone") || null).catch(() => null);
        ctx.drivers.push({ id: d.id, name: d.get("name"), rating: d.get("rating") ?? null, trips: d.get("tripsCompleted") ?? null, specialty: d.get("specialty") ?? null, phone });
      }
    }
  }
  ctx.others = [...realOthers, ...FAKE_CUSTOMERS].slice(0, Math.max(8, realOthers.length));
  ctx.others = ctx.others.filter((u, i, a) => a.findIndex((x) => x.name === u.name) === i);

  const { rows, warnings } = plan(ctx);
  const built = rows.map((r) => ({ r, x: build(r, ctx) }));

  // ---- ringkasan ----
  console.log(`Akun utama : ${ctx.main.name} (${ctx.main.uid})`);
  console.log(`Admin      : ${ctx.adminName}${ctx.adminUid ? ` (${ctx.adminUid})` : " (tidak ada akun admin, verifiedBy dikosongkan)"}`);
  console.log(`Penyewa lain: ${ctx.others.map((u) => u.name + (u.fake ? "*" : "")).join(", ")}   (* = fiktif)`);
  console.log(`Driver     : ${ctx.drivers.length} ${db ? "dari Firestore" : "(fiktif, dry-run)"}\n`);
  const actions = {};
  for (const { r, x } of built) {
    const act = actionOf(r, x); if (act) actions[act] = (actions[act] || 0) + 1;
    console.log(`${r.s.k.padEnd(4)} ${x.shownStatus.padEnd(21)} ${r.cust.name.slice(0, 14).padEnd(14)} ${x.car.name.slice(0, 26).padEnd(26)} ${x.b.pickupDate} ${x.b.pickupTime} → ${x.b.returnDate} ${String(x.b.days).padStart(2)}h ${(r.s.drv ? (r.driver ? "driver:" + r.driver.name.split(" ")[0] : "tanpa-driver") : "lepas-kunci").padEnd(19)} ${rp(x.total).padStart(11)}${x.penaltyTotal ? "  denda " + rp(x.penaltyTotal) + (x.penaltyDue ? " (belum lunas)" : " (lunas)") : ""}${act ? "  [" + act + "]" : ""}`);
  }
  console.log("\nAntrean 'Perlu Tindakan' admin:", actions);
  warnings.forEach((w) => console.log("! " + w));
  if (DRY) { console.log("\n(dry run: tidak ada yang ditulis)"); return; }

  // ---- tulis ----
  if (RESET) {
    if ((await ask('Ini AKAN MENGHAPUS SEMUA dokumen di "bookings" dan "car_calendar". Ketik "hapus" untuk lanjut: ')) !== "hapus") { console.log("Dibatalkan."); return; }
    await db.recursiveDelete(db.collection("bookings")); await db.recursiveDelete(db.collection("car_calendar"));
    console.log("bookings & car_calendar dikosongkan.");
  } else {
    console.log(`\nSeed lama dihapus: ${await cleanSeed()} pesanan.`);
  }
  const calendar = {};
  for (const { r, x } of built) {
    const ref = db.collection("bookings").doc(x.id);
    let batch = db.batch(), n = 0;
    batch.set(ref, conv(x.b)); n++;
    for (const [sub, id, data] of x.docs) {
      if (n >= 400) { await batch.commit(); batch = db.batch(); n = 0; }
      batch.set(ref.collection(sub).doc(id), conv(data)); n++;
    }
    await batch.commit();
    if (x.slot) { (calendar[x.car.id] ||= {})[x.id] = x.slot; }
    // blokir pemesanan di level rules (sama seperti alur pengembalian di aplikasi), hanya untuk akun nyata bukan akun utama
    if (x.b.status === "penalty_due" && r.cust.real) {
      await db.collection("users").doc(r.cust.uid).update({ penaltyBlocked: true, penaltyBookingId: x.id, penaltyBlockedAt: Timestamp.now() }).catch(() => {});
    }
  }
  for (const [carId, slots] of Object.entries(calendar)) await db.collection("car_calendar").doc(carId).set({ slots, last: Object.keys(slots).pop() }, { merge: true });
  console.log(`\nSelesai: ${built.length} pesanan seed ditulis.`);
}
main().then(() => process.exit(0)).catch((e) => { console.error("GAGAL:", e.message); process.exit(1); });
