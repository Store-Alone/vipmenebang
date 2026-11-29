# AutoChop 1.3 (mode area ikut/kunci + tebang sambil jalan)

Build:
    gradle wrapper --gradle-version 9.2   # sekali saja, kalau belum ada gradlew
    ./gradlew build                       # Windows: gradlew.bat build
Hasil: build/libs/autochop-1.3.0.jar (bukan yang -sources)
(atau push ke GitHub, workflow "build" menghasilkan jar di Artifacts)

Pasang: taruh jar di folder mods bersama Fabric API 0.141.3+1.21.11.

Tombol (bisa diubah di Controls > AutoChop):
- Right Shift : buka menu
- R           : start / stop
- END         : panic (stop semua)

Menu: Start/Stop, Auto Makan, Auto Tanam, Mode Produktif, Hancurkan Daun, Stop jika bahaya,
radius Depan/Kiri/Kanan/Belakang (dihitung dari posisi & arah hadap saat START),
kehalusan kamera, ambang lapar. Pengaturan tersimpan di config/autochop.json.

Mode produktif: tebang -> langsung pohon berikutnya (daftar pohon di-scan sekali), daun penghalang
dihancurkan, lari saat jalan, lapar -> makan sampai kenyang -> lanjut tebang. Kecepatan menebang
tetap normal (vanilla).

## Baru di 1.3
- Mode area: "Ikuti Player" (area dihitung ulang dari posisi player) atau "Area TERKUNCI".
  Mode terkunci: isi Radius X / Radius Z di menu (maks 250), klik "Konfirmasi & kunci area" ->
  area dikunci di posisi player SAAT ITU dan tidak ikut player lagi (sampai "Lepas kunci area").
  Kalau START tanpa konfirmasi, area dikunci di posisi START. Area = (2*R+1) blok per sumbu.
- Tebang sambil jalan: tombol serang ditahan terus, batang bawah -> atas; setelah 2 batang bawah hancur
  sisa batang melayang, player jalan ke bawahnya sambil terus menebang (kamera tetap ke batang).
- Jalur diutamakan yang tidak merusak daun (daun cuma dihancurkan kalau tidak ada jalan lain).
- Menambang = tahan tombol serang (vanilla), hanya saat crosshair tepat di block target.
- Saat mencari pohon: tidak menebang, menunggu sampai ada pohon.
- Hanya chunk yang termuat (render distance) yang bisa dipindai.
- Mode terkunci: area dipindai sekali, rute pohon disusun sekali lalu ditebang berurutan; scan ulang hanya di akhir untuk memastikan area bersih.
- Pencarian jalur 2 tahap: tahap 1 melarang daun (cepat, tidak merusak daun), tahap 2 baru boleh lewat daun kalau tahap 1 gagal.
- Drop yang diambil bisa di-on/off per jenis di menu: Kayu, Bibit, Stick, Apel (tersimpan di config).

## Baru (menebang dekat + pillar)
- Posisi menebang menempel batang (selisih sekitar 1 blok). Setelah 2 batang bawah hancur, player masuk ke bawah batang yang melayang sambil terus menebang.
- Daun yang menghalangi langsung dihancurkan memakai cangkul (hoe) kalau ada (toggle "Cangkul untuk daun"). Jalur/posisi tanpa daun tetap diutamakan.
- Pillar (default MATI, toggle "Pillar"): kalau batang berikutnya tidak terjangkau, kamera menunduk, lompat, klik kanan di puncak lompatan (blok terpasang di bawah kaki), diulang N kali (default 3, slider 1-6). Blok yang dipakai: dirt / cobblestone / cobbled deepslate / netherrack dari inventory.
- Setelah pohon habis, pijakan dihancurkan dari atas ke bawah (shovel/pickaxe dipilih otomatis), lalu bloknya diambil lagi.
- Pillar bisa terdeteksi anti-cheat server (mirip scaffold/tower). Pakai di singleplayer atau server yang mengizinkan.
