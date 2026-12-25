// Seed 5 pesanan "Dengan Supir" yang SUDAH DIBAYAR (confirmed) tetapi BELUM ada driver,
// supaya muncul di antrean admin "Tugaskan Driver" (status confirmed + selfDrive=false + tanpa driverName).
//
//   node seed-driver-assign.js          -> tulis 5 pesanan (id DR0001seed .. DR0005seed)
//   node seed-driver-assign.js --dry    -> tampilkan rencana saja
//   node seed-driver-assign.js --clean  -> hapus 5 pesanan ini (beserta slot kalendernya)
//
// Aman dijalankan ulang: id tetap, jadi hanya menimpa pesanan ini (driver yang sudah ditugaskan di-reset).
// Tanggal dihitung dari SEKARANG (WIB). Menimpa field seed == true sehingga ikut terhapus oleh seed-bookings.js --clean.
const DRY = process.argv.includes('--dry');
const CLEAN = process.argv.includes('--clean');

const P = { driverIn: 150000, driverOut: 250000, perKm: 20000 };
const WIB_MS = 7 * 3600 * 1000, H = 3600 * 1000, D = 24 * H, NOW = Date.now();
const pad = n => String(n).padStart(2, '0');
const round15 = ms => Math.round(ms / 900000) * 900000;
function wib(ms) {
  const d = new Date(ms + WIB_MS);
  return { date: `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())}`, time: `${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())}` };
}

// at = jam ambil dari sekarang (jam); out = luar kota; deliver = diantar ke alamat
const SCEN = [
  { n: 1, car: 3, at: +20, days: 2, deliver: false, out: false, guarantee: 'KTP_SIM', pay: 'va_bca', note: 'Dalam kota, ambil di pool (besok)' },
  { n: 2, car: 5, at: +30, days: 1, deliver: true, out: false, km: 5.2, addr: 'Jl. Kebon Jeruk Raya No. 15, Jakarta Barat', lat: -6.1925, lng: 106.7676, route: 'Via Jl. Panjang', min: 19, guarantee: 'KTP_SIM', pay: 'qris', note: 'Dalam kota + diantar ke alamat' },
  { n: 3, car: 8, at: +72, days: 3, deliver: false, out: true, voucher: 'ROADTRIP25', guarantee: 'KTP_SIM', pay: 'va_mandiri', note: 'Luar kota + voucher (tarif driver luar kota)' },
  { n: 4, car: 9, at: +96, days: 2, deliver: true, out: false, km: 9.8, addr: 'Perumahan Grand Wisata Blok AA No. 7, Bekasi', lat: -6.3076, lng: 107.0498, route: 'Via Tol Jakarta-Cikampek', min: 33, guarantee: 'CORPORATE', pay: 'va_bri', note: 'Diantar, jaminan perusahaan' },
  { n: 5, car: 11, at: +5, days: 1, deliver: false, out: false, guarantee: 'KTP_SIM', pay: 'cash', note: 'MENDESAK: ambil ±5 jam lagi' }
];

const cars = require('./cars-seed.json');
const carById = id => cars.find(c => c.id === id);
const FALLBACK = [
  { uid: 'seed_user_1', name: 'Andi Pratama' }, { uid: 'seed_user_2', name: 'Siti Rahmawati' },
  { uid: 'seed_user_3', name: 'Budi Santoso' }, { uid: 'seed_user_4', name: 'Dewi Lestari' }
];
const PLATES = ['B 1122 DRV', 'B 2233 DRV', 'B 3344 DRV', 'B 4455 DRV', 'B 5566 DRV'];
const COLORS = ['Putih', 'Hitam', 'Silver', 'Abu-abu', 'Putih'];

// sama dengan PaymentInfo.vaNumber di aplikasi
const BANKS = { va_bca: ['BCA', '8277'], va_mandiri: ['MDR', '8910'], va_bri: ['BRI', '1029'] };
function vaNumber(key, id) {
  const b = BANKS[key]; if (!b) return null;
  let h = 1125899906842597n;
  for (const ch of id + b[0]) h = BigInt.asIntN(64, 31n * h + BigInt(ch.charCodeAt(0)));
  const m = ((h % 1000000000000n) + 1000000000000n) % 1000000000000n;
  return b[1] + m.toString().padStart(12, '0');
}
const orderCode = (id, ms) => `RNT-${wib(ms).date.replace(/-/g, '')}-${id.slice(0, 6).toUpperCase()}`;

