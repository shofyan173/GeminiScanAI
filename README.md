# GeminiScanAI

Aplikasi Android untuk memindai soal melalui kamera atau galeri, lalu meminta Gemini membaca gambar dan memberikan jawaban beserta penjelasan dalam Bahasa Indonesia.

## Fitur awal
- Foto soal melalui kamera atau pilih gambar dari galeri.
- Analisis soal berbagai mata pelajaran: matematika, sains, sejarah, geografi, bahasa, dan lainnya.
- Jawaban disertai penjelasan langkah demi langkah.
- API key Gemini milik pengguna sendiri.
- API key disimpan secara terenkripsi di perangkat menggunakan AndroidX Security Crypto.
- Pilihan model dimulai dari Gemini 3.5, dilanjutkan model lebih baru.
- Uji koneksi API dan model dari halaman pengaturan.

## Model Gemini
Pilihan awal mencakup:
- `gemini-3.5-flash`
- `gemini-3.5-flash-lite`
- `gemini-3.6-flash`
- `gemini-3.8-flash`
- `gemini-4-hydrogen`

Catatan: Google dapat mengalihkan atau menghentikan model tertentu. Aplikasi menyediakan tes koneksi agar pengguna dapat mengetahui apakah model dan API key masih dapat digunakan. Periksa daftar model resmi Gemini API sebelum rilis.

## Mendapatkan API key
1. Buka Google AI Studio: https://aistudio.google.com/app/apikey
2. Buat API key milik sendiri.
3. Buka aplikasi → Pengaturan API Gemini.
4. Tempel API key, pilih model, lalu tes koneksi.

Jangan membagikan API key kepada orang lain. Jangan memasukkan API key ke source code atau commit GitHub.

## Build lokal
Persyaratan: JDK 17, Android SDK 35, Gradle 8.9.

```bash
gradle assembleDebug
```

APK debug: `app/build/outputs/apk/debug/app-debug.apk`

## Build otomatis
GitHub Actions akan menjalankan build saat ada push ke branch `main`, pull request, atau dijalankan manual. APK tersedia sebagai artifact bernama `GeminiScanAI-debug` pada halaman Actions.

## Status
Versi awal / fondasi MVP. Build dan uji pada perangkat Android diperlukan sebelum distribusi. API Gemini memerlukan koneksi internet; biaya dan kuota mengikuti akun serta ketentuan Google.
