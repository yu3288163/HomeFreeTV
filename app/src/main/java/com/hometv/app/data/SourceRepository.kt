package com.hometv.app.data

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** 加载结果：data 为 null 时 error 携带原因 */
data class LoadResult(val data: SourceData?, val error: String?)

/**
 * 直播源加载：远程 URL / 本地文件，带磁盘缓存（10 分钟内复用）。
 * 网络失败自动重试一次，仍失败则回退到上次缓存。
 */
class SourceRepository(private val settings: SettingsStore, cacheDir: File) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val cacheFile = File(cacheDir, "channels_cache.txt")

    /** 清空磁盘频道缓存（"清除数据"用） */
    fun clearCache() {
        try { cacheFile.delete() } catch (_: Exception) { }
    }

    /** 优先自定义源，其次节目地址 */
    fun load(forceRefresh: Boolean = false): SourceData? = loadWithReason(forceRefresh).data

    fun loadWithReason(forceRefresh: Boolean): LoadResult {
        val custom = settings.customUrl
        // 当前节目线路（原版 DIYP：一线/二线/三线为独立源，整份清单切换）
        val lineUrl = when (settings.channelLine) {
            1 -> settings.channelUrl2
            2 -> settings.channelUrl3
            else -> settings.channelUrl
        }
        val url = custom.ifBlank { lineUrl }
        if (url.isBlank()) {
            if (custom.isBlank() && lineUrl.isBlank()) {
                // 完全没填地址：尝试在设备存储根目录搜寻（原版"本地自定义"行为）
                val (text, err) = searchLocalSource()
                if (text == null) return LoadResult(null, err ?: "未填写节目地址")
                try { cacheFile.writeText(text) } catch (_: Exception) { }
                return parsed(text)
            }
            return LoadResult(null, "节目${"一二三"[settings.channelLine.coerceIn(0, 2)]}线未填写地址，请在 接口设置 里填写")
        }

        if (!forceRefresh && cacheFile.exists() &&
            System.currentTimeMillis() - cacheFile.lastModified() < CACHE_MS
        ) {
            val cached = cacheFile.readText()
            if (cached.isNotBlank()) return parsed(cached)
        }

        var lastError: String? = null
        repeat(2) {
            val (body, err) = fetchOnce(url)
            if (err != null) lastError = err
            if (body != null) {
                try { cacheFile.writeText(body) } catch (_: Exception) { }
                return parsed(body)
            }
        }
        // 网络失败：退回上次缓存
        val cached = cacheFile.takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }
        if (cached != null) return parsed(cached)
        return LoadResult(null, "网络请求失败：${lastError ?: "未知错误"}")
    }

    private fun parsed(text: String): LoadResult {
        val data = SourceParser.parse(text)
        return if (data.channelCount > 0) LoadResult(data, null)
        else LoadResult(null, "源解析失败：未找到任何频道（格式不支持或源为空）")
    }

    /** @return (内容, 错误信息) */
    private fun fetchOnce(url: String): Pair<String?, String?> {
        // 本地文件：绝对路径或 file://（对应原版"本地自定义：设备存储根目录搜寻"）
        if (url.startsWith("/") || url.startsWith("file:", true)) {
            val file = if (url.startsWith("file:", true)) File(Uri.parse(url).path ?: url) else File(url)
            return try {
                if (file.isFile) Pair(file.readText(), null) else Pair(null, "本地文件不存在：$url")
            } catch (e: Exception) {
                Pair(null, "读取本地文件失败：${e.message}")
            }
        }
        return try {
            val req = Request.Builder().url(url).header("User-Agent", settings.userAgent).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return Pair(null, "HTTP ${resp.code}")
                Pair(resp.body?.string() ?: return Pair(null, "响应内容为空"), null)
            }
        } catch (e: Exception) {
            Pair(null, e.message ?: e.javaClass.simpleName)
        }
    }

    /** 网络地址为空时：在设备存储根目录搜寻可解析的 txt 源文件 */
    private fun searchLocalSource(): Pair<String?, String?> {
        val root = android.os.Environment.getExternalStorageDirectory() ?: return Pair(null, "无存储")
        val candidates = root.listFiles { f -> f.isFile && f.name.endsWith(".txt", true) }
            ?.sortedByDescending { it.lastModified() }?.take(50) ?: return Pair(null, "根目录不可读")
        for (f in candidates) {
            val text = try { f.readText() } catch (_: Exception) { continue }
            if (text.length > 2_000_000) continue
            val data = SourceParser.parse(text)
            if (data.channelCount > 0) return Pair(text, null)
        }
        return Pair(null, "存储根目录未找到可用节目文件")
    }

    companion object {
        private const val CACHE_MS = 10 * 60 * 1000L
    }
}
