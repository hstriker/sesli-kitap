# Durum (devir notu)

Son güncelleme: 16 Kasım 2026, kurulum oturumu. Son başarılı derleme: `e0688de` (Release "Son sürüm").

## Emre'nin denediği / geri bildirimleri

- 1. aşama (Drive'dan kitaplık) çalışıyor; kitaplar listeleniyor, klasör görünümü istendi ve yapıldı.
- Kitap açma ve okuma çalıştı (Dune ekran görüntüsü: cümle vurgusu, "Dr." kısaltması doğru).
- Telefon TTS (Google Konuşma Hizmetleri zaten yüklü) **çok robotik** bulundu → Google WaveNet doğal ses yazıldı (henüz kurulmadı).
- Eskiden: her açılışta tüm Drive'ı tarama (düzeltildi), internet izni eksikti (düzeltildi), aynı kitabın çift indirilmesi hatası (düzeltildi), akıcılık (release derleme ile düzeltildi; Emre doğrulamadı).

## Yazılan ama telefonda HİÇ denenmemiş özellikler (toplu deneme bekliyor)

Kalan süre, "kaçırdım", uyku sönme + sallayınca uzatma, diyaloglarda farklı ses, seriler + sıradaki kitap,
raflar, yıllık hedef/yıl özeti, alıntılar + TDK anlamı, PDF, Wi-Fi'da önceden hazırlama, MP3 dışa aktarma,
"Nerede kalmıştık?" (Gemini), Drive yedekleme + eşitleme, widget, Android Auto, web sürümü, doğal ses (WaveNet).
Veritabanı göçleri (1→2→3) gerçek veriyle denenmedi. İlk açılışta ayrıştırıcı sürümü 2 olduğu için kitaplar bir kez yeniden taranır.

## Emre'nin yapacakları (sırayla) — ayrıntı: `docs/KURULUM-ADIMLARI.md`

1. [x] Yeni APK'yı kur, uygulamanın açıldığını ve kitaplığın durduğunu doğrula (göç sorunsuz mu?)
2. [ ] **ATLANDI — A) Doğal ses**: Türkiye'de kart eklerken Google 1.500 TL tek seferlik ön ödeme istiyor; Emre ödemeyi REDDETTİ ("ücretsiz demiştin"). Ücretsiz alternatif bul (ör. telefona daha iyi TTS motoru). Eski plan:: faturalandırma (kart), Cloud Text-to-Speech API'yi aç, `cloud-platform` iznini ekle, 1 $ bütçe uyarısı → telefonda Ayarlar → Doğal ses → Google'a bağlan
3. [x] **B) Yedekleme** (izin eklendi, telefonda "Yedeklendi ✓"): `drive.appdata` iznini ekle → telefonda otomatik yedeği aç, "Şimdi yedekle"
4. [x] **C) Gemini** (Default Gemini Project'te anahtar, telefona girildi; özellik henüz denenmedi): aistudio.google.com/apikey → anahtar → Ayarlar → Yapay zekâ özeti
5. [x] **D) Android Auto** (Bilinmeyen kaynaklar açıldı; arabada denenmedi): geliştirici ayarları → Bilinmeyen kaynaklar
6. [x] **E) Web** (Firebase + Hosting açık, secret eklendi, Web istemcisi "Web client 1", Client ID `web/config.js`'te): Firebase'i projeye ekle, Hosting'i aç, hizmet hesabı JSON → GitHub secret `FIREBASE_SERVICE_ACCOUNT`, Web OAuth istemcisi (origin `https://sesli-kitap-514818.web.app`) → **Client ID'yi Claude'a ver** → Claude `web/config.js`'e yazar
7. [ ] Toplu deneme; sorunlar için Ayarlar → Tanı kaydı → Kopyala

## 13 Aralık 2026: "doğal ses gitti" şikâyeti

- Tanı kaydı: Gemini sesi (gemini-3.8-flash-tts) ÇALIŞIYOR. Sorunlar: (1) ilk parça ~40 sn sürüyor ve 112 karakterlik
  bölüm başlığı parçası 56 sn ses (çoğu sessizlik) üretti → "ses yok" hissi; (2) Emre "Doğal ses (Google WaveNet)"
  anahtarını açmış → Cloud TTS kapalı (403) → robotik telefon sesi.
- Düzeltme: WaveNet anahtarları kaldırıldı (voiceMode "cloud" → açılışta "gemini"), 300 karakterden kısa parçalar
  telefon sesiyle (biriktirme de istemez), Gemini sesinde uzun sessizlikler kısaltılıyor (`compressSilence`),
  okuyucuda "Gemini sesi hazırlanıyor…" şeridi. Telefonda doğrulanmadı.
- İkinci kayıt: asıl sorun 400 "Multi-speaker generation requests must specify speech_metadata.speaker for each text
  part" — diyalog sesi açıkken gemini-3.8-flash-tts iki sesli isteğin eski biçimini reddediyor. Düzeltme: reddedilince
  aynı model tek sesle (etiketler silinerek) denenir (`synthesizeRetrying`, `noMultiSpeaker`); SocketException'da bir
  kez yeniden dener. 3.8'de diyalog sesi için yeni biçim (speech_metadata.speaker) henüz yazılmadı — belgesi doğrulanınca.
- "Bir yere geçince 2 dk bekliyor": parçalar ~8000 karakter, Gemini ~45 karakter/sn üretiyor (dinleme ~15). Düzeltme:
  hazır olmayan yerde başlarken parça 700 → 2000 → 6000 karakter (`GeminiAudio.warmupEnds`, Player.fillGroups);
  her geçiş 2-3 istek fazla harcar (Emre'ye söylendi). Telefonda doğrulanmadı.

## Gemini sesi (16 Kasım 2026)

- Emre Gemini TTS sesini çok beğendi ("tam aradığım ses"); WaveNet yerine bu kullanılacak (ücretsiz AI Studio anahtarı).
- `voiceMode = "gemini"` → `GeminiTtsEngine` (GroupSpeechEngine): Player cümleleri ~2000-3200 karakterlik paragraf
  parçalarına böler (`groupEnds`, sabit sınırlar → önbellek `files/ses-gemini` tutar), bir parça önceden hazırlanır,
  cümle vurgusu süreye orantılı tahmin. 429 → günlük ise Pasifik gece yarısına kadar telefon sesine düşer.
- AI Studio → Rate Limit'te görüldü: model **Gemini 3.8 Flash TTS**, ücretsiz: **3 RPM, 10K TPM, 10 RPD**.
  Bu yüzden parça 5000-6500 karakter (~5-7 dk), istekler sırayla (Mutex); günde ~50-60 dk Gemini sesi beklenir.
  Kalan sınır Ayarlar → Gemini sesi ve okuyucu ses ayarlarında (`GeminiTts.quotaSummary`).
- Model sırası: 3.8 Flash → 3.8 Flash-Lite → diğer TTS (her biri ayrı 10 RPD; 0 sınırlılar atlanır) → telefon sesi.
  Emre Flash-Lite'ı da "çok iyi" buldu. İkinci Google hesabı ile kota katlama önerisini REDDETTİM (Google kuralları); yapma.
- Doğrulanacak: uzun parçada ses kesiliyor mu (tanı kaydında "Gemini parça: … karakter/sn"; normal ~13-15),
  ilk parçanın bekleme süresi, anlatıcı talimatının sesli okunması (prompt `anlatici2` ile düzeltildi mi?).

Yol haritası ve paket durumu: **`docs/YOL-HARITASI.md`** (8 paketin hepsi derlendi, 16 Kasım 2026; HİÇBİRİ telefonda
denenmedi). Emre denemeleri topluca yapacak; sıradaki iş onun geri bildirimlerine göre hata düzeltmek.
Bilinen sınırlar: Chromecast'e doğrudan yayın yok (yalnızca Android ses çıkışı seçicisi/Bluetooth); harita, zaman
çizgisi, deyim, şiir, yazar bilgisi Gemini'den gelir, hatalı olabilir; uygulama içi oyunların hepsi özgün.

## Emre'nin seçtiği yeni özellikler (henüz başlanmadı; "hemen başlama, önce liste büyüsün" dedi)

Amaç: uygulama "yoğun hayattan kaçış ve rahatlama alanı" olacak; yalnızca kitap şart değil.
- **A (tamamı):** 1 kullanılmayan Gemini hakkını sıfırlanmadan önce sıradaki bölümlere harca (biriktirme),
  2 kulaklık düğmesiyle 30 sn geri/ileri + bölüm atlama, 3 diyaloglarda farklı Gemini sesi, 4 kitaba sor (spoiler'sız),
  5 karakter listesi (okunan yere kadar), 6 bölüm sonu sesli özet, 7 kitap öner (arşivden), 8 okuma listesi/sıra,
  9 çift kitap bulucu, 10 sesli not → alıntılara.
- **B (rahatlama listesinden):** 3 sakin ekran (kararan ekran + yavaş animasyon), 4 "Benim zamanım" (Rahatsız Etmeyin),
  5 uyku hikâyeleri (Gemini yazar + okur), 6 rehberli nefes/gevşeme (nefes dairesi), 8 günün öyküsü/şiiri (arşivden),
  9 "Bugün nasılsın?" ruh hâline göre öneri, 10 sesli macera (seçimli hikâye), 11 günün alıntısı (ana ekran/widget),
  12 akşam sesli notu (yalnızca telefonda), 13 baskısız istatistik dili, 14 yürüyüş modu.
  (B1 arka plan sesleri, B2 kitaba göre ortam, B7 yumuşak kapanış seçilmedi.)
- **C (tamamı, "hepsine bayıldım"):** 1 zen bahçesi, 2 kabarcık patlatma, 3 mandala boyama, 4 kapaktan kayar yapboz,
  5 kelime avı (kitaptan), 6 eksik kelime (alıntılardan), 7 hangi kitaptan?, 8 kapaklarla hafıza kartları,
  9 sudoku + solitaire (baskısız), 10 nefes balonu, 11 okuma haritası, 12 sanal kitap rafı odası, 13 tek kişilik kitap
  kulübü (Gemini soruları), 14 yıllık okuma kartı, 15 geleceğe mektup, 16 nazik hatırlatıcı, 17 temalar, 18 havaya göre öneri.
  Oyunlar özgün olmalı (belirli bir oyunun kopyası değil).
- B1 (arka plan sesleri) ve B7 (yumuşak kapanış) BİLEREK istenmedi — önerme.
- **D (seçilenler):** 6 hikâye ortaklığı (sırayla Gemini ile yazma), 8 kitap günlüğü (tarih, puan, not), 9 spoiler'sız
  sesli tanıtım, 10 yazar köşesi, 11 seri takipçisi (arşivde eksik kitaplar), 12 günün kelimesi (TDK), 13 yabancı dil
  kitabında cümlenin Türkçesi sesli, 18 araba modu (büyük düğmeler), 19 hoparlöre gönder (Bluetooth/Chromecast).
  (D1-5, 7, 14-17 istenmedi.)
- **E (seçilenler):** 8 tatil modu (kitap + Gemini seslerini önceden indir), 9 kendi ödüllerin (yılın kitabı vb.),
  10 baskısız koleksiyon rozetleri, 11 günün bilmecesi, 15 tablet/yatay iki sütun, 18 kitap ağacı (bitirince yaprak).
- **F (seçilenler):** 3 hafta sonuna yetecek kitaplar (kalan süreye göre), 4 yarım kalanlar (nazik soru, rafa kaldır),
  7 kitaplardan düşünce sorusu, 8 kelime defteri + haftalık tekrar, 11 kitabın şarkıları (YouTube/Spotify bağlantısı),
  12 ekrana bakmadan kumanda (çift dokun/kaydır), 14 pil dostu mod.
  G listesi önerildi ("bu son" dedi) → sonra yol haritası.

## Sıradaki seçimler (BAŞLAMA — Emre önce toplu deneme yapacak, sonra "başla" diyecek)

- **H (seçildi):** 1 telaffuz sözlüğü, 5 kamu malı (telifsiz) Türkçe kitap indirme (Vikikaynak vb.), 6 karakter ilişki
  ağı (okunan yere kadar), 9 Gemini seslerini Drive'a yedekleme, 10 bilgisayarda (web) Gemini sesi, 12 bölüm geçiş tınısı.
  (2, 3, 4, 7, 8, 11 istenmedi.) Akşam sesli notlarının Drive'a yedeklenmesi soruldu, yanıt yok.
- **I (seçildi):** 8 kapaksız kitaplara üretilmiş zarif kapak (başlık + yazar, kitaba özel renk), 10 internetsiz hazırlık
  (şarjda + Wi-Fi'da yarım kalan son 5 kitabın dosyası indirilir/sabitlenir), 11 "Kütüphanecin" (ana sayfada adı olan,
  okuduklarına göre günlük kısa not; Gemini, günde bir, saklanır). (Diğerleri istenmedi.)

## Kararlar

- **Ücretli/kart isteyen hiçbir adım önerme**; önce ücret/ön ödeme riskini açıkça söyle (doğal ses olayı).

- Ses: önce Android TTS, sonra Google **WaveNet** (ücretsiz kota 4 M karakter/ay; uygulama 3,8 M'de durup telefon sesine geçer). Chirp 3 HD / Gemini TTS seçilmedi (pahalı/doğrulanmadı). Emre "sınırı geçmeyiz, sorun değil" dedi.
- MP3 kaydı yalnızca doğal sesle (MP3 parçaları birleştirilir).
- OAuth izin ekranı "Testing" modunda: Google ~7 günde bir yeniden onay isteyebilir (uygulama "yeniden bağlan" der). Yayınlamak için gizlilik politikası/ana sayfa URL'si gerekir — istenirse web sitesinde basit bir sayfa yapılabilir.
- Web sürümü PDF desteklemez (yalnızca EPUB), doğal ses yerine tarayıcı sesleri (Edge: Emel/Ahmet doğal).

## Bilinen riskler / sonraki işler

- Android Auto ve widget'ın "uygulama kapalıyken oynat" yolu (ön plan servisi kısıtları) gerçek cihazda doğrulanmalı.
- PDF: pdfbox-android büyük PDF'lerde yavaş olabilir; taranmış PDF için OCR yok (istenirse ML Kit).
- Drive toplu sorgusu (`name contains 'epub'`) bazı dosyaları kaçırabilir; belirli klasör eklemek tercih edilir.
- Diyalog sesi telefon TTS'inde yalnızca birden fazla Türkçe ses varsa çalışır.

## 14 Aralık 2026: yavaş başlama, oyunlar

- Gemini: tek kilit yerine aynı anda 2 istek (`GeminiAudio` `slots`), parça başına kilit; durdurunca/atlayınca bekleyen istekler iptal; hızlı başlangıç sınırları `Player.customEnds`'te hatırlanır (devam edince aynı parçalar önbellekten gelir).
- "Daha kısa sürüyor ama sık kesiliyor" (14 Aralık): hızlı başlangıç parçalarının hepsi aynı anda isteniyordu →
  Gemini hepsini yavaş üretiyor/dakikalık sınıra takılıyordu. Düzeltme: `GeminiTtsEngine.chainedAudio` — her parça,
  öncekinin sesi hazır olunca istenir; hızlı başlangıç 700 → 1500 → 3500 → 6000. Telefonda doğrulanmadı.
- FreeCell toplu taşıma: seçilen dizinin hedefe uyan kısmı taşınır (boş sütuna sığdığı kadar); sınır aşılınca açıklama gösterilir.
- Solitaire artık her hamlede kaydedilir (`oyunlar` prefs, `klondike`); yeni oyun: FreeCell (`FreeCellPage`, kayıt `freecell`).

### DEVİR NOTU (14 Aralık 2026, yeni sohbete taşındı)

- Son push `3bfd883` (Gemini paralel istek/iptal + Solitaire kaydı + FreeCell). Derleme sonucunu ilk iş `ci-durum`'dan kontrol et; hata varsa düzelt.
- Emre'ye henüz Release bağlantısı verilmedi. Derleme başarılıysa ver ve şunu sor: Gemini sesi hâlâ yavaş başlıyor/duraklatınca bekliyorsa Tanı kaydını atsın ("Gemini istek süresi", "Gemini hızlı başlangıç" satırları).
- Not: her atlamada hızlı başlangıç 2-3 ek istek harcar (günlük model hakkından).
- **Emre oyun kısmını sevdi, yeni oyun istiyor.** Mevcut "Sakin oyunlar" (`ui/huzur/Extra.kt`): zen, kabarcık, mandala, yapboz, hafıza, kelime avı, eksik kelime, hangi kitap, sudoku, solitaire, freecell, bilmece. Kart oyunları `ui/huzur/BoardGames.kt` (PCard, Slot, CardView, kayıt `oyunlar` prefs). Öneriler: Örümcek (Spider, 1-2 renk), Piramit, Golf/TriPeaks kart oyunları; 2048, Mayın tarlası (sakin, süresiz), kelime bulmaca (Wordle tarzı Türkçe, 5 harf), Tangram/kaydırmalı yapboz. Oyunlar özgün olmalı, her biri durumunu kaydetmeli (çıkıp girince kalsın — Emre bunu özellikle istedi).
- Bekleyen isteğe bağlı iş: Gemini 3.8 çok konuşmacılı biçim (`speech_metadata.speaker`), belgeler doğrulanınca.

## 15 Aralık 2026: "ses tonu sık değişiyor, kota çok hızlı doluyor"

- Kota sızıntısı: duraklat/atla `inflight` istekleri iptal ediyordu → Google sesi üretiyor (hak gidiyor) ama sonuç
  önbelleğe yazılmıyordu. Artık gönderilen istek `NonCancellable` biter ve kaydedilir (`GeminiAudio.synthesize`);
  hazırlanmakta olan parça `GeminiAudio.pending()` ile "hazır" sayılır → devam edince yeniden hızlı başlangıç yok.
- Hızlı başlangıç 700→1500→3500→6000 (4 istek) yerine 1000→3000→kalan (en çok 2 ek istek).
- Ses değişmesi: geçici hatalarda (bağlantı, zaman aşımı, 5xx) o parça telefon sesine düşüyordu; artık aynı modelle
  2 kez daha denenir (3 sn, 10 sn). İsteklere `temperature 0.6` + sabit `seed` (ton tutarlılığı); model reddederse
  (400 temperature/seed) o model için ayarsız istenir (`noToneConfig`).
- "Şimdi hazırla" (Ayarlar → Biriktirme) tatil listesi boşken de görünür: son dinlenen kitabı hazırlar.
- Emre "önceden indirip kaydetsek" diye sordu → bu zaten Biriktirme; ChatGPT üyeliği API vermez (OpenAI API ayrı ve ücretli → önerme).
- Otomatik hazırlama (Emre: "seçtiğim kitapları komple indirsin, unutuyorum"): "Tatil listesi" → "Otomatik hazırlanacak
  kitaplar". `GeminiBankWorker` artık saatlik (`gemini-biriktir-saatlik`, eski günlük iş iptal), sıfırlanmadan önceki 3 sa
  içinde çalışır (Wi-Fi + pil). Kitap başına parça boyu sabitlenir (`Prefs.geminiGroupMaxFor`, `gemini_group_max_<id>`;
  yalnızca ses kesilince `geminiCutCeiling` ile iner) → hazırlanan sesin sınırları kaymaz. İlerleme `geminiBankProgress`
  ("Kitap: %N hazır"). Önbellek 2,5 GB; dinlenen parçanın tarihi 60 gün geriye alınır → yer dolunca önce dinlenenler silinir
  (`cached()` artık tarih güncellemez).
- Ses deposu sınırı artık ayarlanabilir (`Prefs.geminiCacheMb`: 2,5 / 5 / 10 GB / sınırsız=0); her durumda telefonda
  1 GB boş yer bırakılır (`GeminiAudio.trim`, `MIN_FREE_BYTES`). Emre telefon sesi için: Google internetli sesler / SherpaTTS önerildi.
- Otomatik hazırlanacak kitap eklenince "Hangi bölümden itibaren hazırlansın?" sorulur (`StartChapterDialog`,
  `Prefs.offlineStartChapter`, -1 = kaldığı yerden); satıra dokununca değiştirilir. `GeminiBankWorker`: seçilen bölüm
  kaldığı yerden ilerideyse oradan başlar.
- Ana sayfada "Sesi hazırlanan kitaplar 🎧" satırı (`HomeExtras.kt` `PreparedBooksRow`): otomatik hazırlama listesindeki
  kitaplar, kapak + "%N hazır" (`Prefs.bankPercent`, `GeminiBankWorker` yazar), "Ayarla" → Ayarlar.
- 16 Aralık: "hepsini indirmedi" — Android arka plan işini ~10 dk'da durduruyordu (her çalışmada birkaç parça, "Son:"
  satırı hiç yazılmıyordu). `GeminiBankWorker`: 6 dk'dan sonra yeni istek açmaz, sayımı bitirir, ilerlemeyi yazar ve
  kendini `gemini-biriktir-devam` (APPEND_OR_REPLACE) ile hemen yeniden başlatır; otomatikte sıfırlanma penceresi yine geçerli.
- Kitap seçimi karışıktı ve ilk 200 kitap görünüyordu: seçim penceresine arama (başlık + yazar, `TurkishText.searchKey`),
  bütün kitaplar (DRM hariç), yazar satırı. Kitap sayfasında "🎧 Sesini önceden hazırla" (`BookDetailScreen.PrepareButton`,
  `OfflineSection.setPrepared/chapterTitles/StartChapterDialog` ortak).
- 17 Aralık (Emre'nin 16 Aralık kaydı): hazırlık %1 → %0. Sebep: her istekten sonra parça boyu değişiyordu (jeton
  uyarlaması + kesik seste `geminiCutCeiling` 9000 → 6650 → 5130 → 3131 → 3000) → bütün parça sınırları kayıyor, hazır ses
  eşleşmiyordu. Ayrıca 2.5-flash bazen bozuk ses veriyor (3019 karakter → 1 sn; 6840 → 54 sn) ve bu boyu daha da
  küçültüyordu. Düzeltme: kitap parçaları sabit `GeminiAudio.BOOK_GROUP = 7000` (Prefs.geminiGroupMaxFor), bozuk/kesik
  seste boy değişmez, parça sonra yeniden istenir. Biriktirmede tek parçanın hatası ("ses üretmedi") işi durdurmaz
  (4 hatada durur). Not: 3.8-flash-lite her açılışta iki sesli isteği bir kez 400 ile reddediyor (zararsız).
