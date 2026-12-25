// Hapus pesanan yang masih punya FOTO ODOMETER (bookings/{id}/checkin/odometer).
// Form foto odometer sudah tidak ada di aplikasi, jadi dokumen ini sisa data lama.
//
//   node delete-odometer-bookings.js                 -> hanya DAFTAR pesanan yang kena (aman, tidak menghapus)
//   node delete-odometer-bookings.js --delete        -> hapus pesanan itu beserta semua subkoleksinya + slot kalendernya
//   node delete-odometer-bookings.js --photo-only    -> hapus HANYA dokumen foto odometer, pesanan tetap ada
//
// Selalu jalankan tanpa opsi dulu untuk melihat daftarnya.
const DELETE = process.argv.includes('--delete');
const PHOTO_ONLY = process.argv.includes('--photo-only');

const { initializeApp, cert } = require('firebase-admin/app');
const { getFirestore, FieldPath, FieldValue } = require('firebase-admin/firestore');
initializeApp({ credential: cert(require('./serviceAccountKey.json')) });
const db = getFirestore();

(async () => {
  const snap = await db.collection('bookings').get();
  const hits = [];
  for (const b of snap.docs) {
    // select() kosong: hanya cek keberadaan, tidak mengunduh isi foto
    const q = await b.ref.collection('checkin').where(FieldPath.documentId(), '==', 'odometer').select().get();
    if (!q.empty) hits.push(b);
  }
  console.log(`Dipindai ${snap.size} pesanan, ${hits.length} punya foto odometer:\n`);
  for (const b of hits) {
    console.log(`- ${b.id}  ${String(b.get('carName') || '').padEnd(32)} ${b.get('userName') || ''}  status=${b.get('status')}  ${b.get('pickupDate')} -> ${b.get('returnDate')}${b.get('seed') ? '  [seed]' : ''}`);
  }
  if (!hits.length || (!DELETE && !PHOTO_ONLY)) {
    if (hits.length) console.log('\n(daftar saja, belum ada yang dihapus. Tambahkan --delete atau --photo-only)');
    return;
  }
  for (const b of hits) {
    if (PHOTO_ONLY) {
      await b.ref.collection('checkin').doc('odometer').delete();
      console.log(`Foto odometer dihapus: ${b.id}`);
    } else {
      await db.recursiveDelete(b.ref);
      await db.collection('car_calendar').doc(String(b.get('carId')))
        .set({ slots: { [b.id]: FieldValue.delete() } }, { merge: true }).catch(() => {});
      console.log(`Pesanan dihapus: ${b.id}`);
    }
  }
  console.log(`\nSelesai: ${hits.length} ${PHOTO_ONLY ? 'foto odometer' : 'pesanan'} dihapus.`);
})().catch(e => { console.error(e); process.exit(1); });
