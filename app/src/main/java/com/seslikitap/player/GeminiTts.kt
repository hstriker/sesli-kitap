package com.seslikitap.player

import android.util.Base64
import com.seslikitap.Kayit
import com.seslikitap.Prefs
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini ile seslendirme (deneme). Ücretsiz AI Studio anahtarıyla çalışır.
 * Model adı sabit değil: anahtarın erişebildiği "tts" modelleri listelenip en uygunu seçilir.
 */
object GeminiTts {

    /** Ad -> ekranda gösterilen açıklama. */
    val VOICES = listOf(
        "Kore" to "Kore (kadın, sakin)",
        "Aoede" to "Aoede (kadın, akıcı)",
        "Leda" to "Leda (kadın, genç)",
        "Charon" to "Charon (erkek, anlatıcı)",
        "Orus" to "Orus (erkek, tok)",
        "Puck" to "Puck (erkek, canlı)",
    )

    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    private const val TONE_TEMPERATURE = 0.6
    private const val TONE_SEED = 1234
    private const val FALLBACK_MODEL = "gemini-2.5-flash-preview-tts"


    /** [tokens]: üretilen ses jetonu (yoksa 0); [finish]: Google'ın bitiş nedeni (STOP, MAX_TOKENS…). */
    class Result(val file: File, val model: String, val millis: Long, val tokens: Int = 0, val finish: String = "")

    /** Ücretsiz kota doldu. [daily]: günlük sınır (gece yarısı Pasifik saatinde yenilenir); değilse [retrySeconds] sonra. */
    class QuotaException(val daily: Boolean, val retrySeconds: Int, val limit: Int?, message: String) : IOException(message)

    /**
     * Kota hatasını kaydeder: Gemini'ye ne zamana kadar istek gönderilmeyeceği ve günlük sınır.
     * Günlük sınırsa yenilenme zamanını döndürür.
     */
    fun recordQuota(prefs: Prefs, e: QuotaException): ZonedDateTime? {
        Kayit.log("Gemini kota: günlük=${e.daily}, sınır=${e.limit}, bekle=${e.retrySeconds} sn")
        return if (e.daily) {
            val until = nextReset()
            prefs.geminiBlockedUntil = until.toInstant().toEpochMilli()
            until
        } else {
            prefs.geminiBlockedUntil = System.currentTimeMillis() + (e.retrySeconds.coerceIn(10, 600) * 1000L)
            null
        }
    }

    /** Ayarlarda ve ses ayarlarında gösterilen "kalan sınır" satırı. */
    fun quotaSummary(prefs: Prefs): String {
        val (chars, reqs) = prefs.geminiToday()
        val now = System.currentTimeMillis()
        // Bir parçanın ortalama süresi (dakika); 900 karakter ≈ 1 dk
        val perReq = if (reqs > 0) chars / 900.0 / reqs else 6.0
        val models = prefs.geminiModels.filter { prefs.geminiModelLimit(it) > 0 }
        return buildString {
            if (models.isEmpty()) {
                append("Bugün kullanılan: $reqs parça (~${chars / 900} dk). Kalan miktar ilk dinlemeden sonra görünür.")
            } else {
                val parts = models.map { m ->
                    val limit = prefs.geminiModelLimit(m)
                    val left = if (prefs.geminiModelBlockedUntil(m) > now) 0 else (limit - prefs.geminiModelReqs(m)).coerceAtLeast(0)
                    Triple(m, left, limit)
                }
                val left = parts.sumOf { it.second }
                val total = parts.sumOf { it.third }
                if (left == 0) append("Bugünkü Gemini sınırı doldu (~${chars / 900} dk dinlendi); telefon sesi kullanılıyor.")
                else append("Bugün kalan: $left / $total parça (~${(left * perReq).toInt()} dk Gemini sesi).")
                append("\n")
                append(parts.joinToString(" · ") { (m, l, t) -> "${label(m)}: $l/$t" })
            }
            append("\nSınır her gün Türkiye saatiyle 10:00-11:00 arası yenilenir.")
        }
    }

    /** Anlatıcı tonu sürümü: talimat metni değişince önbellek anahtarı da değişsin. */
    const val PROMPT_VERSION = "anlatici2"

    /**
     * Talimatın sesli okunmasını önlemek için Google'ın önerdiği yapı: notlar ayrı başlıkta,
     * okunacak metin yalnızca "TRANSCRIPT" başlığının altında.
     */
    private fun narratorPrompt(text: String, dialog: Boolean) = """
### DIRECTOR'S NOTES
Style: calm, warm, natural audiobook narrator. Turkish. Steady pace, natural pauses at punctuation.${if (dialog) "\n$SPEAKER_NARRATOR is the narrator; $SPEAKER_DIALOG voices the characters' spoken lines." else ""}
Speak ONLY the transcript below. Never read these notes, headings or speaker names aloud.

### TRANSCRIPT
$text
""".trimIndent()

