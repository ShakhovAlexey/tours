package com.printix.tours

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

val Accent = Color(0xFF0E7C86)
val Bg = Color(0xFFF3F4F7)
val Muted = Color(0xFF6B7280)
val Drop = Color(0xFF16A34A)

class MainActivity : ComponentActivity() {
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        CheckWorker.schedule(this)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Accent, secondary = Accent, background = Bg, surface = Color.White)) {
                App()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var latest by remember { mutableStateOf(Repo.latest(ctx)) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf(prefs.filter) }
    var showFilters by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Tour?>(null) }
    var watches by remember { mutableStateOf(prefs.watches) }
    var searches by remember { mutableStateOf(prefs.searches) }
    var update by remember { mutableStateOf<Long?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val snack = remember { SnackbarHostState() }

    fun refresh() {
        scope.launch {
            loading = true; error = null
            val ok = Repo.download(ctx, "latest.json")
            Repo.download(ctx, "changes.json"); Repo.download(ctx, "history.json")
            latest = Repo.latest(ctx)
            if (!ok) error = "Нет связи с сервером, показаны прошлые данные"
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh(); update = Updater.check(ctx) }
    LaunchedEffect(toast) { toast?.let { snack.showSnackbar(it); toast = null } }
    LaunchedEffect(filter) { prefs.filter = filter }

    val items = latest?.items ?: emptyList()
    val shown = remember(items, filter) { filter.apply(items) }

    Scaffold(
        containerColor = Bg,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column(Modifier.background(Color.White).statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Туры из Израиля", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(latest?.let { "Обновлено ${timeRu(it.generated_at)} · ${it.items.size} туров" } ?: "Загрузка…",
                            fontSize = 12.sp, color = Muted)
                    }
                    if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { refresh() }) { Icon(Icons.Default.Refresh, "Обновить") }
                }
                update?.let { v ->
                    Row(Modifier.fillMaxWidth().background(Color(0xFFE6F4F1)).padding(16.dp, 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Есть новая версия приложения (сборка $v)", Modifier.weight(1f), fontSize = 14.sp)
                        Button(onClick = { scope.launch { Updater.install(ctx)?.let { toast = it } } }) { Text("Установить") }
                    }
                }
                error?.let { Text(it, Modifier.fillMaxWidth().background(Color(0xFFFFF4E5)).padding(16.dp, 6.dp), fontSize = 13.sp) }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Search, null) }, label = { Text("Туры") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Favorite, null) },
                    label = { Text("Слежу" + if (watches.size + searches.size > 0) " (${watches.size + searches.size})" else "") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Info, null) }, label = { Text("Агентства") })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> ToursTab(shown, filter, onFilter = { filter = it }, onOpenFilters = { showFilters = true },
                    onSave = {
                        val name = it.ifBlank { filter.describe().take(40) }
                        val s = SavedSearch(filter.copy(name = name), filter.apply(items).map { t -> t.id }.toSet(),
                            filter.apply(items).minOfOrNull { t -> t.price_pp_ils } ?: 0)
                        searches = searches + s; prefs.searches = searches
                        toast = "Поиск сохранён. Пришлю уведомление о новых и более дешёвых турах"
                    }, onOpen = { open = it }, empty = latest == null)
                1 -> WatchTab(items, watches, searches,
                    onOpen = { open = it },
                    onApply = { filter = it.copy(name = ""); tab = 0 },
                    onDeleteSearch = { s -> searches = searches - s; prefs.searches = searches },
                    onDeleteWatch = { w -> watches = watches - w; prefs.watches = watches })
                2 -> AgenciesTab(latest, prefs)
            }
        }
    }

    if (showFilters) {
        ModalBottomSheet(onDismissRequest = { showFilters = false }, containerColor = Color.White) {
            FilterSheet(items, filter, onChange = { filter = it }, onClose = { showFilters = false })
        }
    }
    open?.let { t ->
        ModalBottomSheet(onDismissRequest = { open = null }, containerColor = Color.White) {
            val watched = watches.any { it.id == t.id }
            TourDetails(t, Repo.history(ctx, t.id), items, watched,
                onWatch = {
                    watches = if (watched) watches.filter { it.id != t.id }
                    else watches + Watch(t.id, t.price_pp, "${t.place} · ${t.hotel}")
                    prefs.watches = watches
                    toast = if (watched) "Больше не слежу" else "Слежу за ценой — пришлю уведомление, если подешевеет"
                },
                onOpenOther = { open = it })
        }
    }
}

