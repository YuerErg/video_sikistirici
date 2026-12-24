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
| Paylaşmaya Hazırla | Videoyu 100 MB altına indirir (H.264, telefonun donanımı). Kısa örnekleri birkaç çözünürlük ve kare hızında kodlayıp orijinalle karşılaştırır (SSIM), en yakın olanı kullanır. Telefon destekliyorsa HDR video HDR kalır (H.265). Çok uzun videoyu 100 MB altında parçalara böler. Zaten 100 MB altındaysa orijinali olduğu gibi paylaşır. |
| En iyi sıkıştırma: 1080p / Kaynak | FFmpeg içindeki x265 ile işlemcide, sabit kalitede (CRF 22, slow) kodlar. Videolar sıraya girer ve hemen başlar; ekran kapalıyken de sürer. 64 bit telefon gerekir. |
| Sadece sesi çıkar | Sesi M4A olarak kaydeder. Ses AAC ise yeniden kodlanmadan kopyalanır, değilse 256 kb/sn AAC yapılır. |

## Sıra

- Ana listede bir videoya basılı tutunca toplu seçim açılır. Bekleyenler sürüklenerek sıralanır.
- Sıra çalışırken eklenen videolar sona gelir. Duraklatılmış sıraya video eklemek sırayı yeniden başlatır; yeni video yarım kalanın hemen arkasına girer.
- Şarjda değilken pil %20'ye inince sıra durur, şarja takılınca kaldığı yerden sürer.
- Paylaşım ya da ses işi istenince sıra o iş bitene kadar bekler.
- Telefon yeniden başlarsa sıra kaybolmaz; devam etmek için bildirimle izin istenir, yarım kalan video baştan başlar.

## Dosyalar
- Küçültülen videolar `Movies/VideoKucultucu`, sesler `Music/VideoKucultucu` klasörüne kaydedilir.
- Küçültülen dosyalar "Küçültülenler" sekmesinde listelenir, ana taramada gösterilmez.
- Orijinal video kendiliğinden silinmez. "En iyi sıkıştırma" bitince tek tek ya da toplu silinebilir; önce yeni dosyanın sağlam olduğu denetlenir ve onay istenir. Silme kalıcıdır.
- Paylaşım videolarında orijinali silme seçeneği yoktur; paylaşıldıktan sonra yalnızca sıkıştırılmış dosyanın silinmesi önerilir.
- Yeni dosya orijinalden küçük çıkmazsa kaydedilmez.
- Uygulamanın internet izni yoktur; videolar telefondan çıkmaz.

## Derleme

- `main` dalına her gönderimde GitHub Actions APK'yı derler ve Releases bölümünde yayınlar.
- "Emülatörde test" iş akışı `gelistirme` dalına gönderimde çalışır; Android 14 emülatöründe gerçek videoları küçültür.

`app/sideload.keystore` herkese açık bir imza anahtarıdır; yalnızca yeni sürümün eskisinin üstüne kurulabilmesi içindir. Uygulama mağazaya yüklenecekse gizli bir anahtar kullanılmalıdır.

`native/derle.sh`, FFmpeg ve x265'i resmî kaynak kodlarından derler; sonuç GitHub Actions önbelleğinde tutulur.

## Lisanslar

Uygulama [FFmpeg](https://github.com/FFmpeg/FFmpeg) (n9.0.3) ve [x265](https://github.com/Multicorewareinc/x265) (4.4) programlarını GPL kapsamında içerir (`licenses/GPL-2.0.txt`). Derleme betiği ve kaynak sürümleri `native/derle.sh` içindedir.

Yazı tipi: Manrope (SIL Open Font License, `licenses/Manrope-OFL.txt`).
