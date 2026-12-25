# RodaLaju Rental (Android, Kotlin)

Disinkronkan dengan desain **RodaLaju** (zip `stitch_rodalaju_car_rental_app`).
Terhubung ke **Firebase** (Authentication dan Firestore, paket Spark/gratis). Katalog 30 armada ada di `data/CarCatalog.kt` dan jadi cadangan jika Firestore belum terisi.

## Menyiapkan Firebase (wajib sebelum Run)
1. Buat project di https://console.firebase.google.com, tambahkan app Android dengan package **`com.rodalaju.rental`**.
2. Download **`google-services.json`** dan taruh di folder `app/` (sejajar `app/build.gradle.kts`). Tanpa file ini Gradle sync gagal.
3. Aktifkan **Authentication -> Email/Password** dan buat **Firestore Database**. Storage tidak dipakai (butuh paket Blaze).
4. Salin isi `firebase/firestore.rules` ke Firestore -> Rules, lalu **Publish** (ulangi setiap file ini berubah).
5. Isi katalog mobil ke Firestore (sekali saja): daftar lewat aplikasi, di Firestore buka `users/{uid}` lalu ubah field `role` menjadi `admin`, kemudian login lagi. Saat koleksi `cars` masih kosong, login admin otomatis mengunggah 30 mobil.

Foto e-KTP/SIM dikompres (di bawah ~450 KB), diubah ke Base64, lalu disimpan di Firestore: `users/{uid}/documents/ktp` dan `.../sim`. Fotonya tampil di tab Profil. Cara ini untuk tugas/demo, bukan untuk data sungguhan.

Detail: login memakai **email** (bukan nomor HP). Tab "Admin" hanya bisa dipakai akun ber-role `admin`.

## Menjalankan
1. Android Studio (Koala/terbaru, JDK 17) -> **Open** folder `RodaLaju`.
2. Tunggu Gradle sync, lalu Run di emulator/HP (minSdk 24).

## Navigasi (Navigation Component)
Aplikasi memakai **satu Activity** (`MainActivity`) dan semua layar adalah **Fragment**.
Peta navigasinya ada di `app/src/main/res/navigation/nav_graph.xml`. Buka file itu di Android Studio lalu pilih tab **Design** untuk melihat diagram alurnya.

Splash -> Onboarding -> Login <-> Register -> Upload Dokumen -> Beranda
Tab bottom nav: Beranda | Mobil | Pesanan | Favorit | Profil
Beranda/Mobil -> Detail Mobil -> Form Pemesanan -> Pilih Jaminan -> Beranda

Berpindah layar dilakukan dengan `findNavController().navigate(R.id.action_...)`. Nama action ada di `nav_graph.xml`.

## Struktur layout (per fitur)
Layout dikelompokkan ke folder per fitur di `app/src/main/res/layouts/<fitur>/layout/`
(diatur lewat `sourceSets` di `app/build.gradle.kts`). Tambahkan fitur baru dengan membuat
folder `layouts/<nama>/layout/` lalu daftarkan di `sourceSets`.

| Fitur   | Folder layout                      | Isi (XML)                                                                 | Kotlin                                              |
|---------|------------------------------------|---------------------------------------------------------------------------|-----------------------------------------------------|
| main    | `res/layouts/main/layout/`         | `activity_main`, `fragment_profile`, `fragment_placeholder`               | `ui/main/` (MainActivity, ProfileFragment, PlaceholderFragment) |
| splash  | `res/layouts/splash/layout/`       | `fragment_splash`, `fragment_onboarding`                                  | `ui/splash/SplashFragment`, `ui/onboarding/OnboardingFragment` |
| auth    | `res/layouts/auth/layout/`         | `fragment_login`, `fragment_register`, `fragment_upload_document`         | `ui/auth/`, `ui/upload/UploadDocumentFragment`      |
| home    | `res/layouts/home/layout/`         | `fragment_home`, `item_car`, `item_category_chip`                         | `ui/home/` (HomeFragment, CarAdapter)               |
| cars    | `res/layouts/cars/layout/`         | `fragment_car_list`, `item_car_list`, `item_quick_chip`, `dialog_filter_cars` | `ui/carlist/`                                   |
| detail  | `res/layouts/detail/layout/`       | `fragment_car_detail`, `item_facility`                                    | `ui/detail/CarDetailFragment`                       |
| booking | `res/layouts/booking/layout/`      | `fragment_booking_form`, `fragment_guarantee`, `item_cost_row`            | `ui/booking/`                                       |

## Aset (drawable-nodpi, semua PNG)
- `logo_mark.png` dan ikon launcher: dari logo baru (`image.png`).
- `car_innova_zenix.png`, `car_fortuner.png`, `photo_family.png`, `photo_driver.png`: foto asli dari zip desain.
- `car_hrv_rs.png`, `promo_bg.png`, `avatar_user.png`: **placeholder**, ganti dengan gambar asli.

## Catatan
- Font Plus Jakarta Sans: taruh TTF di `res/font/`, lalu ganti `android:fontFamily` di `themes.xml`.
- Ikon kecil memakai vector drawable Material (bukan foto).
- Serah Terima (Check Out) admin: `ui/admin/HandoverFragment` + `layouts/main/layout/fragment_handover.xml`.
  Dibuka dari tombol "Serah Terima" di Dashboard / Kelola Pesanan. Data BAST tersimpan di
  `bookings/{id}/handover/*` (foto & tanda tangan Base64) dan status pesanan menjadi `ongoing`.
  Publish ulang `firebase/firestore.rules` setelah menambahkan fitur ini.
- Pengembalian (Check In) admin: `ui/admin/CheckInFragment` + `data/CheckIn.kt`. Denda dihitung otomatis
  (telat, selisih BBM, kerusakan, kebersihan, kehilangan) dan dipotong dari deposit bila ada.
  Hasil: status `completed` (lunas) atau `penalty_due` (ada kekurangan). Data di `bookings/{id}/checkin/*`.
- Pelunasan denda & pemblokiran sementara: saat check-in menghasilkan `penalty_due`, admin menandai
  `users/{uid}.penaltyBlocked = true`. Penyewa melihat tombol **Bayar Denda** di tab Pesanan / Detail Pesanan
  (layar `PaymentFragment` mode denda, bukti masuk ke `bookings/{id}/penalty_payment/*`). Selama denda belum
  lunas, semua pintu pemesanan (`ui/common/PenaltyGate.kt` + `firestore.rules`) ditolak. Admin memverifikasi lewat
  aksi **Verifikasi Denda** (`AdminRepository.verifyPenaltyPayment`): pesanan menjadi `completed` dan blokir dibuka.
- Gradle wrapper: Android Studio mengunduh Gradle 8.7 dari `gradle-wrapper.properties`.
- Kelola Driver (tab admin): `ui/admin/AdminDriversFragment` + `DriverFormSheet` + `data/DriverAdmin.kt`.
  Profil publik di `drivers/{id}`; NIK, nomor WhatsApp, dan rekening BCA di `drivers/{id}/private/info`
  (hanya admin, sudah dicakup rules yang ada). Status "Sedang Bertugas" dihitung dari pesanan ongoing /
  penalty_due; "Izin/Cuti" dari field `status` (`leave`).