fun timeRu(iso: String): String = runCatching {
    val z = java.time.OffsetDateTime.parse(iso).atZoneSameInstant(java.time.ZoneId.systemDefault())
    "%d %s, %02d:%02d".format(z.dayOfMonth, MONTHS_RU[z.monthValue - 1], z.hour, z.minute)
}.getOrDefault(iso)

// ---------------- Вкладка «Туры» ----------------

@Composable
fun ToursTab(
    shown: List<Tour>, filter: Filter, onFilter: (Filter) -> Unit, onOpenFilters: () -> Unit,
    onSave: (String) -> Unit, onOpen: (Tour) -> Unit, empty: Boolean,
) {
    var saveDialog by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            OutlinedTextField(
                value = filter.query, onValueChange = { onFilter(filter.copy(query = it)) },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Куда или отель (Батуми, Кипр, Rhodes…)") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (filter.query.isNotEmpty()) IconButton({ onFilter(filter.copy(query = "")) }) { Icon(Icons.Default.Clear, null) } },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White),
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = onOpenFilters) {
                    Icon(Icons.Default.List, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Фильтры")
                }
                Spacer(Modifier.width(8.dp))
                Text(filter.describe(), Modifier.weight(1f), fontSize = 13.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!filter.isEmpty) TextButton({ onFilter(Filter(sort = filter.sort)) }) { Text("Сброс") }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Найдено: ${shown.size}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                if (!filter.isEmpty) TextButton({ saveDialog = true }) {
                    Icon(Icons.Default.Notifications, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Сохранить поиск")
                }
            }
        }
        if (empty) item { Text("Загружаю туры…", color = Muted, modifier = Modifier.padding(16.dp)) }
        else if (shown.isEmpty()) item { Text("Ничего не нашлось. Попробуйте убрать часть фильтров.", color = Muted, modifier = Modifier.padding(16.dp)) }
        items(shown.take(400), key = { it.id }) { t -> TourCard(t) { onOpen(t) } }
        if (shown.size > 400) item { Text("Показаны первые 400. Уточните фильтры.", color = Muted, modifier = Modifier.padding(8.dp)) }
    }
    if (saveDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text("Сохранить поиск") },
            text = {
                Column {
                    Text(filter.describe(), fontSize = 13.sp, color = Muted)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("Название, например «Кипр с детьми»") })
                    Spacer(Modifier.height(6.dp))
                    Text("Пришлю уведомление, когда появятся новые туры или цена станет ниже.", fontSize = 13.sp)
                }
            },
            confirmButton = { Button({ onSave(name); saveDialog = false }) { Text("Сохранить") } },
            dismissButton = { TextButton({ saveDialog = false }) { Text("Отмена") } },
        )
    }
}

@Composable
fun Stars(n: Int) {
    if (n > 0) Text("★".repeat(n), color = Color(0xFFF59E0B), fontSize = 12.sp)
}

@Composable
fun TourCard(t: Tour, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(1.dp)) {
        Row(Modifier.padding(10.dp)) {
            AsyncImage(model = t.image.ifBlank { null }, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFE5E7EB)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(t.place, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.hotel, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(4.dp)); Stars(t.stars)
                }
                Text("${dateRu(t.start)} – ${dateRu(t.end)} · ${t.nightsOrCalc ?: "?"} ноч. · ${t.board_ru}",
                    fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("✈ ${if (t.kind == "organized") "Орг. тур" else "Перелёт + отель"} · ${t.agencyName}", fontSize = 12.sp, color = Accent)
                Text(t.composition, fontSize = 12.sp, color = Muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${fmt(t.price_pp_ils)} ₪", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent)
                Text("за чел.", fontSize = 11.sp, color = Muted)
                Text("${t.currency}${fmt(t.price_pp)}", fontSize = 12.sp, color = Muted)
            }
        }
    }
}

