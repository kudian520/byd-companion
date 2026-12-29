package com.bydcompanion.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * 「关于」页在线更新：查询 GitHub 最新 Release，下载 APK 并调起系统安装。
 * 逻辑对齐 LX-N-MUSIC-PLUS 的 appUpdater：gh-proxy 优先、直连兜底，
 * 语义版本比较，「忽略此版本」记忆，下载进度与取消。
 */
object AppUpdater {
    const val REPO_URL = "https://github.com/kudian520/byd-companion"
    private const val REPO_API = "https://api.github.com/repos/kudian520/byd-companion/releases/latest"
    private const val PROXY_PREFIX = "https://gh-proxy.com/"
    private const val PREF_NAME = "app_update"
    private const val KEY_IGNORED_TAG = "ignored_tag"
    private const val APK_NAME = "byd_companion_update.apk"
    private val VERSION_RE = Pattern.compile("(\\d+(?:\\.\\d+)+)")

    data class Release(
        val tag: String,
        val version: String,
        val body: String,
        val downloadUrl: String,
        val assetName: String,
        val size: Long
    )

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isIgnored(ctx: Context, tag: String): Boolean =
        tag == prefs(ctx).getString(KEY_IGNORED_TAG, "")

    fun markIgnored(ctx: Context, tag: String) {
        prefs(ctx).edit().putString(KEY_IGNORED_TAG, tag).apply()
    }

    fun currentVersion(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    fun parseVersion(v: String?): List<Int>? {
        val m = v?.let { VERSION_RE.matcher(it) }?.takeIf { it.find() } ?: return null
        return m.group(1).orEmpty().split('.').map { it.toIntOrNull() ?: 0 }
    }

    fun compareVersion(a: List<Int>, b: List<Int>): Int {
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val x = a.getOrNull(i) ?: 0
            val y = b.getOrNull(i) ?: 0
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    private fun fetchReleaseJson(url: String, client: OkHttpClient): JSONObject {
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "BydCompanion-Updater")
            .get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("查询失败 (${resp.code})")
            val body = resp.body?.string().orEmpty()
            return JSONObject(body)
        }
    }

    /** 返回是否有新版本；无 Release 或网络异常时抛异常，由界面提示。 */
    fun check(ctx: Context, respectIgnored: Boolean): Release? {
        val info = runCatching { fetchReleaseJson(PROXY_PREFIX + REPO_API, apiClient) }
            .getOrElse { fetchReleaseJson(REPO_API, apiClient) }
        val tag = info.optString("tag_name", "").trim()
        if (tag.isEmpty()) throw Exception("返回数据异常")

        val assets = info.optJSONArray("assets")
        val apks = mutableListOf<JSONObject>()
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                if (name.lowercase(Locale.ROOT).endsWith(".apk") &&
                    a.optString("browser_download_url", "").isNotEmpty()
                ) apks.add(a)
            }
        }
        val picked = apks.firstOrNull {
            val n = it.optString("name", "").lowercase(Locale.ROOT)
            n.contains("bydcompanion") && !n.contains("cartripsync")
        } ?: apks.firstOrNull()
            ?: throw Exception("最新版本未提供 APK 安装包")

        val tagParsed = parseVersion(tag)
        val assetName = picked.optString("name", "update.apk")
        val assetParsed = parseVersion(assetName)
        val curParsed = parseVersion(currentVersion(ctx))
        // 两端共用同一 Release，优先按所选 APK 文件名中的版本比对，避免版本刻度不同导致误报
        var hasUpdate = when {
            assetParsed != null && curParsed != null -> compareVersion(assetParsed, curParsed) > 0
            tagParsed != null && curParsed != null -> compareVersion(tagParsed, curParsed) > 0
            else -> !isIgnored(ctx, tag)
        }
        if (hasUpdate && respectIgnored && isIgnored(ctx, tag)) hasUpdate = false
        if (!hasUpdate) return null

        val shownVersion = "手机端 " + (assetParsed?.joinToString(".")?.let { "v$it" } ?: tag)
        return Release(
            tag = tag,
            version = shownVersion,
            body = info.optString("body", ""),
            downloadUrl = picked.optString("browser_download_url", ""),
            assetName = picked.optString("name", "update.apk"),
            size = picked.optLong("size", 0L)
        )
    }

    fun apkFile(ctx: Context): File = File(ctx.cacheDir, APK_NAME)

    private fun downloadTo(
        url: String,
        target: File,
        onProgress: ((Long, Long) -> Unit)?,
        canceled: AtomicBoolean?,
        client: OkHttpClient
    ) {
        val req = Request.Builder().url(url).header("User-Agent", "BydCompanion-Updater").get().build()
        client.newCall(req).execute().use { resp ->
            if (resp.code != 200 && resp.code != 206) throw Exception("下载失败 (${resp.code})")
            val body = resp.body ?: throw Exception("下载响应为空")
            val total = body.contentLength()
            body.byteStream().use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(16384)
                    var current = 0L
                    var lastTick = 0L
                    while (true) {
                        if (canceled?.get() == true) throw InterruptedException("canceled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        current += n
                        val now = System.currentTimeMillis()
                        if (onProgress != null && now - lastTick >= 250) {
                            lastTick = now
                            onProgress(current, total)
                        }
                    }
                    out.flush()
                    onProgress?.invoke(current, if (total > 0) total else current)
                }
            }
        }
    }

    /** 下载安装包：gh-proxy 优先、直连兜底；取消时删除临时文件。 */
    fun download(
        ctx: Context,
        release: Release,
        onProgress: ((Long, Long) -> Unit)?,
        canceled: AtomicBoolean? = null
    ): File {
        val finalFile = apkFile(ctx)
        val part = File(ctx.cacheDir, "$APK_NAME.part")
        if (finalFile.exists()) finalFile.delete()
        if (part.exists()) part.delete()
        try {
            runCatching { downloadTo(PROXY_PREFIX + release.downloadUrl, part, onProgress, canceled, downloadClient) }
                .onFailure {
                    if (canceled?.get() == true) throw it
                    if (part.exists()) part.delete()
                    downloadTo(release.downloadUrl, part, onProgress, canceled, downloadClient)
                }
            if (!part.renameTo(finalFile)) {
                if (finalFile.exists()) finalFile.delete()
                if (!part.renameTo(finalFile)) throw Exception("安装包保存失败")
            }
            return finalFile
        } catch (t: Throwable) {
            if (part.exists()) part.delete()
            throw t
        }
    }

    /** Android 8+ 是否仍需要开启「安装未知应用」授权。 */
    fun needsInstallPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()

    /** 打开系统「安装未知应用」授权页，仅作系统安装被拦截时的兜底。 */
    fun openInstallPermissionSettings(ctx: Context) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure {
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /** 直接调用系统安装界面；不预先拦截权限，由系统安装器自行处理授权。 */
    fun install(ctx: Context, apk: File): Boolean {
        if (!apk.isFile) return false
        val uri: Uri = UpdateProvider.uriFor(ctx, apk)
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setData(uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, ctx.packageName)
        }
        return try {
            ctx.startActivity(intent)
            true
        } catch (t: Throwable) {
            false
        }
    }
}