function build(s, idx, customers) {
  const car = carById(s.car), id = `DR${String(s.n).padStart(4, '0')}seed`;
  const cust = customers[idx % customers.length];
  const pickupMs = round15(NOW + s.at * H), returnMs = pickupMs + s.days * D;
  const pk = wib(pickupMs), rt = wib(returnMs);
  const rent = car.pricePerDay * s.days;
  const driverFee = (s.out ? P.driverOut : P.driverIn) * s.days;
  const deliveryFee = s.deliver ? Math.max(1, Math.ceil(s.km)) * P.perKm : 0;
  const discount = s.voucher ? Math.floor((rent + driverFee + deliveryFee) * 25 / 100) : 0;
  const total = rent + driverFee + deliveryFee - discount;
  const createdMs = NOW - (2 + idx) * H;              // dibuat beberapa jam lalu
  const booking = {
    seed: true, seedNote: s.note,
    userId: cust.uid, userName: cust.name,
    carId: s.car, carName: car.name, plate: PLATES[idx], carColor: COLORS[idx],
    pickupDate: pk.date, returnDate: rt.date, pickupTime: pk.time, returnTime: pk.time,
    days: s.days, selfDrive: false, deliverToAddress: s.deliver,
    address: s.deliver ? s.addr : (car.location || ''),
    outOfTown: !!s.out, voucher: s.voucher || null, guarantee: s.guarantee,
    pricePerDay: car.pricePerDay,
    deliveryKm: s.deliver ? s.km : null, destLat: s.deliver ? s.lat : null, destLng: s.deliver ? s.lng : null,
    deliveryRoute: s.deliver ? s.route : null, deliveryMinutes: s.deliver ? s.min : null,
    rent, driverFee, outOfTownFee: 0, deliveryFee, discount, total,
    status: 'confirmed', createdAt: new Date(createdMs), paymentVerifiedAt: new Date(createdMs + H)
    // sengaja TANPA driverId / driverName / driverPhone
  };
  const payment = {
    userId: cust.uid, method: s.pay, amount: total, orderCode: orderCode(id, createdMs),
    vaNumber: vaNumber(s.pay, id), hasProof: false, status: 'verified', submittedAt: new Date(createdMs + 30 * 60000)
  };
  return { id, booking, payment, slot: { from: pk.date, to: rt.date, userId: cust.uid, holdUntil: 0 } };
}

(async () => {
  let db = null, Timestamp, FieldValue;
  if (!DRY) {
    const { initializeApp, cert } = require('firebase-admin/app');
    const f = require('firebase-admin/firestore');
    Timestamp = f.Timestamp; FieldValue = f.FieldValue;
    initializeApp({ credential: cert(require('./serviceAccountKey.json')) });
    db = f.getFirestore();
  }

  if (CLEAN) {
    for (const s of SCEN) {
      const id = `DR${String(s.n).padStart(4, '0')}seed`;
      await db.recursiveDelete(db.collection('bookings').doc(id));
      await db.collection('car_calendar').doc(String(s.car)).set({ slots: { [id]: FieldValue.delete() } }, { merge: true }).catch(() => {});
      console.log(`Dihapus ${id}`);
    }
    return;
  }

  let customers = FALLBACK;
  if (db) {
    const us = await db.collection('users').get();
    const real = us.docs.filter(d => (d.get('role') || 'customer') === 'customer' && d.get('name')).map(d => ({ uid: d.id, name: d.get('name') }));
    if (real.length) customers = real;
  }

  for (const [i, s] of SCEN.entries()) {
    const p = build(s, i, customers), b = p.booking;
    console.log(`#${s.n} ${p.id}  ${b.carName.slice(0, 28).padEnd(28)} ${b.pickupDate} ${b.pickupTime} -> ${b.returnDate}  ${b.days}h  ${b.outOfTown ? 'luar kota' : 'dalam kota'}${b.deliverToAddress ? ' +antar' : ''}  Rp${b.total.toLocaleString('id-ID')}  [${s.note}]`);
    if (DRY) continue;
    const ts = v => (v instanceof Date ? Timestamp.fromDate(v) : v);
    const tsAll = o => Object.fromEntries(Object.entries(o).map(([k, v]) => [k, ts(v)]));
    const ref = db.collection('bookings').doc(p.id);
    await db.recursiveDelete(ref);                          // reset total (hapus driver lama bila sudah pernah ditugaskan)
    const batch = db.batch();
    batch.set(ref, tsAll(b));
    batch.set(ref.collection('payment').doc('info'), tsAll(p.payment));
    await batch.commit();
    await db.collection('car_calendar').doc(String(b.carId)).set({ slots: { [p.id]: p.slot }, last: p.id }, { merge: true });
  }
  console.log(DRY ? '\n(dry run: tidak ada yang ditulis)' : '\nSelesai: 5 pesanan menunggu penugasan driver.');
})().catch(e => { console.error(e); process.exit(1); });