    /** Diyalog sesi açıkken metindeki konuşmacı adları (ASCII: model adları güvenle tanısın). */
    const val SPEAKER_NARRATOR = "Anlatici"
    const val SPEAKER_DIALOG = "Konusan"

    /** Metin iki konuşmacılı mı ("Konusan:" satırı var mı). */
    fun isDialogText(text: String) = text.startsWith("$SPEAKER_DIALOG:") || text.contains("\n$SPEAKER_DIALOG:")

    /**
     * Metni seslendirip WAV dosyası olarak [out]'a yazar. [dialogVoice]: iki konuşmacılı metinde konuşmaların sesi.
     * Her ses modelinin ayrı günlük sınırı var:
     * sırayla denenir (önce Flash, sonra Flash-Lite, sonra diğerleri); sınırı dolan model ertesi güne kadar atlanır.
     * Hepsi dolduysa günlük [QuotaException] fırlatır. [onSwitch]: başka modele geçildi (eski, yeni).
     */
    suspend fun synthesize(
        apiKey: String, text: String, voice: String, narrator: Boolean, out: File,
        prefs: Prefs, onSwitch: ((String, String) -> Unit)? = null, onlyLite: Boolean = false,
        dialogVoice: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        val all = models(apiKey, prefs)
        val list = if (onlyLite) all.filter { it.contains("lite") }.ifEmpty { all } else all
        var previous: String? = null
        for (model in list) {
            val now = System.currentTimeMillis()
            if (prefs.geminiModelBlockedUntil(model) > now || prefs.geminiModelLimit(model) <= 0) continue
            if (previous != null) onSwitch?.invoke(previous, model)
            try {
                val r = synthesizeRetrying(model, apiKey, text, voice, narrator, out, dialogVoice)
                prefs.addGeminiUsage(text.length.toLong(), model)
                return@withContext r
            } catch (e: QuotaException) {
                if (!e.daily) throw e
                Kayit.log("Gemini $model günlük sınırı doldu (sınır=${e.limit})")
                prefs.setGeminiModelBlockedUntil(model, nextReset().toInstant().toEpochMilli())
                e.limit?.let { prefs.setGeminiModelLimit(model, it) }
                previous = model
            } catch (e: ModelGoneException) {
                cachedModels = null
                previous = model
            }
        }
        throw QuotaException(true, 0, null, "Gemini ses modellerinin bugünkü ücretsiz sınırı doldu. Yarın yenilenir.")
    }

    private class ModelGoneException : IOException("model yok")

    /** Model iki konuşmacılı (anlatıcı + diyalog) isteği kabul etmedi. */
    private class MultiSpeakerRejected : IOException("iki sesli istek reddedildi")

    /** Google tarafında geçici hata (5xx): aynı modelle biraz sonra yeniden denenir. */
    private class TransientException(code: Int) : IOException("Gemini geçici hata ($code)")

    /** Sabit ton ayarlarını (sıcaklık/tohum) kabul etmeyen modeller. */
    private class ToneRejected : IOException("ton ayarı reddedildi")
    private val noToneConfig = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** İki sesli isteği reddeden modeller (uygulama açık kaldıkça hatırlanır). */
    private val noMultiSpeaker = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** "Anlatıcı: …" / "Konuşan: …" etiketlerini kaldırıp tek sesli düz metne çevirir. */
    private fun stripSpeakers(text: String): String =
        text.lines().joinToString(" ") { it.removePrefix("$SPEAKER_NARRATOR: ").removePrefix("$SPEAKER_DIALOG: ") }

    /**
     * Modeli dener: iki sesli istek reddedilirse aynı modelle tek sesli dener (Google 3.8 modellerinde iki sesli
     * istek biçimini değiştirdi); bağlantı kopması ya da geçici hatada iki kez daha dener.
     */
    private suspend fun synthesizeRetrying(
        model: String, apiKey: String, text: String, voice: String, narrator: Boolean, out: File, dialogVoice: String?,
    ): Result {
        val single = if (dialogVoice != null && isDialogText(text)) stripSpeakers(text) else text
        var attempt = 0
        while (true) {
            val multi = dialogVoice != null && isDialogText(text) && model !in noMultiSpeaker
            try {
                return if (multi) synthesizeWith(model, apiKey, text, voice, narrator, out, dialogVoice)
                else synthesizeWith(model, apiKey, single, voice, narrator, out, null)
            } catch (e: MultiSpeakerRejected) {
                Kayit.log("Gemini $model iki sesli isteği kabul etmedi; tek sesle okunuyor")
                noMultiSpeaker.add(model)
            } catch (e: ToneRejected) {
                Kayit.log("Gemini $model ton ayarını kabul etmedi; ayarsız deneniyor")
                noToneConfig.add(model)
            } catch (e: IOException) {
                // Bağlantı kopması / zaman aşımı / Google'ın geçici hatası: başka modele ya da telefon sesine
                // geçmek yerine (ses tonu değişir) aynı modelle birkaç kez daha dene.
                val transient = e is java.net.SocketException || e is java.net.SocketTimeoutException ||
                    e is TransientException || e is java.net.UnknownHostException || e is javax.net.ssl.SSLException
                if (!transient || attempt >= 2) throw e
                attempt++
                Kayit.log("Gemini $model geçici hata (${e.javaClass.simpleName}); $attempt. yeniden deneme")
                kotlinx.coroutines.delay(longArrayOf(3_000, 10_000)[attempt - 1])
            }
        }
    }

