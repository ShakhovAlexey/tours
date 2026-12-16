package com.printix.tours

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Раз в несколько часов: скачать свежие туры и прислать уведомления. */
class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ok = Repo.download(applicationContext, "latest.json") and
            Repo.download(applicationContext, "changes.json")
        Repo.download(applicationContext, "history.json")
        if (!ok) return Result.retry()
        Alerts.check(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<CheckWorker>(4, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("check", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

object Alerts {
    private const val CHANNEL = "tours"

    data class Msg(val title: String, val text: String, val url: String?)

    fun check(ctx: Context) {
        val latest = Repo.latest(ctx) ?: return
        val byId = latest.items.associateBy { it.id }
        val prefs = Prefs(ctx)
        val msgs = mutableListOf<Msg>()

        // 1. Туры, за которыми слежу
        prefs.watches = prefs.watches.map { w ->
            val t = byId[w.id] ?: return@map w
            if (t.price_pp < w.lastPrice) {
                msgs += Msg("${t.place} · ${t.hotel}",
                    "Подешевело: ${w.lastPrice} → ${t.price_pp} ${t.currency} за человека", t.url)
            }
            w.copy(lastPrice = t.price_pp)
        }

        // 2. Сохранённые поиски: новые туры или цена ниже прежнего минимума
        prefs.searches = prefs.searches.map { s ->
            val found = s.filter.apply(latest.items)
            val best = found.minByOrNull { it.price_pp_ils }
            val fresh = found.filter { it.id !in s.seen }
            if (best != null && (s.bestPrice == 0 || best.price_pp_ils < s.bestPrice) && s.seen.isNotEmpty()) {
                msgs += Msg("Поиск «${s.filter.name}»",
                    "Дешевле прежнего: ${best.place}, ${dateRu(best.start)}, ${fmt(best.price_pp_ils)} ₪/чел", best.url)
            } else if (fresh.isNotEmpty() && s.seen.isNotEmpty()) {
                val c = fresh.minBy { it.price_pp_ils }
                msgs += Msg("Поиск «${s.filter.name}»",
                    "Новых туров: ${fresh.size}, от ${fmt(c.price_pp_ils)} ₪/чел", null)
            }
            s.copy(seen = found.map { it.id }.toSet(), bestPrice = best?.price_pp_ils ?: 0)
        }

        // 3. Большие скидки (10%+) по всем турам
        val ch = Repo.changes(ctx)
        if (prefs.bigDropAlerts && ch != null && ch.generated_at != prefs.lastChanges) {
            val big = ch.changes.filter { it.type == "price_drop" && it.big }.mapNotNull { c -> byId[c.id]?.let { c to it } }
            if (big.size in 1..2) big.forEach { (c, t) ->
                msgs += Msg("${t.place} · ${t.agencyName}", "Скидка: ${c.old} → ${c.price} ${t.currency} за человека", t.url)
            } else if (big.size > 2) msgs += Msg("Скидки на туры", "Подешевело туров: ${big.size} (на 10% и больше)", null)
            prefs.lastChanges = ch.generated_at
        }

        msgs.take(6).forEachIndexed { n, m -> notify(ctx, n, m) }
    }

    private fun notify(ctx: Context, n: Int, m: Msg) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Цены на туры", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = if (m.url.isNullOrBlank()) Intent(ctx, MainActivity::class.java)
        else Intent(Intent.ACTION_VIEW, Uri.parse(m.url))
        val pi = PendingIntent.getActivity(ctx, n, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notif = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(m.title)
            .setContentText(m.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify((m.title + m.text).hashCode(), notif)
    }
}
