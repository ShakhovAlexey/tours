package com.printix.tours

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

// ---------- Модель (то, что пишет сборщик) ----------

@Serializable
data class Tour(
    val id: String,
    val agency: String,
    val destination: String = "",
    val destination_ru: String = "",
    val dest_code: String = "",
    val hotel: String = "",
    val stars: Int = 0,
    val board: String = "",
    val board_ru: String = "",
    val start: String? = null,
    val end: String? = null,
    val nights: Int? = null,
    val adults: Int = 2,
    val children: Int = 0,
    val currency: String = "$",
    val price_total: Int = 0,
    val price_pp: Int = 0,
    val price_pp_ils: Int = 0,
    val price_total_ils: Int = 0,
    val flight: String = "",
    val url: String = "",
    val image: String = "",
    val first_seen: String = "",
    val kind: String = "package",
) {
    val kindRu: String get() = if (kind == "organized") "Организованный тур с перелётом" else "Перелёт + отель"
    val place: String get() = destination_ru.ifBlank { destination }
    val agencyName: String get() = AGENCIES[agency] ?: agency
    val startDate: LocalDate? get() = start?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val nightsOrCalc: Int?
        get() = nights ?: run {
            val s = startDate; val e = end?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (s != null && e != null) (e.toEpochDay() - s.toEpochDay()).toInt() else null
        }
    val composition: String
        get() = buildString {
            append("$adults взр.")
            if (children > 0) append(" + $children реб.")
        }
}

val AGENCIES = mapOf(
    "eshet" to "Eshet Tours",
    "ophir" to "Ophir Tours",
    "kishrey" to "Kishrei Teufa",
    "mona" to "Mona Tours",
)

@Serializable
data class AgencyStatus(val ok: Boolean = true, val count: Int = 0, val at: String? = null, val error: String? = null)

@Serializable
data class Latest(
    val generated_at: String = "",
    val rates: Map<String, Double> = emptyMap(),
    val agencies: Map<String, AgencyStatus> = emptyMap(),
    val items: List<Tour> = emptyList(),
)

@Serializable
data class Change(val type: String, val id: String, val price: Int = 0, val old: Int? = null, val big: Boolean = false)

@Serializable
data class Changes(val generated_at: String = "", val changes: List<Change> = emptyList())

// ---------- Фильтр (он же «сохранённый поиск») ----------

@Serializable
data class Filter(
    val name: String = "",
    val query: String = "",
    val places: Set<String> = emptySet(),
    val months: Set<String> = emptySet(),      // "2027-02"
    val nightsMin: Int = 0,
    val nightsMax: Int = 99,
    val agencies: Set<String> = emptySet(),
    val boards: Set<String> = emptySet(),
    val minStars: Int = 0,
    val kids: Int = 0,                          // 0 любые, 1 только с детьми, 2 только взрослые
    val maxPricePp: Int = 0,                    // ₪ на человека, 0 = без ограничения
    val sort: Int = 0,                          // 0 цена/чел, 1 цена всего, 2 дата, 3 новые
    val kind: Int = 0,                          // 0 все, 1 перелёт+отель, 2 организованные туры
) {
    fun matches(t: Tour): Boolean {
        if (query.isNotBlank()) {
            val q = query.trim().lowercase()
            if (listOf(t.place, t.destination, t.hotel, t.dest_code).none { it.lowercase().contains(q) }) return false
        }
        if (places.isNotEmpty() && t.place !in places) return false
        if (months.isNotEmpty() && (t.start?.take(7) ?: "") !in months) return false
        val n = t.nightsOrCalc ?: 0
        if (n < nightsMin || n > nightsMax) return false
        if (agencies.isNotEmpty() && t.agency !in agencies) return false
        if (boards.isNotEmpty() && t.board_ru !in boards) return false
        if (t.stars < minStars) return false
        if (kind == 1 && t.kind != "package") return false
        if (kind == 2 && t.kind != "organized") return false
        if (kids == 1 && t.children == 0) return false
        if (kids == 2 && t.children > 0) return false
        if (maxPricePp > 0 && t.price_pp_ils > maxPricePp) return false
        return true
    }

    fun apply(list: List<Tour>): List<Tour> {
        val f = list.filter(::matches)
        return when (sort) {
            1 -> f.sortedBy { it.price_total_ils }
            2 -> f.sortedBy { it.start ?: "9" }
            3 -> f.sortedByDescending { it.first_seen }
            else -> f.sortedBy { it.price_pp_ils }
        }
    }

    val isEmpty: Boolean get() = this.copy(name = "", sort = 0) == Filter()

    fun describe(): String = buildList {
        if (query.isNotBlank()) add("«$query»")
        if (places.isNotEmpty()) add(places.joinToString())
        if (months.isNotEmpty()) add(months.sorted().joinToString { monthRu(it) })
        if (nightsMin > 0 || nightsMax < 99) add("ночей ${nightsMin}–${if (nightsMax >= 99) "∞" else nightsMax}")
        if (agencies.isNotEmpty()) add(agencies.joinToString { AGENCIES[it] ?: it })
        if (boards.isNotEmpty()) add(boards.joinToString())
        if (minStars > 0) add("от $minStars★")
        if (kind == 1) add("перелёт + отель")
        if (kind == 2) add("организованные туры")
        if (kids == 1) add("с детьми")
        if (kids == 2) add("только взрослые")
        if (maxPricePp > 0) add("до ${fmt(maxPricePp)} ₪/чел")
    }.joinToString(" · ").ifBlank { "Все туры" }
}

