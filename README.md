# BloCam — Arka Plan Video Kayıt Uygulaması

Android 8.0–15+ (API 26–35) uyumlu, modern **Gece / Gündüz modu** tasarımlı, **lacivert vurgulu** arka plan video kayıt uygulaması.

## Öne Çıkan Özellikler ve İyileştirmeler
- **Modern Arayüz (Gece / Gündüz Modu):** Üst çubuktaki anahtarla anında koyu (mat stüdyo) ve açık tema geçişi, lacivert vurgu rengi, katlanabilir bölümler ve segmented pill butonlar.
- **Çoklu Kamera Seçimi:** Cihazdaki arka ana, ultra geniş, telefoto (uzak) ve ön kameralar otomatik algılanır (`CameraHelper`).
- **Cihaza Özel Çözünürlük / Piksel:** Seçilen kameranın desteklediği gerçek `MediaRecorder` çözünürlükleri `en-boy oranı (16:9 / 4:3)` ve `MP` bilgisiyle listelenir.
- **Xiaomi Yayık Video Düzeltmesi:** En-boy oranı korunarak (öncelikli `16:9`) uygun video boyutu seçilir; `SENSOR_ORIENTATION` ve ön/arka lens yönü hesaba katılarak doğru kayıt açısı atanır.
- **25 FPS Desteği:** FPS seçeneklerine `25 FPS` eklendi; kameranın desteklediği en uygun FPS aralığı otomatik seçilir.
- **Düzeltilmiş Zamanlı Otomatik Kayıt:** Android 12–15, Samsung ve Xiaomi (MIUI/HyperOS) uyumlu `AlarmManager.setAlarmClock()`, `WakeLock`, `BOOT_COMPLETED` desteği, anında saat güncellemesi ve ertesi gün yeniden planlama.
- **Düzenlenen Menü:** Ses kısma tuşu tetikleyici ayarları menüde alt bölüme (**Ses Tuşu & Sistem Ayarları**) taşındı.
- **Kayıt Konumu:** Videolar `Movies/BloCam` klasörüne kaydedilir.

## GitHub Üzerinden APK Alma
1. ZIP içindeki `BloCam` klasörünün içeriğini (`.github` klasörü dahil) GitHub deponuza yükleyin.
2. **Actions** sekmesinden **"Build BloCam APK"** iş akışını çalıştırın veya push sonrası otomatik tamamlanmasını bekleyin.
3. **Artifacts** bölümünden `BloCam-Debug-APK` dosyasını indirip telefonunuza kurun.

> **Not (Xiaomi / HyperOS Kullanıcıları):** Zamanlı kaydın ekran kapalıyken sorunsuz başlaması için uygulama ayarlarından **Pil Tasarrufu: Kısıtlama Yok** ve **Otomatik Başlatma** izinlerini açmanız önerilir.
