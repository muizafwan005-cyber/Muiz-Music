# Muiz Music

Pemutar musik Android offline tanpa iklan. Target awal: Xiaomi Redmi Note 8 Pro.

## Fitur versi awal
- Memindai lagu lokal melalui Android MediaStore (memori internal dan media eksternal yang diindeks Android).
- Daftar lagu diurutkan berdasarkan judul.
- Memutar audio melalui AndroidX Media3 ExoPlayer.
- Playback berjalan melalui MediaSessionService agar dapat berlanjut saat aplikasi tidak di depan.
- Tidak ada permission INTERNET dan tidak ada SDK iklan.

## Build lewat GitHub Actions
1. Buat repository GitHub baru, misalnya `MuizMusic`.
2. Upload seluruh isi folder project ini ke root repository (jangan upload folder ZIP-nya sebagai satu file).
3. Buka tab **Actions**.
4. Pilih workflow **Build Muiz Music APK**.
5. Klik **Run workflow** atau lakukan push ke branch `main`.
6. Setelah selesai, buka hasil workflow dan unduh artifact `Muiz-Music-debug-apk`.
7. Ekstrak artifact, lalu install `app-debug.apk` di HP.

## Build lokal
Memerlukan JDK 17 dan Gradle 8.9 atau kompatibel:
```bash
gradle :app:assembleDebug
```
APK berada di:
`app/build/outputs/apk/debug/app-debug.apk`

## Catatan
- Saat pertama kali dibuka, izinkan akses musik/audio.
- Android 13+ menggunakan izin `READ_MEDIA_AUDIO`; Android 12 dan lebih lama menggunakan `READ_EXTERNAL_STORAGE`.
- Koleksi lagu mengikuti file audio yang sudah terdaftar di MediaStore. File baru biasanya muncul setelah Android memindai media; tutup-buka aplikasi atau buka ulang layar untuk memuat ulang.
- Versi ini adalah fondasi pemutar lokal: antarmuka daftar lagu dan pemutaran background dasar. Kontrol notifikasi/lock-screen lanjutan, pencarian, playlist, equalizer, album art, dan pengelolaan antrian dapat ditambahkan pada tahap berikutnya.
- Untuk rilis publik, buat signing key sendiri dan konfigurasi signing release. Jangan commit keystore atau password ke repository.


## Ikon aplikasi
Logo Muiz Music sudah dipasang sebagai launcher icon Android, termasuk ikon standar dan adaptive icon Android 8.0+. Manifest sudah menggunakan `android:icon` dan `android:roundIcon`.