val MONTHS_RU = listOf("янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")
fun monthRu(ym: String): String = runCatching {
    val (y, m) = ym.split("-"); "${MONTHS_RU[m.toInt() - 1]} ${y.takeLast(2)}"
}.getOrDefault(ym)

fun fmt(n: Int): String = "%,d".format(n).replace(',', ' ')

fun dateRu(iso: String?): String = runCatching {
    val d = LocalDate.parse(iso); "${d.dayOfMonth} ${MONTHS_RU[d.monthValue - 1]}"
}.getOrDefault(iso ?: "")

// ---------- Загрузка и хранение ----------

object Repo {
    const val BASE = "https://github.com/ShakhovAlexey/tours/releases/download/data-latest/"
    val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    private var cacheLatest: Pair<Long, Latest>? = null

    suspend fun download(ctx: Context, name: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = httpGet(BASE + name)
            val tmp = File(ctx.filesDir, "$name.tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(File(ctx.filesDir, name))
        }.getOrDefault(false)
    }

    fun httpGet(url: String): ByteArray {
        var u = url
        repeat(5) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 20000; c.readTimeout = 60000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "tours-app")
            val code = c.responseCode
            if (code in 300..399) { u = c.getHeaderField("Location"); c.disconnect(); return@repeat }
            if (code != 200) error("HTTP $code")
            return c.inputStream.use { it.readBytes() }
        }
        error("too many redirects")
    }

    fun latest(ctx: Context): Latest? {
        val f = File(ctx.filesDir, "latest.json")
        if (!f.exists()) return null
        cacheLatest?.let { if (it.first == f.lastModified()) return it.second }
        return runCatching { json.decodeFromString<Latest>(f.readText()) }.getOrNull()
            ?.also { cacheLatest = f.lastModified() to it }
    }

    fun changes(ctx: Context): Changes? = runCatching {
        json.decodeFromString<Changes>(File(ctx.filesDir, "changes.json").readText())
    }.getOrNull()

    /** История цены: список (дата, цена за человека). */
    fun history(ctx: Context, id: String): List<Pair<String, Int>> = runCatching {
        val root = json.parseToJsonElement(File(ctx.filesDir, "history.json").readText())
        val arr = (root as kotlinx.serialization.json.JsonObject)[id] as? JsonArray ?: return emptyList()
        arr.mapNotNull { p: JsonElement ->
            val a = p as JsonArray
            val price = a[1].jsonPrimitive.intOrNull ?: return@mapNotNull null
            a[0].jsonPrimitive.content to price
        }
    }.getOrDefault(emptyList())
}

@Serializable
data class Watch(val id: String, val lastPrice: Int, val title: String = "")

@Serializable
data class SavedSearch(val filter: Filter, val seen: Set<String> = emptySet(), val bestPrice: Int = 0)

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("tours", Context.MODE_PRIVATE)
    private val json = Repo.json

    var watches: List<Watch>
        get() = runCatching { json.decodeFromString<List<Watch>>(sp.getString("watches", "[]")!!) }.getOrDefault(emptyList())
        set(v) = sp.edit().putString("watches", json.encodeToString(v)).apply()

    var searches: List<SavedSearch>
        get() = runCatching { json.decodeFromString<List<SavedSearch>>(sp.getString("searches", "[]")!!) }.getOrDefault(emptyList())
        set(v) = sp.edit().putString("searches", json.encodeToString(v)).apply()

    var filter: Filter
        get() = runCatching { json.decodeFromString<Filter>(sp.getString("filter", "{}")!!) }.getOrDefault(Filter())
        set(v) = sp.edit().putString("filter", json.encodeToString(v)).apply()

    var bigDropAlerts: Boolean
        get() = sp.getBoolean("bigDrops", true)
        set(v) = sp.edit().putBoolean("bigDrops", v).apply()

    var lastChanges: String
        get() = sp.getString("lastChanges", "")!!
        set(v) = sp.edit().putString("lastChanges", v).apply()
}
