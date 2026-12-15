package com.hometv.app.data

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.hometv.app.net.ApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 后台对接：
 * 1. verify_auth 授权验证（授权码留空 = 游客），携带设备信息；
 * 2. get_channels 拉取频道分组，转成现有 SourceData 模型（分类名去掉"_密码"后缀，
 *    模型无分类密码字段，密码部分忽略）；
 * 3. get_iptv_sources 拉取套餐备用源（仅记录后台下发的启用源，不与本地源合并）；
 * 4. get_epg 拉取 EPG 一/二/三线，写入设置（用户填过自定义 EPG 则不覆盖）。
 *
 * 频道为空即套餐未配置频道分类：保持空面板由界面提示，不回退本地/自定义源；
 * 仅后台不可达（网络异常/超时/verify 非 200）时由调用方回退本地源。
 *
 * 所有网络方法均为阻塞实现，必须在子线程调用。
 */
class BackendProvider(
    private val settings: SettingsStore,
    appContext: Context
) {

    private val appCtx: Context = appContext.applicationContext

    /** 对接结果：success=false 时 error 携带原因（后台 msg 或网络错误）；
     *  emptyByPolicy=true 表示后台可达且授权成功但频道为空（套餐未配置频道分类），
     *  此时不允许回退本地源，界面保持空面板并提示 */
    data class ConnectResult(
        val success: Boolean,
        val error: String?,
        val data: SourceData?,
        val emptyByPolicy: Boolean = false
    )

    /** 套餐内的备用 IPTV 源 */
    data class IptvSource(val id: Long, val name: String, val url: String)

    /** verify_auth 返回的实际授权码（游客时后台返回 GUEST） */
    @Volatile
    var verifiedAuthCode: String = ""
        private set

    /** 套餐到期时间（秒级时间戳，0 = 永不过期） */
    @Volatile
    var expireTime: Long = 0
        private set

    /** 套餐名称 */
    @Volatile
    var packageName: String = ""
        private set

    /** 套餐内的备用 IPTV 源列表 */
    @Volatile
    var sources: List<IptvSource> = emptyList()
        private set

    /** 短设备ID（昨天定的新算法）：TV-前缀 + ANDROID_ID 前8位大写，如 TV-2E46C9D3 */
    private val deviceId: String = "TV-" + (
        Settings.Secure.getString(
            appCtx.contentResolver, Settings.Secure.ANDROID_ID
        ) ?: Build.MODEL.hashCode().toString(16)
        ).take(8).uppercase()

    /** 设备名：API 25+ 读取系统设备名称，低版本用机型 */
    private val deviceName: String =
        if (Build.VERSION.SDK_INT >= 25)
            Settings.Global.getString(appContext.contentResolver, "device_name") ?: Build.MODEL
        else Build.MODEL

    /** 完整对接流程（阻塞）：verify_auth → EPG/备用源/频道 */
    fun connect(): ConnectResult {
        val base = resolveBackendUrl()
        if (base.isBlank()) return ConnectResult(false, "未配置后台地址", null)

        // 1. 授权验证（空授权码 = 游客）
        val verify = ApiClient.postAction(
            base, "verify_auth", mapOf(
                "auth_code" to settings.authCode.trim(),
                "device_id" to deviceId,
                "device_brand" to Build.BRAND,
                "device_model" to Build.MODEL,
                "device_name" to deviceName
            )
        )
        // 网络异常/超时/verify 非 200：由调用方回退本地源
        if (!verify.ok) return ConnectResult(false, verify.msg, null)
        val vd = verify.body?.optJSONObject("data")
        verifiedAuthCode = vd?.optString("auth_code", "").orEmpty()
            .ifBlank { settings.authCode.trim().ifBlank { GUEST_CODE } }
        expireTime = vd?.optLong("expire_time", 0) ?: 0
        packageName = vd?.optString("package_name", "").orEmpty()

        // 2. EPG 线路（用户填过自定义 EPG 时保留用户设置）
        applyBackendEpg(base)

        // 3. 套餐备用源列表（仅记录后台下发的启用源，不与本地源合并轮询）
        loadSources(base)

        // 4. 频道分组 → SourceData（后台已按套餐严格过滤）
        val (data, err) = loadChannels(base)
        if (data != null && data.channelCount > 0) return ConnectResult(true, null, data)
        if (data != null) {
            // 后台可达且授权成功，但套餐未配置频道分类：保持空面板，不回退本地/自定义源
            return ConnectResult(false, "套餐未配置频道分类", null, emptyByPolicy = true)
        }
        // get_channels 网络失败/格式异常：视为后台不可用，由调用方回退本地源
        return ConnectResult(false, err ?: "后台未返回任何频道", null)
    }

    /** 设置（后台地址/授权码）变更后清除已验证状态，下次连接重新 verify */
    fun resetAuth() {
        verifiedAuthCode = ""
    }

    /**
     * 默认地址 10.0.2.2 仅 Android 模拟器可达，真机电视盒子不通。
     * 真机上自动发现局域网后台：先快探网关/网段.1，失败则并发扫描本网段
     * x.x.x.1~254 的 9090 端口；找到即持久化，之后不再扫描。
     * 用户在设置里填过地址则完全不干预。
     */
    private fun resolveBackendUrl(): String {
        val base = settings.backendUrl.trim()
        if (!base.contains("10.0.2.2")) return base
        // 1) 快探：网关 + 网段.1
        for (host in lanCandidates()) {
            val candidate = "http://$host:9090/api.php"
            if (probeBackend(candidate)) {
                settings.backendUrl = candidate
                return candidate
            }
        }
        // 2) 全网段并发扫描（60 并发，单机 1s 超时，总上限约 12s）
        scanLanForBackend()?.let {
            settings.backendUrl = it
            return it
        }
        return base
    }

    /** 探测某地址是否为本后台（verify_auth 带 API Key 返回 code=200） */
    private fun probeBackend(candidate: String): Boolean {
        return try {
            val conn = java.net.URL("$candidate?action=verify_auth").openConnection()
                as java.net.HttpURLConnection
            conn.connectTimeout = 1200
            conn.readTimeout = 1200
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("X-Api-Key", "mytv_secret_key_2024")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write("auth_code=".toByteArray()) }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            body.contains("\"code\":200")
        } catch (e: Exception) {
            false
        }
    }

    /** 并发扫描本网段 1~254，返回命中的后台地址（无则 null） */
    private fun scanLanForBackend(): String? {
        val own = ownIpv4() ?: return null
        val seg = own.substringBeforeLast('.')
        val pool = java.util.concurrent.Executors.newFixedThreadPool(60)
        val found = java.util.concurrent.atomic.AtomicReference<String?>()
        val latch = java.util.concurrent.CountDownLatch(254)
        for (i in 1..254) {
            val host = "$seg.$i"
            pool.execute {
                try {
                    val candidate = "http://$host:9090/api.php"
                    if (probeBackend(candidate)) found.compareAndSet(null, candidate)
                } catch (e: Exception) { /* 忽略 */ }
                finally { latch.countDown() }
            }
        }
        try { latch.await(12, java.util.concurrent.TimeUnit.SECONDS) } catch (e: InterruptedException) { }
        pool.shutdownNow()
        return found.get()
    }

    /** 本机局域网 IPv4（非回环），取第一个 */
    private fun ownIpv4(): String? {
        return try {
            val nis = java.net.NetworkInterface.getNetworkInterfaces()
            while (nis.hasMoreElements()) {
                for (ia in nis.nextElement().inetAddresses) {
                    if (!ia.isLoopbackAddress && ia is java.net.Inet4Address) return ia.hostAddress
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** 局域网快探候选：Wi-Fi 网关 + 各网卡网段.1 */
    private fun lanCandidates(): List<String> {
        val out = mutableListOf<String>()
        try {
            val wifi = appCtx
                .getSystemService(android.content.Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            val gw = wifi?.dhcpInfo?.gateway ?: 0
            if (gw != 0) {
                out.add(
                    "${gw and 0xff}.${(gw shr 8) and 0xff}.${(gw shr 16) and 0xff}.${(gw shr 24) and 0xff}"
                )
            }
        } catch (e: Exception) { /* 无 Wi-Fi/以太网盒子忽略 */ }
        ownIpv4()?.let { out.add("${it.substringBeforeLast('.')}.1") }
        return out.distinct()
    }

    /**
     * get_announcements：拉取启用的公告（含到期提醒 expire_remind）+ 二维码图片URL + 显示配置。
     * 原版行为：到期提醒由后台生成插入公告最前，id="expire_remind"
     */
    fun fetchAnnouncements(): AnnouncementsResult {
        val code = verifiedAuthCode
        if (code.isBlank()) return AnnouncementsResult()
        val resp = ApiClient.postAction(
            settings.backendUrl, "get_announcements",
            mapOf("auth_code" to code, "device_id" to deviceId)
        )
        if (!resp.ok) return AnnouncementsResult()
        val data = resp.body?.optJSONObject("data") ?: return AnnouncementsResult()
        val arr = data.optJSONArray("announcements")
        // 二维码显示配置
        val qcfg = data.optJSONObject("qrcode_config")
        val showWithExpire = qcfg?.optBoolean("show_with_expire", true) ?: true
        val showWithAnnounce = qcfg?.optBoolean("show_with_announce", false) ?: false
        // 二维码图片URL（后台相对路径 → 拼接后台域名）
        val qrcodeUrlRaw = data.optString("qrcode_url", "").trim()
        val qrcodeFull = if (qrcodeUrlRaw.isNotEmpty()) {
            try {
                if (qrcodeUrlRaw.startsWith("http://") || qrcodeUrlRaw.startsWith("https://")) qrcodeUrlRaw
                else {
                    val parsed = java.net.URL(settings.backendUrl)
                    val portSuffix = if (parsed.port > 0) ":${parsed.port}" else ""
                    val suffix = if (qrcodeUrlRaw.startsWith("/")) qrcodeUrlRaw else "/$qrcodeUrlRaw"
                    "${parsed.protocol}://${parsed.host}$portSuffix$suffix"
                }
            } catch (e: Exception) { qrcodeUrlRaw }
        } else ""
        val out = mutableListOf<Announcement>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val content = o.optString("content", "").trim()
            if (content.isBlank()) continue
            out.add(
                Announcement(
                    o.optString("id", ""), content,
                    o.optInt("displayTime", 5).coerceIn(1, 3600),
                    o.optInt("intervalTime", 1).coerceIn(1, 1440)
                )
            )
        }
        return AnnouncementsResult(out, qrcodeFull, showWithExpire, showWithAnnounce)
    }

    /** 心跳上报（播放期间每 5 分钟一次）：被踢下线/禁用/过期时回调 onKicked */
    fun sendHeartbeat(onKicked: ((msg: String) -> Unit)? = null) {        val code = verifiedAuthCode
        if (code.isBlank()) return
        CoroutineScope(Dispatchers.IO).launch {
            val resp = ApiClient.postAction(
                settings.backendUrl, "heartbeat",
                mapOf("device_id" to deviceId, "auth_code" to code)
            )
            if (!resp.ok || resp.code != 200) {
                val msg = resp.msg ?: "授权已失效"
                withContext(Dispatchers.Main) { onKicked?.invoke(msg) }
            }
        }
    }

    /** get_epg：data 列表按顺序即 EPG 一/二/三线 */
    private fun applyBackendEpg(base: String) {
        if (settings.epgCustom) return
        val resp = ApiClient.postAction(base, "get_epg", mapOf("auth_code" to verifiedAuthCode))
        if (!resp.ok) return
        val arr = resp.body?.optJSONArray("data") ?: return
        val urls = mutableListOf<String>()
        for (i in 0 until arr.length().coerceAtMost(3)) {
            urls.add(arr.optJSONObject(i)?.optString("url", "").orEmpty().trim())
        }
        while (urls.size < 3) urls.add("")
        settings.epgUrl = urls[0]
        settings.epgUrl2 = urls[1]
        settings.epgUrl3 = urls[2]
    }

    /** get_iptv_sources：data.sources = [{id,name,url}] */
    private fun loadSources(base: String) {
        val resp = ApiClient.postAction(base, "get_iptv_sources", mapOf("auth_code" to verifiedAuthCode))
        if (!resp.ok) {
            sources = emptyList()
            return
        }
        val arr: JSONArray = resp.body?.optJSONObject("data")?.optJSONArray("sources") ?: run {
            sources = emptyList()
            return
        }
        val list = mutableListOf<IptvSource>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url", "").trim()
            if (url.isNotBlank()) list.add(IptvSource(o.optLong("id", 0), o.optString("name", ""), url))
        }
        sources = list
    }

    /**
     * get_channels：data.groups = [{group:"分类名_密码", channels:[{id,name,logo,url}]}]
     * @return (频道数据, 失败原因)
     */
    private fun loadChannels(base: String): Pair<SourceData?, String?> {
        val resp = ApiClient.postAction(
            base, "get_channels",
            mapOf("auth_code" to verifiedAuthCode, "device_id" to deviceId)
        )
        if (!resp.ok) return Pair(null, resp.msg)
        val arr = resp.body?.optJSONObject("data")?.optJSONArray("groups")
            ?: return Pair(null, "后台频道数据格式异常")
        val cats = LinkedHashMap<String, Category>()
        var num = 0
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val rawGroup = g.optString("group", "").trim()
            if (rawGroup.isBlank()) continue
            // 分类名可能带"_密码"后缀：去掉最后一个下划线及其后的密码部分（模型无密码字段，忽略）
            val name = rawGroup.substringBeforeLast('_').trim().ifBlank { rawGroup }
            val cat = cats.getOrPut(name) { Category(name) }
            val chs = g.optJSONArray("channels") ?: continue
            for (j in 0 until chs.length()) {
                val c = chs.optJSONObject(j) ?: continue
                val chName = c.optString("name", "").trim()
                val url = c.optString("url", "").trim()
                if (chName.isBlank() || url.isBlank()) continue
                // 同名频道多条地址自动合并为多线路（同地址去重）；频道号按顺序编号（数字选台用）
                val existing = cat.channels.firstOrNull { it.name == chName }
                if (existing != null) {
                    if (existing.sources.none { it.url == url }) existing.sources.add(SourceLine(url))
                } else {
                    cat.channels.add(Channel(chName, name, mutableListOf(SourceLine(url)), number = ++num))
                }
            }
        }
        val list = cats.values.filter { it.channels.isNotEmpty() }
        return Pair(SourceData(list, num), null)
    }

    /**
     * 检查版本更新：调用 check_update 接口，对比后台最新版本与本机 versionCode。
     * @param currentVersionCode 本机 versionCode
     * @return 更新信息，null 表示无更新或请求失败
     */
    fun checkUpdate(currentVersionCode: Int): UpdateResult? {
        val base = resolveBackendUrl()
        if (base.isBlank()) return null
        val resp = ApiClient.postAction(
            base, "check_update",
            mapOf("version_code" to currentVersionCode.toString())
        )
        if (!resp.ok) return null
        val data = resp.body?.optJSONObject("data") ?: return null
        val hasUpdate = data.optBoolean("has_update", false)
        if (!hasUpdate) return null
        return UpdateResult(
            versionCode = data.optInt("version_code", 0),
            versionName = data.opt("version_name")?.toString()?.takeIf { it != JSONObject.NULL } ?: "",
            downloadUrl = data.opt("download_url")?.toString()?.takeIf { it != JSONObject.NULL } ?: "",
            forceUpdate = data.optBoolean("force_update", false),
            updateContent = data.opt("update_content")?.toString()?.takeIf { it != JSONObject.NULL } ?: ""
        )
    }

    companion object {
        /** 游客授权码（后台 verify_auth 对空码返回 GUEST） */
        const val GUEST_CODE = "GUEST"
    }
}

/** 版本更新结果 */
data class UpdateResult(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val forceUpdate: Boolean,
    val updateContent: String
)

/** 后台公告：displayTime=每次显示秒数，intervalTime=显示间隔分钟 */
data class Announcement(
    val id: String,
    val content: String,
    val displayTime: Int,
    val intervalTime: Int
)

/** get_announcements 完整返回：公告列表 + 二维码图片 + 显示配置（原版结构） */
data class AnnouncementsResult(
    val announcements: List<Announcement> = emptyList(),
    val qrcodeUrl: String = "",
    val qrcodeShowWithExpire: Boolean = true,
    val qrcodeShowWithAnnounce: Boolean = false
)
