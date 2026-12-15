package com.hometv.app.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * EPG 加载。
 * 支持两种格式：
 *  1. XMLTV（cc.xml 等标准格式）
 *  2. DIYP 文本格式：每行 "yyyy-MM-dd HH:mm:ss|yyyy-MM-dd HH:mm:ss|节目名" 或 "HH:mm|HH:mm|节目名"
 *
 * EPG 接口地址支持占位符 {ch}（频道名）与 {date}（yyyy-MM-dd），
 * 若不含占位符则视为整站 XMLTV，按频道名全量过滤。
 */
class EpgRepository(private val settings: SettingsStore) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
    private val cache = mutableMapOf<String, List<EpgItem>>()

    /** 取某频道某天（dayOffset：0 今天，-1 昨天，+2 后天）的节目单 */
    fun load(channelName: String, dayOffset: Int = 0): List<EpgItem> {
        val date = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, dayOffset) }.time
        val key = "$channelName|${fmtDate(date)}|$dayOffset"
        cache[key]?.let { return it }

        val url = buildUrl(channelName, date)
        if (url.isBlank()) return emptyList()
        val body = try {
            val req = Request.Builder().url(url)
                .header("User-Agent", settings.userAgent).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                resp.body?.string() ?: return emptyList()
            }
        } catch (e: Exception) {
            return emptyList()
        }
        val items = when {
            body.trimStart().startsWith("<") -> parseXmlTv(body, channelName)
            // DIYP JSON 接口（51zmt 整包 xml 已 302 跳转失效，单频道 API 可用）
            body.trimStart().startsWith("{") -> parseDiypJson(body, date)
            else -> parsePipeText(body, date)
        }
        cache[key] = items
        trimCache()
        return items
    }

    /** DIYP 接口 JSON：{"epg_data":[{"start":"01:14","end":"01:44","title":"..."}]} */
    private fun parseDiypJson(body: String, day: Date): List<EpgItem> {
        val out = mutableListOf<EpgItem>()
        try {
            val dayStr = fmtDate(day)
            val arr = JSONObject(body).optJSONArray("epg_data") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = parseLoose(o.optString("start", ""), day, dayStr) ?: continue
                val end = parseLoose(o.optString("end", ""), day, dayStr) ?: continue
                val title = o.optString("title", "").trim()
                if (end > start && title.isNotEmpty()) out.add(EpgItem(start, end, title))
            }
        } catch (e: Exception) { /* 忽略解析失败 */ }
        return out.sortedBy { it.start }
    }

    private fun buildUrl(channelName: String, date: Date): String {
        val tpl = when (settings.epgLine.coerceIn(0, 2)) {
            1 -> settings.epgUrl2
            2 -> settings.epgUrl3
            else -> settings.epgUrl
        }
        if (tpl.isBlank()) return ""
        return if (tpl.contains("{ch}") || tpl.contains("{date}")) {
            tpl.replace("{ch}", java.net.URLEncoder.encode(channelName, "UTF-8"))
                .replace("{date}", fmtDate(date))
        } else {
            // 整站 XMLTV：不加参数，直接整包拉取后本地过滤
            tpl
        }
    }

    private fun parseXmlTv(xml: String, channelName: String): List<EpgItem> {
        val out = mutableListOf<EpgItem>()
        try {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))
            var inProgramme = false
            var start = 0L; var end = 0L; var title = ""
            var channelMatch = channelName.isBlank()
            var curChannel = ""
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "programme" -> {
                            inProgramme = true
                            title = ""
                            curChannel = parser.getAttributeValue(null, "channel") ?: ""
                            channelMatch = matchChannel(curChannel, channelName)
                            start = parseXmlTime(parser.getAttributeValue(null, "start"))
                            end = parseXmlTime(parser.getAttributeValue(null, "stop"), start)
                        }
                        "title" -> if (inProgramme) title = parser.nextText().trim()
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "programme") {
                        if (channelMatch && end > start) out.add(EpgItem(start, end, title))
                        inProgramme = false
                    }
                }
                parser.next()
            }
        } catch (e: Exception) { /* 忽略解析失败 */ }
        return out.sortedBy { it.start }
    }

    private fun matchChannel(actual: String, want: String): Boolean {
        if (actual == want) return true
        val a = actual.replace(Regex("[\\s　]"), "").uppercase(Locale.CHINA)
        val w = want.replace(Regex("[\\s　]"), "").uppercase(Locale.CHINA)
        return a == w || a.contains(w) || w.contains(a)
    }

    private fun parseXmlTime(raw: String?, fallback: Long = 0L): Long {
        if (raw.isNullOrBlank()) return fallback
        val clean = raw.substring(0, minOf(raw.length, 14))
        return try {
            SimpleDateFormat("yyyyMMddHHmmss", Locale.CHINA).parse(clean)?.time ?: fallback
        } catch (e: Exception) { fallback }
    }

    private fun parsePipeText(body: String, day: Date): List<EpgItem> {
        val out = mutableListOf<EpgItem>()
        val dayStr = fmtDate(day)
        for (line in body.lineSequence()) {
            val parts = line.trim().split('|')
            if (parts.size < 3) continue
            val start = parseLoose(parts[0], day, dayStr) ?: continue
            val end = parseLoose(parts[1], day, dayStr) ?: continue
            if (end > start) out.add(EpgItem(start, end, parts[2].trim()))
        }
        return out.sortedBy { it.start }
    }

    private fun parseLoose(s: String, day: Date, dayStr: String): Long? = try {
        val t = s.trim()
        when {
            t.length > 10 -> SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).parse(t)?.time
            else -> SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .parse("$dayStr $t")?.time
        }
    } catch (e: Exception) { null }

    /** 当前正在播出的节目 */
    fun currentProgram(items: List<EpgItem>, now: Long = System.currentTimeMillis()): EpgItem? =
        items.firstOrNull { now >= it.start && now < it.end }

    private fun trimCache() {
        if (cache.size > 300) cache.clear()
    }

    /** 清空节目单缓存（切换 EPG 接口/线路后调用，避免命中旧数据） */
    fun clearCache() = cache.clear()

    companion object {
        private val df = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        fun fmtDate(d: Date): String = df.format(d)
    }
}
