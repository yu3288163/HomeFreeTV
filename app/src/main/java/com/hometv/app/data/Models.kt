package com.hometv.app.data

/** 一个频道的一条播放线路 */
data class SourceLine(val url: String, val ua: String? = null)

/** 频道：归属分类，含多条线路（多源） */
data class Channel(
    val name: String,
    val category: String,
    val sources: MutableList<SourceLine>,
    var number: Int = 0
) {
    var lastGoodLine: Int = -1
}

/** 分类 */
data class Category(val name: String, val channels: MutableList<Channel> = mutableListOf())

/** EPG 节目条目（时间戳：毫秒） */
data class EpgItem(val start: Long, val end: Long, val title: String) {
    fun spanText(): String {
        val f = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
        return f.format(java.util.Date(start)) + " - " + f.format(java.util.Date(end)) + "  " + title
    }
}

/** 频道列表解析结果 */
data class SourceData(val categories: List<Category>, val channelCount: Int)