    private suspend fun synthesizeWith(
        model: String, apiKey: String, text: String, voice: String, narrator: Boolean, out: File, dialogVoice: String?,
    ): Result =
        withContext(Dispatchers.IO) {
            val multi = dialogVoice != null && isDialogText(text)
            val prompt = if (narrator) narratorPrompt(text, multi) else text
            fun voiceCfg(v: String) = JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", v))
            val speech = if (multi) JSONObject().put(
                "multiSpeakerVoiceConfig", JSONObject().put(
                    "speakerVoiceConfigs", JSONArray()
                        .put(JSONObject().put("speaker", SPEAKER_NARRATOR).put("voiceConfig", voiceCfg(voice)))
                        .put(JSONObject().put("speaker", SPEAKER_DIALOG).put("voiceConfig", voiceCfg(dialogVoice!!)))
                )
            ) else JSONObject().put("voiceConfig", voiceCfg(voice))
            val tone = model !in noToneConfig
            val gen = JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", speech)
            // Parçadan parçaya ses tonu değişmesin: daha düşük sıcaklık + her istekte aynı tohum
            if (tone) gen.put("temperature", TONE_TEMPERATURE).put("seed", TONE_SEED)
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .put("generationConfig", gen)
            val t0 = System.currentTimeMillis()
            val conn = URL("$BASE/models/$model:generateContent").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 300_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("x-goog-api-key", apiKey)
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code != 200) {
                    val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                    Kayit.log("GeminiTts $model HTTP $code: ${err.take(400).replace('\n', ' ')}")
                    if (code == 404) throw ModelGoneException()
                    if (code == 400 && multi && err.contains("speaker", ignoreCase = true)) throw MultiSpeakerRejected()
                    if (code == 400 && tone && (err.contains("temperature", true) || err.contains("seed", true))) throw ToneRejected()
                    if (code >= 500) throw TransientException(code)
                    if (code == 429) {
                        val daily = err.contains("PerDay", true) || err.contains("per day", true) || err.contains("RPD", false)
                        val limit = Regex("\"quotaValue\"\\s*:\\s*\"?(\\d+)").find(err)?.groupValues?.get(1)?.toIntOrNull()
                        val retry = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(err)?.groupValues?.get(1)?.toIntOrNull() ?: 60
                        throw QuotaException(daily, retry, limit, "Gemini ses sınırına ulaşıldı (ücretsiz kota). " +
                            if (daily) "Günlük sınır yarın yenilenir." else "Birkaç dakika sonra tekrar deneyin.")
                    }
                    throw IOException(
                        when (code) {
                            429 -> "Gemini ses sınırına ulaşıldı (ücretsiz kota). Birkaç dakika sonra ya da yarın tekrar deneyin."
                            400, 403 -> if (err.contains("API key", true) || err.contains("API_KEY", true))
                                "Gemini anahtarı geçersiz." else "Gemini isteği reddetti ($code)."
                            404 -> "Ses modeli bulunamadı ($model). Tekrar deneyin."
                            else -> "Gemini ses hatası ($code)."
                        }
                    )
                }
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw IOException("Gemini ses üretmedi.")
                var inline: JSONObject? = null
                for (i in 0 until parts.length()) parts.getJSONObject(i).optJSONObject("inlineData")?.let { inline = it }
                val data = inline ?: throw IOException("Gemini ses üretmedi.")
                val pcm = Base64.decode(data.getString("data"), Base64.DEFAULT)
                val rate = Regex("rate=(\\d+)").find(data.optString("mimeType"))?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                writeWav(out, compressSilence(pcm, rate), rate)
                val tokens = json.optJSONObject("usageMetadata")?.optInt("candidatesTokenCount", 0) ?: 0
                val finish = json.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason").orEmpty()
                Result(out, model, System.currentTimeMillis() - t0, tokens, finish)
            } finally {
                conn.disconnect()
            }
        }

    @Volatile private var cachedModels: List<String>? = null

    /** Gemini günlük kotası Pasifik saatiyle gece yarısı yenilenir. */
    fun nextReset(): ZonedDateTime {
        val la = ZoneId.of("America/Los_Angeles")
        return ZonedDateTime.now(la).toLocalDate().plusDays(1).atStartOfDay(la).plusMinutes(5)
    }

    /** Model adından kısa ad: "gemini-3.8-flash-lite-tts" → "3.8 Flash-Lite". */
    fun label(model: String): String = model.removePrefix("gemini-").replace("-preview", "").replace("-tts", "")
        .split('-').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }.replace("Flash Lite", "Flash-Lite")

    /**
     * Anahtarın erişebildiği TTS modelleri, tercih sırasıyla: Flash (en yeni önce), Flash-Lite, diğerleri.
     */
    private fun models(apiKey: String, prefs: Prefs): List<String> {
        cachedModels?.let { return it }
        val list = try {
            val conn = URL("$BASE/models?pageSize=1000").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("x-goog-api-key", apiKey)
                if (conn.responseCode != 200) null else {
                    val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("models") ?: JSONArray()
                    (0 until arr.length()).map { arr.getJSONObject(it) }
                        .filter { m ->
                            val methods = m.optJSONArray("supportedGenerationMethods")
                            m.optString("name").contains("tts", true) &&
                                (methods == null || (0 until methods.length()).any { methods.getString(it) == "generateContent" })
                        }
                        .map { it.optString("name").removePrefix("models/") }
                        .sortedWith(
                            compareBy<String> {
                                when {
                                    it.contains("flash") && !it.contains("lite") -> 0
                                    it.contains("lite") -> 1
                                    else -> 2
                                }
                            }.thenByDescending { it }
                        )
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Kayit.log("GeminiTts model listesi alınamadı: ${e.message}")
            null
        }
        val result = list?.takeIf { it.isNotEmpty() } ?: prefs.geminiModels.takeIf { it.isNotEmpty() } ?: listOf(FALLBACK_MODEL)
        if (list != null) {
            Kayit.log("GeminiTts modeller: $list")
            prefs.geminiModels = result
            cachedModels = result
        }
        return result
    }

    /**
     * Gemini bazen (özellikle kısa metinlerde) uzun sessizlik üretiyor. 16 bit mono PCM'de 1 sn'den uzun
     * sessizlikleri 0,5 sn'ye, baştaki boşluğu 0,2 sn'ye, sondakini 0,3 sn'ye indirir.
     */
    internal fun compressSilence(pcm: ByteArray, rate: Int): ByteArray {
        val win = (rate / 50).coerceAtLeast(1) * 2 // 20 ms, bayt
        if (pcm.size < win * 10) return pcm
        val windows = pcm.size / win
        val silent = BooleanArray(windows) { w ->
            var peak = 0
            var i = w * win
            val end = i + win
            while (i + 1 < end) {
                val v = (pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)
                val a = if (v < 0) -v else v
                if (a > peak) peak = a
                i += 2
            }
            peak < 600
        }
        val keepMid = 25   // 0,5 sn
        val keepHead = 10  // 0,2 sn
        val keepTail = 15  // 0,3 sn
        val out = java.io.ByteArrayOutputStream(pcm.size)
        var w = 0
        while (w < windows) {
            if (!silent[w]) { out.write(pcm, w * win, win); w++; continue }
            var e = w
            while (e < windows && silent[e]) e++
            val run = e - w
            val keep = when {
                w == 0 -> minOf(run, keepHead)
                e == windows -> minOf(run, keepTail)
                run > 50 -> keepMid // 1 sn'den uzun
                else -> run
            }
            out.write(pcm, w * win, keep * win)
            w = e
        }
        val rest = pcm.size - windows * win
        if (rest > 0 && !silent.last()) out.write(pcm, windows * win, rest)
        return out.toByteArray()
    }

    private fun writeWav(out: File, pcm: ByteArray, rate: Int) {
        out.parentFile?.mkdirs()
        RandomAccessFile(out, "rw").use { f ->
            f.setLength(0)
            fun i32(v: Int) { f.write(v and 0xff); f.write(v shr 8 and 0xff); f.write(v shr 16 and 0xff); f.write(v shr 24 and 0xff) }
            fun i16(v: Int) { f.write(v and 0xff); f.write(v shr 8 and 0xff) }
            f.writeBytes("RIFF"); i32(36 + pcm.size); f.writeBytes("WAVE")
            f.writeBytes("fmt "); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
            f.writeBytes("data"); i32(pcm.size); f.write(pcm)
        }
    }
}
