# Video Küçültücü

Telefondaki bütün videoları büyükten küçüğe sıralayan, uygulama içinde oynatan ve küçülten Android uygulaması.

## Kurulum

1. Telefonda [son sürümün APK'sını indir](https://github.com/YuerErg/video_sikistirici/releases/latest/download/VideoKucultucu.apk).
2. İndirilen dosyaya dokun. Android sorarsa tarayıcıya "bilinmeyen uygulama yükleme" izni ver.
3. Yeni sürüm çıktığında aynı bağlantıdan indirip üstüne kur; silmek gerekmez.

Android 8.0 ve üstü gerekir.

## Seçenekler

| Seçenek | Ne yapar |
|---|---|
| WhatsApp'a uygun | Dosyayı 100 MB ya da 64 MB altına indirir (H.264). Çözünürlük videonun uzunluğuna göre seçilir, en fazla 720p. |
| 720p | Kısa kenarı 720 piksele indirir (H.264). |
| Kalite kayıpsız | Çözünürlük ve kare hızı aynı kalır, H.265 ile yeniden kodlanır. Fark gözle seçilmez ama işlem matematiksel olarak kayıpsız değildir. |
| En iyi sıkıştırma | Çözünürlük ve kare hızı aynı kalır; FFmpeg içindeki x265 ile işlemcide, sabit kalitede (CRF 22) kodlanır. Kalite/boyut oranı en iyisidir ama diğerlerinden kat kat yavaştır. 64 bit telefon gerekir. |
| Sadece sesi çıkar | Sesi M4A olarak kaydeder. Ses AAC ise yeniden kodlanmadan kopyalanır. |

- Küçültülen videolar `Movies/VideoKucultucu`, sesler `Music/VideoKucultucu` klasörüne kaydedilir.
- Küçültülen dosyalar "Küçültülenler" sekmesinde listelenir, ana taramada gösterilmez.
- Orijinal video kendiliğinden silinmez. İşlem bitince çıkan "Orijinali sil" düğmesi, yeni dosyanın sağlam olduğunu denetler ve onay ister; silme kalıcıdır.
- Yeni dosya orijinalden küçük çıkmazsa kaydedilmez.
- Uygulamanın internet izni yoktur; videolar telefondan çıkmaz.

## Derleme

- `main` dalına her gönderimde GitHub Actions APK'yı derler ve Releases bölümünde yayınlar.
- "Emülatörde test" iş akışı elle başlatılır; Android 14 ve Android 9 emülatörlerinde gerçek videoları küçültür.

`app/sideload.keystore` herkese açık bir imza anahtarıdır; yalnızca yeni sürümün eskisinin üstüne kurulabilmesi içindir. Uygulama mağazaya yüklenecekse gizli bir anahtar kullanılmalıdır.

`native/derle.sh`, FFmpeg ve x265'i resmî kaynak kodlarından derler; sonuç GitHub Actions önbelleğinde tutulur.

## Lisanslar

Uygulama [FFmpeg](https://github.com/FFmpeg/FFmpeg) (n9.0.3) ve [x265](https://github.com/Multicorewareinc/x265) (4.4) programlarını GPL kapsamında içerir (`licenses/GPL-2.0.txt`). Derleme betiği ve kaynak sürümleri `native/derle.sh` içindedir.

Yazı tipi: Manrope (SIL Open Font License, `licenses/Manrope-OFL.txt`).
