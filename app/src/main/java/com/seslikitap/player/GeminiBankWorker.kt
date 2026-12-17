package com.seslikitap.player

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.seslikitap.Kayit
import com.seslikitap.container
import com.seslikitap.core.ExtractOptions
import com.seslikitap.data.BookOpener
import com.seslikitap.data.DriveUri
import java.util.concurrent.TimeUnit

/**
 * Gemini hakkı biriktirme ve tatil modu.
 *
 * Her gün hak sıfırlanmadan önce (Türkiye saatiyle sabah ~8:45-9:45, Wi-Fi'da, pil düşük değilken)
 * o gün kullanılmayan Gemini hakları, önce tatil listesindeki kitapların, sonra en son dinlenen kitabın
 * sıradaki parçalarına harcanır. Hazırlanan ses telefonda saklanır: o kısımlar dinlenirken hak yemez,
 * internet de gerekmez. Yoğun günlerde günlük sınırdan fazlası dinlenebilir.
 */
class GeminiBankWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val prefs = c.prefs
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        try {
            if (prefs.voiceMode != "gemini" || prefs.geminiKey.isNullOrBlank()) return Result.success()
            if (!manual && !prefs.geminiBank && prefs.offlineBooks.isEmpty()) return Result.success()
            if (Battery.saving(applicationContext, prefs)) {
                Kayit.log("Biriktirme: pil düşük, atlandı")
                return Result.success()
            }
            // Zamanında çalışamadıysa (Wi-Fi yoktu) ertesi günün hakkını harcamamak için sıfırlanmaya
            // 3 saatten az kalmış olmalı; elle başlatıldıysa hemen.
            val untilReset = GeminiTts.nextReset().toInstant().toEpochMilli() - System.currentTimeMillis()
            if (!manual && untilReset > 3 * 3_600_000L) {
                return Result.success()
            }
            run(manual)
        } catch (e: Exception) {
            Kayit.error("Biriktirme durdu", e)
        }
        return Result.success()
    }

    private suspend fun run(manual: Boolean) {
        val c = applicationContext.container
        val prefs = c.prefs
        val books = buildList {
            addAll(prefs.offlineBooks)
            if (prefs.geminiBank || manual) c.db.books().lastOpened()?.id?.let { if (it !in this) add(it) }
        }
        var made = 0
        var ready = 0
        // Hak bitince istek atılmaz ama kitapların ne kadarının hazır olduğu sayılmaya devam edilir
        var noQuota = false
        // Android bir arka plan işini ~10 dakikada durduruyor: 6 dakikadan sonra yeni istek açılmaz, iş kendini
        // hemen yeniden başlatır (kaldığı parçadan devam eder). Eskiden durdurulunca hazırlık yarım kalıyordu.
        val deadline = System.currentTimeMillis() + 6 * 60_000L
        var timeUp = false
        var failures = 0
        val progress = ArrayList<String>()
        val voice = prefs.geminiVoice
        val narrator = prefs.geminiNarrator
        val dialog = prefs.geminiDialogVoice
        val opts = ExtractOptions(prefs.skipFootnotes, prefs.skipPageNumbers)
        outer@ for (bookId in books) {
            val entity = c.db.books().get(bookId) ?: continue
            if (DriveUri.isDrive(entity.uri) && bookId in prefs.offlineBooks) {
                prefs.pinnedDriveIds = prefs.pinnedDriveIds + DriveUri.id(entity.uri)
            }
            val pos = c.db.positions().get(bookId)
            val opened = try {
                BookOpener.open(applicationContext, entity.uri, entity.fileName)
            } catch (e: Exception) {
                Kayit.error("Biriktirme: ${entity.title} açılamadı", e)
                continue
            }
            val content = BookContent(bookId, opened.book, opened.source, opts)
            var bookTotal = 0
            var bookReady = 0
            try {
                if (content.chapterCount == 0) continue@outer
                var ci = (pos?.chapterIndex ?: 0).coerceIn(0, content.chapterCount - 1)
                var first = true
                // Seçilen bölüm kaldığı yerden ilerideyse oradan başla (dinlenmiş yerlere hak harcanmasın)
                val chosen = prefs.offlineStartChapter(bookId)
                if (bookId in prefs.offlineBooks && chosen > ci && chosen < content.chapterCount) {
                    ci = chosen
                    first = false
                }
                while (ci < content.chapterCount) {
                    if (isStopped) break@outer
                    val ch = content.chapter(ci)
                    val ends = GeminiAudio.groupEnds(ch, prefs.geminiGroupMaxFor(bookId))
                    val from = if (first && pos != null) ch.sentenceIndexOf(pos.blockIndex, pos.sentenceIndex) else 0
                    first = false
                    var start = 0
                    for (end in ends) {
                        if (end >= from) {
                            val text = GeminiAudio.groupText(ch, start, end, prefs.normalizeText, dialog != null)
                            if (text.length < GeminiTtsEngine.SHORT_GROUP) {
                                // telefon sesiyle okunacak; istek harcama
                            } else if (GeminiAudio.cached(applicationContext, text, voice, narrator, dialog) != null) {
                                ready++; bookTotal++; bookReady++
                            } else if (noQuota || timeUp || System.currentTimeMillis() > deadline) {
                                if (!noQuota) timeUp = true
                                bookTotal++
                            } else {
                                bookTotal++
                                try {
                                    GeminiAudio.synthesize(applicationContext, prefs, text, voice, narrator, null, dialog)
                                    made++; bookReady++
                                } catch (e: GeminiTts.QuotaException) {
                                    GeminiTts.recordQuota(prefs, e)
                                    noQuota = true
                                } catch (e: GeminiAudio.BlockedException) {
                                    noQuota = true
                                } catch (e: GeminiAudio.TruncatedException) {
                                    failures++
                                    if (failures >= 4) noQuota = true
                                } catch (e: java.io.IOException) {
                                    // Tek parçanın hatası (ör. "ses üretmedi") bütün hazırlığı durdurmasın
                                    Kayit.log("Biriktirme: parça atlandı (${e.message})")
                                    failures++
                                    if (failures >= 4) noQuota = true
                                }
                            }
                        }
                        start = end + 1
                    }
                    ci++
                }
            } finally {
                content.close()
            }
            if (bookTotal > 0) {
                val pct = bookReady * 100 / bookTotal
                prefs.setBankPercent(bookId, pct)
                progress.add("${entity.title}: %$pct hazır" + if (pct >= 100) " ✓" else "")
            }
        }
        prefs.geminiBankProgress = progress.joinToString("\n").ifEmpty { null }
        val mb = GeminiAudio.cacheBytes(applicationContext) / (1024 * 1024)
        val time = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("tr")).format(java.util.Date())
        prefs.geminiBankLast = "$time: $made yeni parça hazırlandı (telefonda toplam $mb MB Gemini sesi)"
        Kayit.log("Biriktirme: $made yeni, $ready zaten hazır" + if (timeUp && !noQuota) " (süre doldu, devam ediyor)" else "")
        if (timeUp && !noQuota && !isStopped) continueNow(applicationContext, manual)
    }

    companion object {
        private const val WORK_OLD = "gemini-biriktir"
        private const val WORK = "gemini-biriktir-saatlik"
        private const val WORK_NOW = "gemini-biriktir-simdi"
        private const val WORK_CONTINUE = "gemini-biriktir-devam"
        private const val KEY_MANUAL = "elle"

        /**
         * Saatte bir uyanır; yalnızca hak sıfırlanmadan önceki 3 saatte iş yapar. Böylece o sırada Wi-Fi bir
         * süre yoksa ya da telefon kapalıysa da pencere içinde bir fırsat daha olur (unutulan gün boşa gitmez).
         */
        fun schedule(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_OLD)
            val req = PeriodicWorkRequestBuilder<GeminiBankWorker>(1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** Süre dolan hazırlığın devamı (aynı koşullarla, hemen). */
        private fun continueNow(context: Context, manual: Boolean) {
            val req = OneTimeWorkRequestBuilder<GeminiBankWorker>()
                .setInputData(workDataOf(KEY_MANUAL to manual))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (manual) NetworkType.CONNECTED else NetworkType.UNMETERED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_CONTINUE, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }

        /** Tatil modu: "Şimdi hazırla" (bugünün kalan hakkıyla, Wi-Fi beklenmez). */
        fun runNow(context: Context) {
            val req = OneTimeWorkRequestBuilder<GeminiBankWorker>()
                .setInputData(workDataOf(KEY_MANUAL to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP, req)
            Kayit.log("Biriktirme: elle başlatıldı")
        }
    }
}
