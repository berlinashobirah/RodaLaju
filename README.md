# RodaLaju Rental

**Sewa Mudah, Perjalanan Nyaman**

Aplikasi rental mobil berbasis Android (Kotlin) untuk Tugas Akhir/UAS Pemrograman Mobile. Customer dapat melihat armada, memesan, membayar, dan memantau pesanan. Admin mengelola mobil, pesanan, pengguna, driver, serah terima, pengembalian, denda, dan laporan. Data tersimpan di Firebase (Authentication dan Cloud Firestore, paket Spark/gratis).

> Nama usaha, kontak, dan data pada aplikasi ini fiktif untuk keperluan tugas.

## Fitur

**Customer**
- Splash, onboarding (4 slide), registrasi, login, dan lupa password lewat email
- Unggah foto KTP dan SIM A (tanpa SIM A, pemesanan hanya tersedia dengan sopir)
- Beranda dengan pemilih lokasi (manual atau GPS) dan kategori mobil, daftar mobil, chip cepat, filter, dan urutan
- Detail mobil, ulasan, dan favorit
- Form pemesanan dengan cek ketersediaan kalender, antar ke alamat (biaya per km), voucher, dan hitung biaya otomatis
- Pilih jaminan, pembayaran (Virtual Account BCA/Mandiri/BRI, QRIS, tunai) dengan unggah bukti
- Riwayat pesanan, detail pesanan, invoice PDF, kode QR booking, dan profil driver yang ditugaskan
- Pembatalan sesuai kebijakan, pembayaran denda, rating dan ulasan, notifikasi, serta syarat dan ketentuan

**Admin**
- Dashboard (ringkasan armada, pesanan, pendapatan, grafik)
- Kelola mobil (CRUD beserta foto), pesanan (verifikasi bukti bayar), pengguna (verifikasi KTP/SIM, blokir akun), dan driver
- Penugasan driver, serah terima (check-out) dengan checklist, foto, dan tanda tangan
- Pengembalian (check-in) dengan hitung denda otomatis: telat, BBM, kebersihan, kerusakan, kehilangan
- Verifikasi pelunasan denda, laporan (filter periode, ekspor CSV dan PDF), dan pengaturan tarif

**Driver** tidak memiliki akun login. Datanya dikelola admin, dan customer hanya melihat profil driver yang ditugaskan.

## Aturan Bisnis Singkat

- **Tanpa deposit.** Pembayaran awal hanya total sewa. Biaya tambahan ditagih setelah pengembalian.
- Sewa 1 sampai 30 hari (blok 24 jam), jam kembali sama dengan jam ambil.
- Pembayaran harus selesai dalam 24 jam, jika tidak pesanan kedaluwarsa.
- Jika ada denda belum lunas (status *Menunggu Pelunasan Denda*), penyewa tidak bisa membuat pesanan baru. Hal ini dijaga di aplikasi dan di Firestore Security Rules.
- Nilai tarif bawaan (dapat diubah admin di menu Laporan dan Tarif): sopir dalam kota Rp150.000/hari, sopir luar kota Rp250.000/hari, antar Rp20.000/km, tambahan luar kota lepas kunci 35%, toleransi telat 1 jam, denda Rp50.000/jam, BBM Rp20.000/strip.
- Voucher yang tersedia: `ROADTRIP25` (diskon 25%).

## Teknologi

| Kebutuhan | Pilihan |
| --- | --- |
| Bahasa | Kotlin (JDK 17) |
| SDK | minSdk 24, targetSdk dan compileSdk 34 |
| UI | XML layout dengan ViewBinding, Material Components |
| Arsitektur | Single Activity dengan Fragment, Repository ke Firestore, sebagian layar memakai ViewModel |
| Navigasi | Navigation Component (`nav_graph.xml`) dan BottomNavigationView |
| Database dan login | Firebase Authentication dan Cloud Firestore |
| Asinkron | Kotlin Coroutines |
| Gambar | Coil |
| QR dan PDF | ZXing, `PdfDocument` |
| Peta dan jarak | Leaflet di WebView (`assets/map`) dan routing OSRM, sehingga **butuh internet** |

