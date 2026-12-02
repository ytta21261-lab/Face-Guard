# FaceGuard

Aplikasi Android pribadi untuk mendeteksi siapa yang membuka HP-mu di luar jam
pemakaian normal yang kamu tentukan sendiri. Kalau wajah yang terdeteksi
**berbeda** dari wajah yang kamu daftarkan, aplikasi otomatis merekam video
(kamera depan + suara mikrofon) selama 5 menit sebagai bukti, lalu berhenti
sendiri.

## Cara build APK lewat GitHub Actions

1. Buat repo baru di GitHub (publik atau privat, bebas).
2. Upload semua isi folder ini ke repo tersebut (lewat web upload, atau
   `git init && git add . && git commit -m "init" && git push`).
3. Buka tab **Actions** di repo kamu → pilih workflow **"Build FaceGuard
   APK"** → klik **Run workflow**.
4. Tunggu sampai selesai (±5-10 menit), lalu buka hasil run tersebut dan
   unduh artifact **FaceGuard-debug-apk** di bagian bawah halaman.
5. Extract file zip-nya, di dalamnya ada `app-debug.apk`. Pindahkan ke HP
   dan install (aktifkan dulu "Izinkan install dari sumber tidak dikenal"
   di pengaturan HP kamu untuk file manager/browser yang kamu pakai).

Workflow ini juga otomatis jalan setiap kamu push ke branch `main`.

## Cara pakai di HP

1. Buka aplikasi FaceGuard, izinkan akses kamera.
2. Atur **Jam Mulai** dan **Jam Selesai** = rentang waktu kamu BIASA main HP
   (misal 07:00 - 22:00). Di luar rentang ini aplikasi akan memverifikasi
   wajah tiap kali layar dibuka.
3. Tekan **Daftarkan Wajahku**, posisikan wajahmu di tengah preview kamera,
   lalu tekan tombol capture. Ulangi di pencahayaan cukup terang sampai
   muncul "sudah terdaftar".
4. Tekan **Mulai Monitoring** dan berikan semua izin yang diminta (kamera,
   mikrofon, notifikasi).
5. Tekan **Matikan Optimasi Baterai** — ini WAJIB, kalau tidak Android akan
   mematikan service ini sendiri setelah beberapa saat/di malam hari.
6. Notifikasi permanen "FaceGuard aktif" akan selalu tampil selama
   monitoring berjalan.

Video bukti tersimpan di penyimpanan internal aplikasi, folder:
`Android/data/com.faceguard.app/files/FaceGuard/` (bisa dilihat lewat file
manager HP, atau sambungkan ke komputer).

## Yang perlu kamu tahu (batasan teknis & hukum)

- **Rekam layar asli tidak dipakai** di sini karena Android (14 ke atas)
  mewajibkan dialog izin setiap kali mulai rekam layar, yang pasti terlihat
  oleh siapa pun yang memegang HP. Sebagai gantinya, aplikasi merekam video
  dari **kamera depan** (wajah orangnya langsung kelihatan) + suara mic,
  yang justru bukti lebih kuat dan tidak butuh dialog izin.
- Notifikasi "FaceGuard aktif" akan selalu muncul selama service berjalan —
  ini aturan wajib dari Android untuk foreground service, tidak bisa
  disembunyikan total, meski bisa dibuat low-priority (sudah begitu di
  kode ini).
- Deteksi wajah pakai model ringan (FaceNet kecil). Akurasinya cukup untuk
  kebutuhan ini tapi bukan tingkat militer — kalau sering salah mendeteksi
  (false positive/negative), coba daftarkan ulang wajah di pencahayaan
  lebih baik, atau ubah nilai `MATCH_THRESHOLD` di `MonitorService.kt`
  (nilai lebih tinggi = lebih ketat).
- Merekam suara/video orang lain tanpa sepengetahuan mereka bisa punya
  konsekuensi hukum tergantung daerah tempat tinggalmu. Simpan rekaman
  sebagai bukti untuk dirimu sendiri, bukan untuk disebarluaskan.
- Pastikan battery optimization benar-benar dimatikan untuk aplikasi ini,
  kalau tidak Android bisa mematikan service saat HP idle lama (termasuk
  saat tengah malam, situasi yang justru ingin kamu tangkap).

## Struktur proyek

```
FaceGuard/
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/faceguard/app/
│       │   ├── MainActivity.kt       # setup jadwal & daftar wajah
│       │   ├── MonitorService.kt     # foreground service inti
│       │   ├── FaceEmbedder.kt       # wrapper TFLite facenet
│       │   ├── FaceUtils.kt          # deteksi & crop wajah (ML Kit)
│       │   ├── BootReceiver.kt       # auto-start setelah reboot
│       │   └── Prefs.kt              # penyimpanan pengaturan
│       ├── res/...
│       └── assets/facenet.tflite     # diunduh otomatis saat build CI
├── build.gradle.kts
├── settings.gradle.kts
└── .github/workflows/build.yml
```

## Kalau workflow gagal di step "Download face recognition model"

Beberapa kemungkinan: repo sumber model berubah struktur, atau rate-limit
GitHub. Solusinya manual:

1. Clone/download repo
   [shubham0204/OnDevice-Face-Recognition-Android](https://github.com/shubham0204/OnDevice-Face-Recognition-Android)
2. Cari file `facenet.tflite` di dalam `app/src/main/assets/`.
3. Taruh file tersebut ke `app/src/main/assets/facenet.tflite` di proyek
   FaceGuard ini, commit & push ulang — workflow akan pakai file itu kalau
   sudah ada di repo (langkah download akan gagal dengan aman kalau file
   sudah ada duluan, karena curl akan menimpa dengan hasil yang sama kalau
   URL masih valid, atau kamu bisa hapus step "Download..." dari
   `build.yml` kalau sudah menambahkan filenya sendiri).

## Ingin tingkatkan sendiri

- Buka proyek ini di Android Studio (File → Open) untuk debugging lebih
  nyaman dibanding lewat CI.
- Model wajah dan deteksi bisa diganti/ditingkatkan sesuai kebutuhan.
- Kalau mau, bisa ditambah: kirim notifikasi/upload rekaman otomatis ke
  cloud pribadi (mis. lewat email diam-diam ke dirimu sendiri) begitu
  selesai rekam, supaya rekaman tidak hilang kalau HP-nya kemudian
  direset/wajah terdeteksi oleh pemegangnya.
