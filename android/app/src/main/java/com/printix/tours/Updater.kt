package com.printix.tours

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Обновление приложения: в релизе app-latest лежат tours.apk и version.txt (номер сборки).
 * Если номер больше текущего — показываем кнопку «Установить».
 */
object Updater {
    private const val BASE = "https://github.com/ShakhovAlexey/tours/releases/download/app-latest/"

    fun currentVersion(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    /** Номер новой сборки или null, если обновлять нечего. */
    suspend fun check(ctx: Context): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val remote = String(Repo.httpGet(BASE + "version.txt")).trim().toLong()
            remote.takeIf { it > currentVersion(ctx) }
        }.getOrNull()
    }

    /** Скачивает APK и открывает системное окно установки. */
    suspend fun install(ctx: Context): String? {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return "Разрешите установку из этого приложения и нажмите «Установить» ещё раз"
        }
        val file = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
                File(dir, "tours.apk").apply { writeBytes(Repo.httpGet(BASE + "tours.apk")) }
            }.getOrNull()
        } ?: return "Не удалось скачать обновление"
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return null
    }
}