// ---------------- Фильтры ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(items: List<Tour>, f: Filter, onChange: (Filter) -> Unit, onClose: () -> Unit) {
    val places = remember(items) {
        items.groupBy { it.place }.map { (k, v) -> Triple(k, v.size, v.minOf { it.price_pp_ils }) }.sortedByDescending { it.second }
    }
    val months = remember(items) { items.mapNotNull { it.start?.take(7) }.distinct().sorted() }
    val boards = remember(items) { items.groupBy { it.board_ru }.filterKeys { it.isNotBlank() }.entries.sortedByDescending { it.value.size }.map { it.key } }
    var showAllPlaces by remember { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Фильтры", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton({ onChange(Filter()) }) { Text("Сбросить") }
            Button(onClick = onClose) { Text("Показать ${f.apply(items).size}") }
        }
        Section("Сортировка")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Цена за человека", "Цена за всех", "Ближайшие даты", "Новые").forEachIndexed { i, s ->
                FilterChip(f.sort == i, { onChange(f.copy(sort = i)) }, { Text(s) })
            }
        }
        Section("Тип")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Все", "Перелёт + отель", "Организованные туры").forEachIndexed { i, s -> FilterChip(f.kind == i, { onChange(f.copy(kind = i)) }, { Text(s) }) }
        }
        Section("Куда")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (if (showAllPlaces) places else places.take(18)).forEach { (p, n, min) ->
                FilterChip(p in f.places, { onChange(f.copy(places = f.places.toggle(p))) },
                    { Text("$p · от ${fmt(min)} ₪") })
            }
            if (places.size > 18) TextButton({ showAllPlaces = !showAllPlaces }) { Text(if (showAllPlaces) "Свернуть" else "Ещё ${places.size - 18}") }
        }
        Section("Когда")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            months.forEach { m -> FilterChip(m in f.months, { onChange(f.copy(months = f.months.toggle(m))) }, { Text(monthRu(m)) }) }
        }
        Section("Ночей")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Любое" to (0 to 99), "1–3" to (1 to 3), "4–5" to (4 to 5), "6–8" to (6 to 8), "9+" to (9 to 99)).forEach { (s, r) ->
                FilterChip(f.nightsMin == r.first && f.nightsMax == r.second, { onChange(f.copy(nightsMin = r.first, nightsMax = r.second)) }, { Text(s) })
            }
        }
        Section("Состав")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Любой", "С детьми", "Только взрослые").forEachIndexed { i, s -> FilterChip(f.kids == i, { onChange(f.copy(kids = i)) }, { Text(s) }) }
        }
        Text("Цены у агентств даны для состава, указанного в карточке. Для своего состава уточняйте цену на сайте.",
            fontSize = 12.sp, color = Muted)
        Section("Питание")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            boards.forEach { b -> FilterChip(b in f.boards, { onChange(f.copy(boards = f.boards.toggle(b))) }, { Text(b) }) }
        }
        Section("Звёзды")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0, 3, 4, 5).forEach { s -> FilterChip(f.minStars == s, { onChange(f.copy(minStars = s)) }, { Text(if (s == 0) "Любые" else "от $s★") }) }
        }
        Section("Цена за человека: " + if (f.maxPricePp == 0) "любая" else "до ${fmt(f.maxPricePp)} ₪")
        Slider(value = (if (f.maxPricePp == 0) 10000 else f.maxPricePp).toFloat(), valueRange = 500f..10000f, steps = 18,
            onValueChange = { v -> onChange(f.copy(maxPricePp = if (v >= 9999f) 0 else (v / 100).toInt() * 100)) })
        Section("Агентства")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AGENCIES.forEach { (k, v) -> FilterChip(k in f.agencies, { onChange(f.copy(agencies = f.agencies.toggle(k))) }, { Text(v) }) }
        }
    }
}

