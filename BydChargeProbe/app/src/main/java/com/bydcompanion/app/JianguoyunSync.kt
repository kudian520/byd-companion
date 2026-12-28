package com.bydcompanion.app

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** 坚果云 WebDAV 最小只读/备份客户端（Basic Auth + 应用密码）。 */
object JianguoyunSync {
    class WebDavException(msg: String) : Exception(msg)

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun baseOf(cfg: JianguoyunConfig.Config): String {
        val s = cfg.server.trim().ifEmpty { JianguoyunConfig.DEFAULT_SERVER }
        return if (s.endsWith("/")) s else "$s/"
    }

    private fun segmentsOf(cfg: JianguoyunConfig.Config): List<String> =
        cfg.remotePath.trim().trim('/').split('/').filter { it.isNotEmpty() }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun remoteUrl(cfg: JianguoyunConfig.Config): String =
        baseOf(cfg) + segmentsOf(cfg).joinToString("/") { enc(it) }

    private fun dirUrl(cfg: JianguoyunConfig.Config): String {
        val segs = segmentsOf(cfg)
        return baseOf(cfg) + segs.dropLast(1).joinToString("/") { enc(it) }.let {
            if (it.isEmpty()) "" else "$it/"
        }
    }

    private fun call(
        cfg: JianguoyunConfig.Config,
        method: String,
        url: String,
        body: RequestBody? = null,
        depth: String? = null
    ): okhttp3.Response {
        val b = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(cfg.account.trim(), cfg.password, Charsets.UTF_8))
            .method(method, body)
        if (depth != null) b.header("Depth", depth)
        return try {
            client().newCall(b.build()).execute()
        } catch (e: IOException) {
            throw WebDavException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun authError(code: Int): WebDavException = when (code) {
        401 -> WebDavException("认证失败：请核对账号与「应用密码」（不是坚果云登录密码）")
        403 -> WebDavException("无权限：请确认已开启 WebDAV，并使用应用密码")
        else -> WebDavException("服务器拒绝：HTTP $code")
    }

    /** 测试账号、应用密码与目录连通性。 */
    fun test(cfg: JianguoyunConfig.Config): String {
        if (!cfg.isReady) throw WebDavException("请先填写坚果云账号与应用密码")
        call(cfg, "PROPFIND", dirUrl(cfg), depth = "0").use { r ->
            return when (r.code) {
                200, 201, 207 -> "连接成功：账号与应用密码有效"
                404 -> "认证通过，目录尚不存在（上传时会自动创建）"
                405 -> "连接成功（该节点不支持目录列举，可正常上传）"
                else -> throw authError(r.code)
            }
        }
    }

    private fun mkdirs(cfg: JianguoyunConfig.Config) {
        val segs = segmentsOf(cfg)
        if (segs.size <= 1) return
        var cur = baseOf(cfg)
        for (i in 0 until segs.size - 1) {
            cur += enc(segs[i]) + "/"
            call(cfg, "MKCOL", cur).use { r ->
                if (r.code == 401 || r.code == 403) throw authError(r.code)
                // 405 / 301 / 302 表示目录已存在；200 / 201 / 207 表示刚创建
                if (r.code !in listOf(200, 201, 207, 301, 302, 405)) {
                    throw WebDavException("创建目录失败：HTTP ${r.code}")
                }
            }
        }
    }

    private fun urlOf(cfg: JianguoyunConfig.Config, path: String?): String {
        if (path.isNullOrBlank() || path.trim('/') == cfg.remotePath.trim('/')) return remoteUrl(cfg)
        val segs = path.trim().trim('/').split('/').filter { it.isNotEmpty() }
        return baseOf(cfg) + segs.joinToString("/") { enc(it) }
    }

    private fun mkdirsFor(cfg: JianguoyunConfig.Config, path: String?) {
        if (path.isNullOrBlank() || path.trim('/') == cfg.remotePath.trim('/')) {
            mkdirs(cfg)
            return
        }
        val segs = path.trim().trim('/').split('/').filter { it.isNotEmpty() }
        if (segs.size <= 1) return
        var cur = baseOf(cfg)
        for (i in 0 until segs.size - 1) {
            cur += enc(segs[i]) + "/"
            call(cfg, "MKCOL", cur).use { r ->
                if (r.code == 401 || r.code == 403) throw authError(r.code)
                if (r.code !in listOf(200, 201, 207, 301, 302, 405)) {
                    throw WebDavException("创建目录失败：HTTP ${r.code}")
                }
            }
        }
    }

    /** 上传 JSON 备份到坚果云（目录不存在时自动创建）。 */
    fun upload(cfg: JianguoyunConfig.Config, json: String, path: String? = null): String {
        if (!cfg.isReady) throw WebDavException("请先填写坚果云账号与应用密码")
        mkdirsFor(cfg, path)
        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())
        val url = urlOf(cfg, path)
        call(cfg, "PUT", url, body).use { r ->
            return when (r.code) {
                200, 201, 204 -> "已上传到坚果云：${path?.trim('/') ?: cfg.remotePath.trim('/')}"
                401, 403 -> throw authError(r.code)
                else -> throw WebDavException("上传失败：HTTP ${r.code} ${r.message}")
            }
        }
    }

    /** 从坚果云下载 JSON 备份。 */
    fun download(cfg: JianguoyunConfig.Config, path: String? = null): String {
        if (!cfg.isReady) throw WebDavException("请先填写坚果云账号与应用密码")
        call(cfg, "GET", urlOf(cfg, path)).use { r ->
            return when (r.code) {
                200 -> r.body?.string() ?: throw WebDavException("云端返回空内容")
                404 -> throw WebDavException("云端还没有备份文件，请先上传一次")
                401, 403 -> throw authError(r.code)
                else -> throw WebDavException("下载失败：HTTP ${r.code} ${r.message}")
            }
        }
    }
}
