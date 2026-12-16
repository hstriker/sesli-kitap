package com.seslikitap.ui.folders

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.seslikitap.container
import com.seslikitap.data.BookEntity
import com.seslikitap.data.BookStatus
import com.seslikitap.data.DriveUri
import com.seslikitap.player.GeminiAudio
import com.seslikitap.player.GeminiBankWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ayarlar → Biriktirme ve tatil modu. */
@Composable
fun OfflineSection() {
    val context = LocalContext.current
    val container = context.container
    val prefs = container.prefs
    var bank by remember { mutableStateOf(prefs.geminiBank) }
    var offline by remember { mutableStateOf(prefs.offlineBooks) }
    var books by remember { mutableStateOf<List<BookEntity>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    // Bölüm sorulacak kitaplar (yeni eklenenler ya da satırına dokunulan)
    var askStart by remember { mutableStateOf<List<Long>>(emptyList()) }
    var startVersion by remember { mutableStateOf(0) }
    val cacheMb = remember(status) { GeminiAudio.cacheBytes(context) / (1024 * 1024) }

    LaunchedEffect(Unit) {
        books = withContext(Dispatchers.IO) {
            container.db.books().all().filter { it.status != BookStatus.DRM }
                .sortedWith(compareByDescending<BookEntity> { it.lastOpenedAt ?: 0L }.thenBy { it.title })
        }
    }

    fun save(list: List<Long>) {
        offline = list
        prefs.offlineBooks = list
        // Listeden çıkan kitapların dosyası artık silinebilir
        val keep = list.mapNotNull { id -> books.firstOrNull { it.id == id } }
            .filter { DriveUri.isDrive(it.uri) }.map { DriveUri.id(it.uri) }.toSet()
        prefs.pinnedDriveIds = keep
    }

    Column(Modifier.fillMaxWidth()) {
        Text("Biriktirme ve tatil modu", style = MaterialTheme.typography.titleSmall)
        Row(
            Modifier.fillMaxWidth().clickable { bank = !bank; prefs.geminiBank = bank }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Kullanılmayan Gemini hakkını biriktir")
                Text(
                    "Her sabah hak yenilenmeden önce (Wi-Fi'dayken) o gün kullanılmayan haklarla dinlediğin kitabın " +
                        "sıradaki bölümleri hazırlanıp telefona kaydedilir. Yoğun günlerde sınırdan fazlasını dinlersin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = bank, onCheckedChange = { bank = it; prefs.geminiBank = it })
        }
        prefs.geminiBankLast?.let {
            Text("Son: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        prefs.geminiBankProgress?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            "Telefonda hazır Gemini sesi: $cacheMb MB (1 saatlik ses ≈ 22 MB)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var cacheLimit by remember { mutableStateOf(prefs.geminiCacheMb) }
        Text(
            "En çok ne kadar ses tutulsun? Dolunca önce dinlediğin kısımlar silinir. Telefonda her durumda 1 GB boş yer bırakılır.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row {
            listOf(2500 to "2,5 GB\n~115 sa", 5000 to "5 GB\n~230 sa", 10000 to "10 GB\n~460 sa", 0 to "Sınırsız").forEach { (mb, label) ->
                TextButton(onClick = { cacheLimit = mb; prefs.geminiCacheMb = mb }) {
                    Text(
                        (if (cacheLimit == mb) "✓ " else "") + label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cacheLimit == mb) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Text("Otomatik hazırlanacak kitaplar", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
        Text(
            "Bu kitaplar baştan sona (kaldığın yerden) Gemini sesiyle hazırlanıp telefona kaydedilir: her gün o gün " +
                "kullanılmayan haklar kendiliğinden bunlara harcanır, sen bir şey yapmazsın. Hazır kısımlar beklemeden " +
                "çalar, hak harcamaz, internetsiz de dinlenir. Kitap dosyası da telefonda tutulur. " +
                "Not: ses ayarlarını (Gemini sesi, anlatıcı, diyalog sesi) değiştirirsen hazırlanan ses kullanılamaz.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        offline.forEach { id ->
            val b = books.firstOrNull { it.id == id }
            Row(
                Modifier.fillMaxWidth().clickable { askStart = listOf(id) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(b?.title ?: "…", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val start = remember(startVersion, id) { prefs.offlineStartChapter(id) }
                    Text(
                        (if (start < 0) "Kaldığın yerden" else "${start + 1}. bölümden itibaren") + " · değiştirmek için dokun",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { save(offline - id) }) { Icon(Icons.Default.Close, "Listeden çıkar") }
            }
        }
        Row {
            TextButton(onClick = { picking = true }) { Text("Kitap ekle") }
            // Tatil listesi boşsa en son dinlenen kitabın sıradaki bölümleri hazırlanır
            OutlinedButton(onClick = {
                GeminiBankWorker.runNow(context)
                status = "Hazırlanıyor… (bugünün kalan hakkıyla; birkaç dakika sürebilir)"
            }) { Text("Şimdi hazırla") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }

    if (picking) {
        var selected by remember { mutableStateOf(offline.toSet()) }
        var query by remember { mutableStateOf("") }
        val shown = remember(query, books) {
            val q = com.seslikitap.core.TurkishText.searchKey(query.trim())
            if (q.isEmpty()) books
            else books.filter { com.seslikitap.core.TurkishText.searchKey(it.title + " " + it.author).contains(q) }
        }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Sesi hazırlanacak kitaplar") },
            text = {
              Column {
                androidx.compose.material3.OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Kitap ya da yazar ara") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "${shown.size} kitap · İpucu: kitabın sayfasındaki \"Sesini önceden hazırla\" düğmesiyle de ekleyebilirsin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown, key = { it.id }) { b ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selected = if (b.id in selected) selected - b.id else selected + b.id
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = b.id in selected, onCheckedChange = null)
                            Column {
                                Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (b.author.isNotBlank()) Text(
                                    b.author, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
              }
            },
            confirmButton = {
                TextButton(onClick = {
                    val added = selected.filter { it !in offline }
                    save(offline.filter { it in selected } + added)
                    picking = false
                    askStart = added
                }) { Text("Tamam") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Vazgeç") } },
        )
    }

    askStart.firstOrNull()?.let { id ->
        val book = books.firstOrNull { it.id == id }
        StartChapterDialog(
            title = book?.title ?: "Kitap",
            loadChapters = { book?.let { chapterTitles(context, it) } ?: emptyList() },
            current = prefs.offlineStartChapter(id),
            onChoose = { chapter ->
                prefs.setOfflineStartChapter(id, chapter)
                startVersion++
                askStart = askStart.drop(1)
            },
            onDismiss = { askStart = askStart.drop(1) },
        )
    }
}

/** Kitabın bölüm adları (başlangıç bölümü seçimi için). */
internal suspend fun chapterTitles(context: android.content.Context, b: BookEntity): List<String> =
    withContext(Dispatchers.IO) {
        val opened = com.seslikitap.data.BookOpener.open(context, b.uri, b.fileName)
        try {
            val epub = opened.book
            epub.spine.indices.map { i ->
                epub.toc.firstOrNull { it.spineIndex == i }?.title?.takeIf { it.isNotBlank() } ?: "Bölüm ${i + 1}"
            }
        } finally {
            runCatching { opened.source.close() }
        }
    }

/** Kitabı otomatik hazırlama listesine ekler / çıkarır (Drive dosyası telefonda tutulur / bırakılır). */
internal fun setPrepared(prefs: com.seslikitap.Prefs, b: BookEntity, on: Boolean) {
    prefs.offlineBooks = if (on) (prefs.offlineBooks - b.id) + b.id else prefs.offlineBooks - b.id
    if (DriveUri.isDrive(b.uri)) {
        val id = DriveUri.id(b.uri)
        prefs.pinnedDriveIds = if (on) prefs.pinnedDriveIds + id else prefs.pinnedDriveIds - id
    }
}

/** "Hangi bölümden itibaren hazırlansın?" — dinlenmiş bölümlere Gemini hakkı harcanmasın. */
@Composable
internal fun StartChapterDialog(
    title: String,
    loadChapters: suspend () -> List<String>,
    current: Int,
    onChoose: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var chapters by remember(title) { mutableStateOf<List<String>?>(null) }
    var error by remember(title) { mutableStateOf<String?>(null) }
    LaunchedEffect(title) {
        try { chapters = loadChapters() } catch (e: Exception) { error = "Bölümler okunamadı (${e.message})" }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hangi bölümden itibaren hazırlansın?") },
        text = {
            Column {
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item {
                        Text(
                            (if (current < 0) "✓ " else "") + "Kaldığım yerden (önerilen)",
                            Modifier.fillMaxWidth().clickable { onChoose(-1) }.padding(vertical = 10.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    val list = chapters
                    if (list == null) item {
                        Text(error ?: "Bölümler yükleniyor…", Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
                    } else items(list.size) { i ->
                        Text(
                            (if (current == i) "✓ " else "") + "${i + 1}. ${list[i]}",
                            Modifier.fillMaxWidth().clickable { onChoose(i) }.padding(vertical = 8.dp),
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Kapat") } },
    )
}
