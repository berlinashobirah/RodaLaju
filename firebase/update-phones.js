// Ganti SEMUA nomor telepon/WhatsApp di Firestore menjadi satu nomor (untuk demo).
//
//   node update-phones.js --dry     -> hanya tampilkan apa yang akan diubah
//   node update-phones.js           -> ubah beneran
//
// Yang diubah (field bernama phone / driverPhone / customerPhone / whatsapp / telp / noHp / hp):
//   users/{uid}.phone                    -> nomor penyewa & admin (dipakai "Chat penyewa" di admin)
//   drivers/{id}/private/info.phone      -> nomor driver (dipakai WhatsApp saat tugaskan driver)
//   bookings/{id}.driverPhone            -> salinan nomor driver di pesanan (tombol Hubungi driver)
// Subkoleksi berat (handover, checkin, photos, documents) dilewati.
// drivers/{id}/private/info yang belum punya nomor akan diisi juga, supaya WA ke driver selalu jalan.
const NEW_PHONE = '083122662986';
const DRY = process.argv.includes('--dry');
const KEY = /^(phone|driverphone|customerphone|whatsapp|wa|nohp|telp|telepon|hp)$/i;
const SKIP = new Set(['handover', 'checkin', 'photos', 'documents']);

const { initializeApp, cert } = require('firebase-admin/app');
const { getFirestore } = require('firebase-admin/firestore');
initializeApp({ credential: cert(require('./serviceAccountKey.json')) });
const db = getFirestore();

let changed = 0, scanned = 0;

async function walk(colRef) {
  const snap = await colRef.get();
  for (const doc of snap.docs) {
    scanned++;
    const upd = {};
    for (const [k, v] of Object.entries(doc.data())) {
      if (KEY.test(k) && typeof v === 'string' && v.trim() && v !== NEW_PHONE) upd[k] = NEW_PHONE;
    }
    // sopir: pastikan nomor privat selalu ada
    const isDriverPrivate = colRef.path.endsWith('/private') && colRef.path.startsWith('drivers/');
    if (isDriverPrivate && !upd.phone && doc.get('phone') !== NEW_PHONE) upd.phone = NEW_PHONE;

    if (Object.keys(upd).length) {
      changed++;
      console.log(`${DRY ? '[dry] ' : ''}${doc.ref.path}: ${Object.entries(upd).map(([k]) => `${k}: ${JSON.stringify(doc.get(k) ?? null)}`).join(', ')} -> ${NEW_PHONE}`);
      if (!DRY) await doc.ref.set(upd, { merge: true });
    }
    for (const sub of await doc.ref.listCollections()) {
      if (!SKIP.has(sub.id)) await walk(sub);
    }
  }
}

(async () => {
  // drivers yang belum punya dokumen private/info -> buat
  const ds = await db.collection('drivers').get();
  for (const d of ds.docs) {
    const p = d.ref.collection('private').doc('info');
    if (!(await p.get()).exists) {
      changed++;
      console.log(`${DRY ? '[dry] ' : ''}${p.path}: (belum ada) -> phone ${NEW_PHONE}`);
      if (!DRY) await p.set({ phone: NEW_PHONE }, { merge: true });
    }
  }
  for (const col of await db.listCollections()) await walk(col);
  console.log(`\n${DRY ? '(dry run) ' : ''}Selesai: ${scanned} dokumen dipindai, ${changed} diubah ke ${NEW_PHONE}.`);
})().catch(e => { console.error(e); process.exit(1); });
