package com.hometv.app.data

/**
 * 直播源解析器：自动识别两种格式。
 *
 * 1. DIYP txt（一行一条）：
 *   央视频道,#genre#            —— 分类行
 *   CCTV1,http://host/1.m3u8#http://host/2.m3u8   —— 频道行，多线路用 # 分隔
 *   CCTV1,http://host/1.m3u8                       —— 同名频道多行写法（推荐，
 *   CCTV1,http://host/2.m3u8                          便于维护），自动合并为多线路
 *
 * 2. M3U/M3U8：
 *   #EXTM3U
 *   #EXTINF:-1 tvg-name="..." group-title="央视频道",CCTV1
 *   http://host/1.m3u8
 *   （同名频道多条 EXTINF/地址同样自动合并为多线路）
 *
 * 以 # 开头的 DIYP 行视为注释。
 */
object SourceParser {

    fun parse(text: String): SourceData {
        return if (text.trimStart().startsWith("#EXTM3U", true)) parseM3U(text)
        else parseDiyp(text)
    }

    private fun isStreamUrl(s: String): Boolean = s.startsWith("http", true) ||
            s.startsWith("rtmp", true) || s.startsWith("rtsp", true) ||
            s.startsWith("rtp", true) || s.startsWith("udp", true) ||
            s.startsWith("tvbus", true) || s.startsWith("force", true) ||
            s.startsWith("p3p", true)

    // ---------- DIYP txt ----------

    private fun parseDiyp(text: String): SourceData {
        val categories = LinkedHashMap<String, Category>()
        var count = 0
        var current: Category? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") && !line.endsWith("#genre#")) continue
            val comma = line.indexOf(',')
            if (comma <= 0) continue
            val left = line.substring(0, comma).trim()
            val right = line.substring(comma + 1).trim()
            if (right == "#genre#") {
                current = categories.getOrPut(left) { Category(left) }
                continue
            }
            val sources = right.split('#')
                .map { it.trim() }
                .filter { isStreamUrl(it) }
                .map { SourceLine(it) }
            if (sources.isEmpty()) continue
            val cat = current ?: categories.getOrPut("默认分组") { Category("默认分组") }
            // 同名频道多行写法：合并为同频道的多线路（同地址去重）
            val existing = cat.channels.firstOrNull { it.name == left }
            if (existing != null) {
                sources.forEach { s -> if (existing.sources.none { it.url == s.url }) existing.sources.add(s) }
            } else {
                cat.channels.add(Channel(left, cat.name, sources.toMutableList(), number = ++count))
            }
        }
        val list = categories.values.filter { it.channels.isNotEmpty() }
        return SourceData(list, count)
    }

    // ---------- M3U / M3U8 ----------

    private fun parseM3U(text: String): SourceData {
        val categories = LinkedHashMap<String, Category>()
        var count = 0
        var pendingName = ""
        var pendingGroup = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("#EXTINF", true) -> {
                    pendingName = line.substringAfter(',', "").trim()
                    pendingGroup = Regex("group-title=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
                        .find(line)?.groupValues?.get(1)?.trim().orEmpty()
                }
                line.startsWith("#") -> {}
                else -> {
                    if (pendingName.isNotEmpty() && isStreamUrl(line)) {
                        val group = pendingGroup.ifBlank { "默认分组" }
                        val cat = categories.getOrPut(group) { Category(group) }
                        // 同名频道多条地址自动合并为多线路（同地址去重）
                        val existing = cat.channels.firstOrNull { it.name == pendingName }
                        if (existing != null) {
                            if (existing.sources.none { it.url == line }) existing.sources.add(SourceLine(line))
                        } else {
                            cat.channels.add(
                                Channel(pendingName, group, mutableListOf(SourceLine(line)), number = ++count)
                            )
                        }
                    }
                    pendingName = ""
                }
            }
        }
        val list = categories.values.filter { it.channels.isNotEmpty() }
        return SourceData(list, count)
    }
}