fun <T> Set<T>.toggle(x: T): Set<T> = if (x in this) this - x else this + x

@Composable
fun Section(s: String) {
    Text(s, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
}

// ---------------- Карточка тура ----------------

@Composable
fun TourDetails(t: Tour, hist: List<Pair<String, Int>>, all: List<Tour>, watched: Boolean, onWatch: () -> Unit, onOpenOther: (Tour) -> Unit) {
    val ctx = LocalContext.current
    val similar = remember(t, all) {
        all.filter { it.id != t.id && it.hotel.equals(t.hotel, true) && it.hotel.isNotBlank() }.sortedBy { it.price_pp_ils }.take(6)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 28.dp)) {
        if (t.image.isNotBlank()) AsyncImage(model = t.image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(14.dp)))
        Spacer(Modifier.height(10.dp))
        Text(t.place, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) { Text(t.hotel, fontSize = 15.sp); Spacer(Modifier.width(6.dp)); Stars(t.stars) }
        Spacer(Modifier.height(8.dp))
        Info("Что входит", "✈ ${t.kindRu}")
        Info("Даты", "${dateRu(t.start)} – ${dateRu(t.end)} (${t.nightsOrCalc ?: "?"} ноч.)")
        Info("Питание", t.board_ru.ifBlank { "—" })
        Info("Состав", t.composition)
        if (t.flight.isNotBlank()) Info("Перелёт", t.flight)
        Info("Агентство", t.agencyName)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${fmt(t.price_pp_ils)} ₪", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Accent)
            Text("  за человека (${t.currency}${fmt(t.price_pp)})", color = Muted, fontSize = 13.sp)
        }
        Text("Всего за ${t.composition}: ${fmt(t.price_total_ils)} ₪ (${t.currency}${fmt(t.price_total)})", fontSize = 13.sp, color = Muted)
        if (hist.size >= 2) {
            Section("История цены")
            PriceChart(hist)
            val first = hist.first().second; val now = hist.last().second
            if (now != first) Text(
                if (now < first) "Подешевело на ${t.currency}${first - now} с момента появления" else "Подорожало на ${t.currency}${now - first}",
                fontSize = 13.sp, color = if (now < first) Drop else Color(0xFFDC2626))
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(t.url))) }, Modifier.weight(1f)) { Text("Открыть на сайте") }
            OutlinedButton(onClick = onWatch, Modifier.weight(1f)) {
                Icon(if (watched) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text(if (watched) "Слежу" else "Следить")
            }
        }
        Text("Бронирование и точная цена — на сайте агентства.", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 6.dp))
        if (similar.isNotEmpty()) {
            Section("Этот отель на другие даты")
            similar.forEach { s ->
                Row(Modifier.fillMaxWidth().clickable { onOpenOther(s) }.padding(vertical = 6.dp)) {
                    Text("${dateRu(s.start)} – ${dateRu(s.end)} · ${s.agencyName}", Modifier.weight(1f), fontSize = 14.sp)
                    Text("${fmt(s.price_pp_ils)} ₪", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun Info(k: String, v: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(k, color = Muted, modifier = Modifier.width(100.dp), fontSize = 14.sp)
        Text(v, fontSize = 14.sp)
    }
}

@Composable
fun PriceChart(hist: List<Pair<String, Int>>) {
    val prices = hist.map { it.second }
    val min = prices.min(); val max = prices.max()
    Column {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val span = (max - min).coerceAtLeast(1).toFloat()
            val pts = prices.mapIndexed { i, p ->
                Offset(size.width * i / (prices.size - 1).coerceAtLeast(1), size.height - (p - min) / span * (size.height - 16f) - 8f)
            }
            val path = Path().apply { pts.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
            drawPath(path, Accent, style = Stroke(width = 5f))
            pts.forEach { drawCircle(Accent, 7f, it) }
        }
        Row {
            Text(hist.first().first.take(10), fontSize = 11.sp, color = Muted, modifier = Modifier.weight(1f))
            Text("мин $min · макс $max", fontSize = 11.sp, color = Muted)
        }
    }
}

// ---------------- «Слежу» ----------------

@Composable
fun WatchTab(
    items: List<Tour>, watches: List<Watch>, searches: List<SavedSearch>,
    onOpen: (Tour) -> Unit, onApply: (Filter) -> Unit, onDeleteSearch: (SavedSearch) -> Unit, onDeleteWatch: (Watch) -> Unit,
) {
    val byId = remember(items) { items.associateBy { it.id } }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Сохранённые поиски", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        if (searches.isEmpty()) item {
            Text("Пока нет. Настройте фильтры на вкладке «Туры» и нажмите «Сохранить поиск» — я буду присылать новые и подешевевшие туры.",
                color = Muted, fontSize = 14.sp)
        }
        items(searches) { s ->
            val found = s.filter.apply(items)
            Card(Modifier.fillMaxWidth().clickable { onApply(s.filter) }, colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.filter.name, fontWeight = FontWeight.SemiBold)
                        Text(s.filter.describe(), fontSize = 12.sp, color = Muted)
                        Text("Сейчас: ${found.size} туров" + (found.minOfOrNull { it.price_pp_ils }?.let { ", от ${fmt(it)} ₪/чел" } ?: ""),
                            fontSize = 13.sp)
                    }
                    IconButton({ onDeleteSearch(s) }) { Icon(Icons.Default.Delete, "Удалить") }
                }
            }
        }
        item { Spacer(Modifier.height(6.dp)); Text("Туры, за которыми слежу", fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        if (watches.isEmpty()) item { Text("Откройте тур и нажмите «Следить» — пришлю уведомление, если он подешевеет.", color = Muted, fontSize = 14.sp) }
        items(watches) { w ->
            val t = byId[w.id]
            if (t != null) Box { TourCard(t) { onOpen(t) } }
            else Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.title, textDecoration = TextDecoration.LineThrough)
                        Text("Тур больше не предлагается", fontSize = 12.sp, color = Muted)
                    }
                    IconButton({ onDeleteWatch(w) }) { Icon(Icons.Default.Delete, "Удалить") }
                }
            }
        }
    }
}

