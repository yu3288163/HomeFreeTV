package com.hometv.app.player

import android.content.Context
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import com.hometv.app.data.Channel
import com.hometv.app.data.SettingsStore
import com.hometv.app.data.SourceLine
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 播放管理器：Media3/ExoPlayer 封装。
 * - 多线路：出错或缓冲超时自动切下一条
 * - 记忆多源：记住每个频道上次成功的线路
 * - 画面比例 / 解码模式 / UA
 */
class PlayerManager(context: Context, private val settings: SettingsStore) {

    interface Listener {
        fun onPlaying(source: SourceLine, lineIndex: Int)
        fun onError(msg: String)
        fun onBuffering(loading: Boolean)
    }

    var listener: Listener? = null

    private val handler = Handler(Looper.getMainLooper())
    private val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(settings.userAgent)
        .setConnectTimeoutMs(8_000)
        .setReadTimeoutMs(10_000)
        .setAllowCrossProtocolRedirects(true)

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .apply {
            // 断流控制：按 K 值近似加大 Loader/缓冲时长（30K→30s/60s）
            breakCfg()?.let { (k, _) ->
                setLoadControl(
                    DefaultLoadControl.Builder()
                        .setBufferDurationsMs(
                            k * 1000, k * 2000, 1_500,
                            (k * 200).coerceAtLeast(2_000)
                        )
                        .build()
                )
            }
        }
        // FongMi 同款：ffmpeg 软解渲染器优先（nextlib），音频解码兜底任何怪格式
        .setRenderersFactory(
            NextRenderersFactory(context)
                .setAudioPrefer(true)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        )
        .setMediaSourceFactory(
            // FongMi 同款：TS 提取器启用非标音频流（咪咕 H.265 直播的 LATM/DTS 音频）+ 10 倍时间戳搜索窗口
            DefaultMediaSourceFactory(
                DefaultDataSource.Factory(context, httpFactory),
                DefaultExtractorsFactory()
                    .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS)
                    .setTsExtractorTimestampSearchBytes(TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES * 10)
            )
        )
        .build()
        .apply { setPlayWhenReady(true) }

    private var currentChannel: Channel? = null
    private var lineIndex = 0

    /** 当前播放线路索引（供“线路选择”列表高亮当前项） */
    val currentLineIndex: Int get() = lineIndex
    private var switching = false
    private var bufferStartAt = 0L

    /** 断流控制已重载次数（同一频道超过 2 次换下一线路） */
    private var breakRetries = 0
    private var posTick = 0

    private val bufferWatch = object : Runnable {
        override fun run() {
            val bcfg = breakCfg()
            if (bcfg != null) {
                // 断流控制：缓冲超过配置秒数 → 等待后重载当前源，超过 2 次换下一线路
                val (_, sec) = bcfg
                if (player.isPlaying.not() &&
                    player.playbackState == Player.STATE_BUFFERING && bufferStartAt > 0 &&
                    System.currentTimeMillis() - bufferStartAt >= sec * 1000L
                ) {
                    if (breakRetries < 2) {
                        breakRetries++
                        replay()
                    } else switchNextLine("断流重载失败")
                    return
                }
            } else {
                val timeoutSec = settings.timeoutSwitch
                if (timeoutSec > 0 && player.isPlaying.not() &&
                    player.playbackState == Player.STATE_BUFFERING && bufferStartAt > 0
                ) {
                    if (System.currentTimeMillis() - bufferStartAt >= timeoutSec * 1000L) {
                        switchNextLine("播放超时")
                        return
                    }
                }
            }
            saveProgressTick()
            handler.postDelayed(this, 1_000)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> {
                        if (bufferStartAt == 0L) bufferStartAt = System.currentTimeMillis()
                        listener?.onBuffering(true)
                    }
                    Player.STATE_READY -> {
                        bufferStartAt = 0L
                        switching = false
                        breakRetries = 0
                        listener?.onBuffering(false)
                        currentChannel?.let {
                            listener?.onPlaying(it.sources[lineIndex], lineIndex)
                            if (settings.rememberSource) settings.rememberLine(it.name, lineIndex)
                            if (settings.rememberProgress)
                                settings.rememberPos(it.name, player.currentPosition.coerceAtLeast(0L))
                        }
                    }
                    Player.STATE_IDLE -> {}
                    Player.STATE_ENDED -> switchNextLine("播放结束")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // 断流控制：等待配置秒数后重载当前源；超过 2 次换下一线路
                val cfg = breakCfg()
                if (cfg != null && breakRetries < 2) {
                    breakRetries++
                    handler.postDelayed({ replay() }, cfg.second * 1000L)
                } else {
                    switchNextLine(error.errorCodeName)
                }
            }
        })
        handler.post(bufferWatch)
    }

    /** 播放频道：优先记忆线路 */
    fun play(channel: Channel) {
        saveProgress()
        currentChannel = channel
        lineIndex = if (settings.rememberSource) {
            val r = settings.rememberedLine(channel.name)
            if (r in channel.sources.indices) r else channel.lastGoodLine.coerceAtLeast(0)
        } else channel.lastGoodLine.coerceAtLeast(0)
        startCurrent()
    }

    fun playLine(channel: Channel, index: Int) {
        saveProgress()
        currentChannel = channel
        lineIndex = index.coerceIn(0, channel.sources.size - 1)
        startCurrent()
    }

    private fun startCurrent() {
        val ch = currentChannel ?: return
        if (ch.sources.isEmpty()) return
        switching = false
        bufferStartAt = 0L
        val src = ch.sources[lineIndex]
        if (src.url.startsWith("tvbus") || src.url.startsWith("force") || src.url.startsWith("p3p", true)) {
            // P2P 协议流需要专用引擎，当前版本不支持
            listener?.onError("P2P 协议源暂不支持：${src.url.take(40)}")
            return
        }
        val url = src.url
        val mime = guessMime(url)
        // 记忆进度：跳转到上次播放位置
        val startPos = if (settings.rememberProgress) settings.rememberedPos(ch.name) else 0L
        if (mime != null) {
            applyMedia(url, mime, startPos)
        } else {
            // 无后缀 URL（如 125 源 /migu?id=xx）302 后可能是 HLS：后台嗅探后再选数据源
            val gen = ++startGen
            Thread {
                val sniffed = sniffMime(url)
                handler.post { if (gen == startGen) applyMedia(url, sniffed, startPos) }
            }.start()
        }
    }

    /** 代际计数：嗅探期间用户切台则丢弃过期结果 */
    private var startGen = 0

    private fun applyMedia(url: String, mime: String?, startPos: Long) {
        val item = MediaItem.Builder().setUri(url)
            .setMimeType(mime)
            .build()
        if (startPos > 0L) player.setMediaItem(item, startPos) else player.setMediaItem(item)
        player.prepare()
        player.play()
    }

    /** 按 URL 后缀推断 mime */
    private fun guessMime(url: String): String? = when {
        url.contains(".m3u8", true) -> MimeTypes.APPLICATION_M3U8
        url.contains(".mpd", true) -> MimeTypes.APPLICATION_MPD
        else -> null
    }

    /** 无后缀时的内容嗅探：content-type 或首字节 #EXTM3U 判 HLS，识别不了返回 null 走 progressive */
    private fun sniffMime(url: String): String? = try {
        sniffClient.newCall(
            Request.Builder().url(url).header("User-Agent", settings.userAgent.ifBlank { SettingsStore.DEFAULT_UA }).build()
        ).execute().use { resp ->
            val ct = resp.header("Content-Type") ?: ""
            if (ct.contains("mpegurl", true)) {
                MimeTypes.APPLICATION_M3U8
            } else {
                val buf = ByteArray(256)
                var n = 0
                resp.body?.byteStream()?.use { s ->
                    while (n < buf.size) {
                        val r = s.read(buf, n, buf.size - n)
                        if (r < 0) break
                        n += r
                    }
                } ?: 0
                if (n > 0 && String(buf, 0, n, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) {
                    MimeTypes.APPLICATION_M3U8
                } else null
            }
        }
    } catch (e: Exception) {
        null
    }

    private val sniffClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun switchNextLine(reason: String) {
        val ch = currentChannel ?: return
        if (ch.sources.size <= 1 || switching) {
            listener?.onError(reason)
            return
        }
        switching = true
        lineIndex = (lineIndex + 1) % ch.sources.size
        handler.postDelayed({ startCurrent() }, 500)
    }

    fun replay() = startCurrent()

    /** 直接播放一个 URL（回看/时移 playseek 用），与 startCurrent 相同的 mime 推断+嗅探逻辑 */
    fun playDirect(url: String) {
        val mime = guessMime(url)
        if (mime != null) {
            applyMedia(url, mime, 0L)
        } else {
            val gen = ++startGen
            Thread {
                val sniffed = sniffMime(url)
                handler.post { if (gen == startGen) applyMedia(url, sniffed, 0L) }
            }.start()
        }
    }

    fun release() {
        saveProgress()
        handler.removeCallbacksAndMessages(null)
        player.release()
    }

    /** 断流控制配置：null=关闭，否则 (码率阈值K, 超时秒) */
    private fun breakCfg(): Pair<Int, Int>? {
        val k = settings.stallK
        val sec = settings.stallSec
        if (k <= 0 || sec <= 0) return null
        return k to sec
    }

    /** 立即更新播放器 UserAgent（接口设置-UserAgent） */
    fun updateUserAgent(ua: String) {
        httpFactory.setUserAgent(ua.ifBlank { SettingsStore.DEFAULT_UA })
    }

    /** 记忆进度：切台/退出前保存当前频道播放位置 */
    private fun saveProgress() {
        if (settings.rememberProgress && player.isPlaying) {
            currentChannel?.let {
                settings.rememberPos(it.name, player.currentPosition.coerceAtLeast(0L))
            }
        }
    }

    private fun saveProgressTick() {
        posTick++
        if (settings.rememberProgress && player.isPlaying && posTick % 5 == 0) saveProgress()
    }

    /** 网速采样（KB/s），依赖 TrafficStats 总量差值 */
    private var lastBytes = TrafficStats.getTotalRxBytes()
    private var lastAt = System.currentTimeMillis()
    fun sampleSpeed(): String {
        val now = System.currentTimeMillis()
        val bytes = TrafficStats.getTotalRxBytes()
        val kb = (bytes - lastBytes) / 1024.0 / ((now - lastAt) / 1000.0)
        lastBytes = bytes; lastAt = now
        return if (kb >= 1024) String.format("%.1f MB/s", kb / 1024) else String.format("%.0f KB/s", kb)
    }

    /** 画面比例：映射到 PlayerView resize mode（0 适应 1 16:9 2 4:3 3 铺满 4 拉伸） */
    fun resizeModeFor(mode: Int): Int = when (mode) {
        3 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
        4 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
        else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    fun aspectFor(mode: Int): Float? = when (mode) {
        1 -> 16f / 9f
        2 -> 4f / 3f
        else -> null
    }
}
