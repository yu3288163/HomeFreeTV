package com.hometv.app.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 全部设置项，键名与原版功能一一对应。
 */
class SettingsStore(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("freetv_settings", Context.MODE_PRIVATE)

    var channelUrl: String
        get() = sp.getString(KEY_CHANNEL_URL, "") ?: ""
        set(v) = sp.edit().putString(KEY_CHANNEL_URL, v).apply()

    /** 节目二线地址（可留空）：线路设置里切换整个频道清单 */
    var channelUrl2: String
        get() = sp.getString(KEY_CHANNEL_URL2, "") ?: ""
        set(v) = sp.edit().putString(KEY_CHANNEL_URL2, v).apply()

    /** 节目三线地址（可留空）：线路设置里切换整个频道清单 */
    var channelUrl3: String
        get() = sp.getString(KEY_CHANNEL_URL3, "") ?: ""
        set(v) = sp.edit().putString(KEY_CHANNEL_URL3, v).apply()

    /** 当前节目线路：-1=后台套餐频道（默认）0=一线 1=二线 2=三线（原版 DIYP：整份清单切换） */
    var channelLine: Int
        get() = sp.getInt(KEY_CHANNEL_LINE, -1)
        set(v) = sp.edit().putInt(KEY_CHANNEL_LINE, v).apply()

    var customUrl: String
        get() = sp.getString(KEY_CUSTOM_URL, "") ?: ""
        set(v) = sp.edit().putString(KEY_CUSTOM_URL, v).apply()

    var epgUrl: String
        get() {
            // 旧默认 cc.xml 已失效（302 跳转目标不可达），自动迁移到 diyp 单频道接口
            val stored = sp.getString(KEY_EPG_URL, null) ?: return DEFAULT_EPG_URL
            return if (stored == LEGACY_EPG_URL) DEFAULT_EPG_URL else stored
        }
        set(v) = sp.edit().putString(KEY_EPG_URL, v).apply()

    var epgUrl2: String
        get() = sp.getString(KEY_EPG_URL2, "") ?: ""
        set(v) = sp.edit().putString(KEY_EPG_URL2, v).apply()

    var epgUrl3: String
        get() = sp.getString(KEY_EPG_URL3, "") ?: ""
        set(v) = sp.edit().putString(KEY_EPG_URL3, v).apply()

    /** 当前 EPG 线路：0/1/2 对应 一线/二线/三线 */
    var epgLine: Int
        get() = sp.getInt(KEY_EPG_LINE, 0)
        set(v) = sp.edit().putInt(KEY_EPG_LINE, v).apply()

    /** 设置入口密码，空 = 不启用 */
    var password: String
        get() = sp.getString(KEY_PASSWORD, "") ?: ""
        set(v) = sp.edit().putString(KEY_PASSWORD, v).apply()

    /** 后台对接地址（如 http://192.168.1.100/mytv_admin/api.php），默认启用后台对接；用户在设置里填其他地址会覆盖 */
    var backendUrl: String
        get() {
            val stored = sp.getString(KEY_BACKEND_URL, "") ?: ""
            return if (stored.isNotEmpty()) stored else DEFAULT_BACKEND_URL
        }
        set(v) = sp.edit().putString(KEY_BACKEND_URL, v).apply()

    /** 后台授权码，空 = 游客模式 */
    var authCode: String
        get() = sp.getString(KEY_AUTH_CODE, "") ?: ""
        set(v) = sp.edit().putString(KEY_AUTH_CODE, v).apply()

    /** 频道来源：true = 启用后台对接（后台优先）；false = 仅使用本地填写的节目地址 */
    var backendEnabled: Boolean
        get() = sp.getBoolean(KEY_BACKEND_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_BACKEND_ENABLED, v).apply()

    /** 用户在设置里填过自定义 EPG（填过后后台 EPG 线路不再覆盖） */
    var epgCustom: Boolean
        get() = sp.getBoolean(KEY_EPG_CUSTOM, false)
        set(v) = sp.edit().putBoolean(KEY_EPG_CUSTOM, v).apply()

    /** Web 传源控制台开关（重启后生效） */
    var webPush: Boolean
        get() = sp.getBoolean(KEY_WEB_PUSH, false)
        set(v) = sp.edit().putBoolean(KEY_WEB_PUSH, v).apply()

    /** 清除所有数据（节目地址、收藏、预约等） */
    fun clearAll() = sp.edit().clear().apply()

    var userAgent: String
        get() = sp.getString(KEY_UA, DEFAULT_UA) ?: DEFAULT_UA
        set(v) = sp.edit().putString(KEY_UA, v).apply()

    var splashUrl: String
        get() = sp.getString(KEY_SPLASH, "") ?: ""
        set(v) = sp.edit().putString(KEY_SPLASH, v).apply()

    var exitImageUrl: String
        get() = sp.getString(KEY_EXIT_IMG, "") ?: ""
        set(v) = sp.edit().putString(KEY_EXIT_IMG, v).apply()

    /** 启动背景地址（主菜单-接口设置） */
    var bootBgUrl: String
        get() = sp.getString(KEY_BOOT_BG, "") ?: ""
        set(v) = sp.edit().putString(KEY_BOOT_BG, v).apply()

    /** 超时换源：秒，0 = 不切换 */
    var timeoutSwitch: Int
        get() = sp.getInt(KEY_TIMEOUT, 10)
        set(v) = sp.edit().putInt(KEY_TIMEOUT, v).apply()

    /** 解码方式 0=自动 1=硬解优先 */
    var decodeMode: Int
        get() = sp.getInt(KEY_DECODE, 0)
        set(v) = sp.edit().putInt(KEY_DECODE, v).apply()

    /** 画面比例 0=适应 1=16:9 2=4:3 3=铺满 4=拉伸 */
    var aspectMode: Int
        get() = sp.getInt(KEY_ASPECT, 0)
        set(v) = sp.edit().putInt(KEY_ASPECT, v).apply()

    var lastCategory: Int
        get() = sp.getInt(KEY_LAST_CAT, 0)
        set(v) = sp.edit().putInt(KEY_LAST_CAT, v).apply()

    var lastChannel: Int
        get() = sp.getInt(KEY_LAST_CH, 0)
        set(v) = sp.edit().putInt(KEY_LAST_CH, v).apply()

    var showEpg: Boolean
        get() = sp.getBoolean(KEY_SHOW_EPG, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_EPG, v).apply()

    var showCatchupList: Boolean
        get() = sp.getBoolean(KEY_CATCHUP, true)
        set(v) = sp.edit().putBoolean(KEY_CATCHUP, v).apply()

    var showTime: Boolean
        get() = sp.getBoolean(KEY_SHOW_TIME, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_TIME, v).apply()

    var showSpeed: Boolean
        get() = sp.getBoolean(KEY_SHOW_SPEED, false)
        set(v) = sp.edit().putBoolean(KEY_SHOW_SPEED, v).apply()

    var showProgramInfo: Boolean
        get() = sp.getBoolean(KEY_SHOW_INFO, true)
        set(v) = sp.edit().putBoolean(KEY_SHOW_INFO, v).apply()

    var hideChannelNumber: Boolean
        get() = sp.getBoolean(KEY_HIDE_NUM, false)
        set(v) = sp.edit().putBoolean(KEY_HIDE_NUM, v).apply()

    var eyeCare: Boolean
        get() = sp.getBoolean(KEY_EYE_CARE, false)
        set(v) = sp.edit().putBoolean(KEY_EYE_CARE, v).apply()

    var classicList: Boolean
        get() = sp.getBoolean(KEY_CLASSIC_LIST, false)
        set(v) = sp.edit().putBoolean(KEY_CLASSIC_LIST, v).apply()

    var crossCategory: Boolean
        get() = sp.getBoolean(KEY_CROSS_CAT, false)
        set(v) = sp.edit().putBoolean(KEY_CROSS_CAT, v).apply()

    var invertSwitch: Boolean
        get() = sp.getBoolean(KEY_INVERT, false)
        set(v) = sp.edit().putBoolean(KEY_INVERT, v).apply()

    var rememberSource: Boolean
        get() = sp.getBoolean(KEY_REMEMBER_SRC, true)
        set(v) = sp.edit().putBoolean(KEY_REMEMBER_SRC, v).apply()

    var bootAutoStart: Boolean
        get() = sp.getBoolean(KEY_BOOT, false)
        set(v) = sp.edit().putBoolean(KEY_BOOT, v).apply()

    var quickExit: Boolean
        get() = sp.getBoolean(KEY_QUICK_EXIT, false)
        set(v) = sp.edit().putBoolean(KEY_QUICK_EXIT, v).apply()

    /** 记忆进度：记住每个频道播放位置，再次播放时跳转 */
    var rememberProgress: Boolean
        get() = sp.getBoolean(KEY_REMEMBER_POS, false)
        set(v) = sp.edit().putBoolean(KEY_REMEMBER_POS, v).apply()

    /** 台标设置：左上角显示当前台名水印 */
    var showLogo: Boolean
        get() = sp.getBoolean(KEY_SHOW_LOGO, false)
        set(v) = sp.edit().putBoolean(KEY_SHOW_LOGO, v).apply()

    var timeshift: Boolean
        get() = sp.getBoolean(KEY_TIMESHIFT, true)
        set(v) = sp.edit().putBoolean(KEY_TIMESHIFT, v).apply()

    var exitConfirm: Boolean
        get() = sp.getBoolean(KEY_EXIT_CONFIRM, true)
        set(v) = sp.edit().putBoolean(KEY_EXIT_CONFIRM, v).apply()

    /** 断流控制：码率阈值 KB/s，0 = 关闭重载 */
    var stallK: Int
        get() = sp.getInt(KEY_STALL_K, 0)
        set(v) = sp.edit().putInt(KEY_STALL_K, v).apply()

    /** 断流控制：持续秒数 */
    var stallSec: Int
        get() = sp.getInt(KEY_STALL_SEC, 0)
        set(v) = sp.edit().putInt(KEY_STALL_SEC, v).apply()

    /** 台标文字，空 = 不显示 */
    var stationLabel: String
        get() = sp.getString(KEY_STATION_LABEL, "") ?: ""
        set(v) = sp.edit().putString(KEY_STATION_LABEL, v).apply()

    /** 玩转原力（原版开关，仅存储） */
    var funForce: Boolean
        get() = sp.getBoolean(KEY_FUN_FORCE, false)
        set(v) = sp.edit().putBoolean(KEY_FUN_FORCE, v).apply()

    /** 记住上次线路（多源） */
    fun rememberLine(channelName: String, lineIndex: Int) =
        sp.edit().putInt(PREFIX_LINE + channelName, lineIndex).apply()

    fun rememberedLine(channelName: String): Int =
        sp.getInt(PREFIX_LINE + channelName, -1)

    /** 记忆播放进度 */
    fun rememberPos(name: String, posMs: Long) =
        sp.edit().putLong(PREFIX_POS + name, posMs).apply()

    fun rememberedPos(name: String): Long = sp.getLong(PREFIX_POS + name, 0L)

    /** 清除源记忆数据（线路记忆 + 播放进度） */
    fun clearPlaybackData() {
        val e = sp.edit()
        for (k in sp.all.keys) {
            if (k.startsWith(PREFIX_LINE) || k.startsWith(PREFIX_POS)) e.remove(k)
        }
        e.apply()
    }

    /** 收藏 */
    fun isFavorite(name: String) = sp.getBoolean(PREFIX_FAV + name, false)
    fun toggleFavorite(name: String) =
        sp.edit().putBoolean(PREFIX_FAV + name, !isFavorite(name)).apply()

    /** 预约（提醒时间戳） */
    fun appointment(name: String): Long = sp.getLong(PREFIX_APPT + name, 0L)
    fun setAppointment(name: String, time: Long) =
        sp.edit().putLong(PREFIX_APPT + name, time).apply()

    fun allAppointments(): Map<String, Long> {
        val out = mutableMapOf<String, Long>()
        for ((k, v) in sp.all) {
            if (k.startsWith(PREFIX_APPT) && v is Long && v > 0) out[k.removePrefix(PREFIX_APPT)] = v
        }
        return out
    }

    companion object {
        /** 默认后台地址（10.0.2.2 = 模拟器访问宿主机；9090 站点根目录即 mytv_admin），backendUrl 为空时生效 */
        const val DEFAULT_BACKEND_URL = "http://10.0.2.2:9090/api.php"
        const val DEFAULT_UA = "okhttp/4.12.0"

        /** 默认 EPG 地址（51zmt DIYP 单频道接口；整包 cc.xml 已 302 跳转失效） */
        const val DEFAULT_EPG_URL = "http://epg.51zmt.top:8000/api/diyp/?ch={ch}&date={date}"

        /** 旧版默认 EPG（整包 XMLTV，已失效，读取时自动迁移） */
        const val LEGACY_EPG_URL = "http://epg.51zmt.top:8000/cc.xml"
        private const val KEY_CHANNEL_URL = "channel_url"
        private const val KEY_CHANNEL_URL2 = "channel_url2"
        private const val KEY_CHANNEL_URL3 = "channel_url3"
        private const val KEY_CHANNEL_LINE = "channel_line"
        private const val KEY_CUSTOM_URL = "custom_url"
        private const val KEY_EPG_URL = "epg_url"
        private const val KEY_EPG_URL2 = "epg_url2"
        private const val KEY_EPG_URL3 = "epg_url3"
        private const val KEY_EPG_LINE = "epg_line"
        private const val KEY_PASSWORD = "password"
        private const val KEY_BACKEND_URL = "backend_url"
        private const val KEY_AUTH_CODE = "auth_code"
        private const val KEY_BACKEND_ENABLED = "backend_enabled"
        private const val KEY_EPG_CUSTOM = "epg_custom"
        private const val KEY_WEB_PUSH = "web_push"
        private const val KEY_UA = "user_agent"
        private const val KEY_SPLASH = "splash_url"
        private const val KEY_EXIT_IMG = "exit_img_url"
        private const val KEY_BOOT_BG = "boot_bg_url"
        private const val KEY_REMEMBER_POS = "remember_progress"
        private const val KEY_SHOW_LOGO = "show_logo"
        private const val KEY_TIMEOUT = "timeout_switch"
        private const val KEY_DECODE = "decode_mode"
        private const val KEY_ASPECT = "aspect_mode"
        private const val KEY_LAST_CAT = "last_category"
        private const val KEY_LAST_CH = "last_channel"
        private const val KEY_SHOW_EPG = "show_epg"
        private const val KEY_CATCHUP = "show_catchup"
        private const val KEY_SHOW_TIME = "show_time"
        private const val KEY_SHOW_SPEED = "show_speed"
        private const val KEY_SHOW_INFO = "show_info"
        private const val KEY_HIDE_NUM = "hide_num"
        private const val KEY_EYE_CARE = "eye_care"
        private const val KEY_CLASSIC_LIST = "classic_list"
        private const val KEY_CROSS_CAT = "cross_category"
        private const val KEY_INVERT = "invert_switch"
        private const val KEY_REMEMBER_SRC = "remember_source"
        private const val KEY_BOOT = "boot_autostart"
        private const val KEY_QUICK_EXIT = "quick_exit"
        private const val KEY_TIMESHIFT = "timeshift"
        private const val KEY_EXIT_CONFIRM = "exit_confirm"
        private const val KEY_STALL_K = "stall_k"
        private const val KEY_STALL_SEC = "stall_sec"
        private const val KEY_STATION_LABEL = "station_label"
        private const val KEY_FUN_FORCE = "fun_force"
        private const val PREFIX_LINE = "line_"
        private const val PREFIX_POS = "pos_"
        private const val PREFIX_FAV = "fav_"
        private const val PREFIX_APPT = "appt_"

        @Volatile private var instance: SettingsStore? = null
        fun get(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context.applicationContext).also { instance = it }
            }
    }
}