// ---------------- «Агентства» ----------------

@Composable
fun AgenciesTab(latest: Latest?, prefs: Prefs) {
    val ctx = LocalContext.current
    var big by remember { mutableStateOf(prefs.bigDropAlerts) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Откуда туры", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        AGENCIES.forEach { (k, name) ->
            val s = latest?.agencies?.get(k)
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (s?.ok == false) Color(0xFFDC2626) else if (s == null) Muted else Drop))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    Text(when {
                        s == null -> "нет данных"
                        !s.ok -> "сайт не ответил, показаны прошлые данные"
                        else -> "${s.count} туров"
                    }, fontSize = 12.sp, color = Muted)
                }
            }
        }
        Text("Issta и Daka 90 закрыты защитой от роботов, поэтому их нет.", fontSize = 12.sp, color = Muted)
        latest?.rates?.let { r ->
            Spacer(Modifier.height(12.dp))
            Text("Курс: $ = ${"%.2f".format(r["$"] ?: 0.0)} ₪, € = ${"%.2f".format(r["€"] ?: 0.0)} ₪ (Банк Израиля)", fontSize = 13.sp)
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Уведомлять о больших скидках (10%+) на любые туры", Modifier.weight(1f))
            Switch(big, { big = it; prefs.bigDropAlerts = it })
        }
        Spacer(Modifier.height(16.dp))
        Text("Версия: сборка ${Updater.currentVersion(ctx)}", fontSize = 12.sp, color = Muted)
    }
}