Firebase Storage tidak dipakai (butuh paket Blaze). Foto disimpan sebagai Base64 di Firestore setelah dikompres. Cara ini cukup untuk tugas dan demo, bukan untuk data sungguhan.

## Menjalankan Aplikasi

### 1. Persiapan
- Android Studio versi terbaru (Koala atau lebih baru) dan JDK 17
- Emulator atau HP Android 7.0 (API 24) ke atas dengan koneksi internet

### 2. Ambil project
```
git clone https://github.com/berlinashobirah/RodaLaju.git
```
Buka foldernya di Android Studio (**File > Open**), lalu tunggu Gradle sync selesai. Gradle 8.7 diunduh otomatis lewat `gradle-wrapper.properties`.

### 3. Hubungkan ke Firebase
File `app/google-services.json` sudah ada di repo. Jika file itu tidak ada atau kamu ingin memakai project Firebase sendiri:

1. Buat project di [Firebase Console](https://console.firebase.google.com) dan tambahkan app Android dengan package `com.rodalaju.rental`.
2. Unduh `google-services.json` dan taruh di folder `app/` (sejajar `app/build.gradle.kts`). Tanpa file ini Gradle sync gagal.
3. Aktifkan **Authentication > Email/Password**.
4. Buat **Firestore Database**.
5. Salin isi `firebase/firestore.rules` ke **Firestore > Rules**, lalu **Publish** (ulangi setiap file ini berubah).

### 4. Isi data mobil (sekali saja)
Data 30 mobil beserta foto ada di `firebase/cars-seed.json` dan `firebase/car-photos/`. Impor ke Firestore dengan skrip:

1. Firebase Console > **Project settings > Service accounts > Generate new private key**.
2. Simpan hasilnya sebagai `firebase/serviceAccountKey.json`.
3. Jalankan:
   ```
   cd firebase
   npm install
   node import-cars.js
   ```

> **Penting:** `serviceAccountKey.json` adalah kunci admin Firebase. File ini **tidak disertakan di repo** (sudah ada di `.gitignore`) dan tidak boleh dibagikan.

### 5. Buat akun
1. Jalankan aplikasi, lalu daftar akun baru lewat layar **Daftar** (login memakai email, bukan nomor HP).
2. **Akun admin:** buka Firestore Console, pilih koleksi `users`, dokumen akun tersebut, ubah field `role` menjadi `admin`, lalu login ulang. Tab admin hanya dapat dipakai akun ber-role `admin`.
3. **Akun customer:** daftar seperti biasa, lalu unggah KTP dan SIM A. Admin memverifikasi dokumen dari menu Kelola Pengguna.

### 6. Data contoh untuk demo (opsional)
Skrip di folder `firebase/` (jalankan dengan `node <nama-file>`; baca komentar di bagian atas tiap file sebelum memakainya):

| Skrip | Fungsi |
| --- | --- |
| `import-cars.js` | Mengimpor 30 mobil dan fotonya ke Firestore |
| `seed-bookings.js` | Membuat pesanan contoh (opsi `--reset` untuk mengosongkan dulu) |
| `seed-driver-assign.js` | Membuat 5 pesanan "Dengan Sopir" yang menunggu penugasan driver (`--dry` untuk simulasi, `--clean` untuk menghapus) |
| `update-phones.js` | Menyeragamkan nomor telepon di Firestore untuk demo (`--dry` untuk simulasi) |
| `delete-odometer-bookings.js` | Membersihkan data lama berisi foto odometer |

## Alur Navigasi

Aplikasi memakai satu `MainActivity` dan semua layar berupa Fragment. Peta lengkapnya ada di `app/src/main/res/navigation/nav_graph.xml` (buka di Android Studio, tab **Design**, untuk melihat diagram).

```
Splash > Onboarding > Login <-> Register > Upload Dokumen > Beranda

Bottom nav customer: Beranda | Mobil | Pesanan | Favorit | Profil

Beranda/Mobil > Detail Mobil > Form Pemesanan > Jaminan > Pembayaran
              > Pesanan Berhasil > Detail Pesanan > Invoice | Profil Driver | Ulasan

Admin: Dashboard | Pesanan | Mobil | Driver | Laporan
  Pesanan > Tugaskan Driver > Serah Terima (Check-out) > Pengembalian (Check-in)
         > Verifikasi Denda > Selesai
```

Pindah layar dilakukan dengan `findNavController().navigate(R.id.action_...)`. Nama action ada di `nav_graph.xml`.

## Status Pesanan

`pending` (Menunggu Pembayaran) > `waiting_verification` > `confirmed` > `ongoing` (Berjalan) > `penalty_due` (Menunggu Pelunasan Denda, jika ada denda) > `completed`. Status lain: `rejected`, `cancelled`, `expired`.

## Struktur Project

```
app/src/main/java/com/rodalaju/rental/
  data/        model dan repository Firestore (Car, Booking, CheckIn, PricingPolicy, ...)
  ui/
    splash/ onboarding/ auth/ upload/
    home/ carlist/ detail/ booking/ orders/ favorites/ notifications/
    main/      MainActivity, Profile, Terms, MyDocuments
    admin/     dashboard, mobil, pesanan, driver, serah terima, pengembalian, laporan
    common/    Format, ImageCompressor, QrCode, DeviceLocation, PenaltyGate, ...
app/src/main/res/
  layouts/<fitur>/layout/   layout XML per fitur
  navigation/nav_graph.xml
  drawable-nodpi/           logo, foto, dan ilustrasi
app/src/main/assets/map/    Leaflet untuk peta dan jarak antar
firebase/                   rules, data contoh, dan skrip seed
```

### Layout per fitur
Layout dikelompokkan di `app/src/main/res/layouts/<fitur>/layout/` (diatur lewat `sourceSets` di `app/build.gradle.kts`). Untuk fitur baru, buat folder `layouts/<nama>/layout/` lalu daftarkan di `sourceSets`.

| Fitur | Folder layout | Isi utama |
| --- | --- | --- |
| splash | `layouts/splash/layout/` | splash, onboarding |
| auth | `layouts/auth/layout/` | login, register, upload dokumen |
| home | `layouts/home/layout/` | beranda, kartu mobil, pemilih lokasi |
| cars | `layouts/cars/layout/` | daftar mobil, filter |
| detail | `layouts/detail/layout/` | detail mobil, ulasan mobil |
| booking | `layouts/booking/layout/` | form pemesanan, jaminan, pembayaran, detail pesanan, invoice, ulasan, profil driver |
| main | `layouts/main/layout/` | activity utama, profil, favorit, pesanan, notifikasi, dokumen saya, syarat, dan seluruh layar admin |

## Data di Firestore (ringkas)

| Koleksi | Isi |
| --- | --- |
| `users/{uid}` | profil, role, status dokumen; subkoleksi `documents` (KTP/SIM Base64) dan `favorites` |
| `cars/{id}` | data mobil; subkoleksi `photos` (Base64) |
| `bookings/{id}` | pesanan; subkoleksi `payment`, `penalty_payment`, `handover`, `checkin`, `requests` |
| `car_calendar/{carId}` | rentang tanggal yang sudah terisi |
| `drivers/{id}` | profil publik driver; `private/info` (NIK, WhatsApp, rekening) hanya untuk admin |
| `reviews`, `announcements`, `settings/pricing` | ulasan, pengumuman admin, dan tarif yang dapat diubah admin |

## Aset Gambar

`res/drawable-nodpi/` berisi logo (`logo_mark.png`), foto (`car_fortuner.webp`, `car_innova_zenix.webp`, `photo_family.webp`, `photo_driver.webp`), serta `car_hrv_rs.png`, `promo_bg.png`, dan `avatar_user.png`. Foto armada yang tampil di aplikasi dimuat dari Firestore (hasil `import-cars.js`). Ikon antarmuka memakai vector drawable Material.

Font Plus Jakarta Sans (opsional): taruh file TTF di `res/font/`, lalu ganti `android:fontFamily` di `themes.xml`.

## Dokumentasi Lain

- **Manual Book:** panduan penggunaan aplikasi (dikumpulkan terpisah dalam format PDF).