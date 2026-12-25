// Impor firebase/cars-seed.json ke Firestore (koleksi "cars"). Hanya perlu dijalankan sekali.
//
// Cara pakai:
//   1. Firebase Console > Project settings > Service accounts > "Generate new private key"
//      simpan sebagai firebase/serviceAccountKey.json (JANGAN dibagikan / di-commit).
//   2. cd firebase && npm install firebase-admin
//   3. node import-cars.js
//
// Dokumen yang sudah ada dengan id yang sama akan ditimpa; field lain dan koleksi lain tidak disentuh.
const fs = require('fs');
const path = require('path');
const { initializeApp, cert } = require('firebase-admin/app');
const { getFirestore } = require('firebase-admin/firestore');
const cars = require('./cars-seed.json');

initializeApp({ credential: cert(require('./serviceAccountKey.json')) });
const db = getFirestore();

// Foto dari firebase/car-photos disimpan sebagai Base64, sama seperti e-KTP/SIM.
const b64 = name => fs.readFileSync(path.join(__dirname, 'car-photos', name)).toString('base64');

(async () => {
  for (const c of cars) {
    const ref = db.collection('cars').doc(String(c.id));
    const batch = db.batch();
    const { image, ...data } = c;
    batch.set(ref, { ...data, thumb: b64(`${c.id}_thumb.jpg`) });
    for (let n = 0; n < 6; n++) {
      const file = `${c.id}_${n}.jpg`;
      const photo = ref.collection('photos').doc(String(n));
      if (fs.existsSync(path.join(__dirname, 'car-photos', file))) batch.set(photo, { data: b64(file) });
      else batch.delete(photo);
    }
    await batch.commit();
    console.log(`OK ${c.id} ${c.name}`);
  }
  console.log(`Selesai: ${cars.length} mobil beserta fotonya diunggah.`);
})().catch(e => { console.error(e); process.exit(1); });
