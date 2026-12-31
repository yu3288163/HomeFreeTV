package com.hometv.app.ui

import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Button
import android.widget.TextView
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.hometv.app.App
import com.hometv.app.R
import com.hometv.app.data.Channel
import com.hometv.app.data.EpgItem
import com.hometv.app.data.SourceData
import com.hometv.app.player.PlayerManager
import com.hometv.app.server.WebConsoleServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 播放主界面：
 * - 左侧分类列表 + 中部频道列表（传统列表模式）
 * - EPG 面板（节目单 / 回看 / 预约）
 * - 数字选台、换台反转、超时换源、收藏
 * - 显示时间 / 网速 / 护眼模式 / 画中画
 */
class PlayerActivity : AppCompatActivity(), PlayerManager.Listener {

    private val app by lazy { application as App }
    private lateinit var playerManager: PlayerManager
    private lateinit var settings: com.hometv.app.data.SettingsStore

    private var sourceData: SourceData? = null
    private var channels: List<Channel> = emptyList()   // 当前分类下的频道
    private var categoryIndex = 0
    private var channelIndex = 0
    private val numberBuf = StringBuilder()
    private var epgCache: List<EpgItem> = emptyList()
    /** 当前正在回看的节目（null = 直播中） */
    private var catchupItem: EpgItem? = null
    /** 回放流 0 秒位置对应的真实时间（用于显示当前播放到的时刻） */
    private var catchupWallStart = 0L
    private var epgDayOffset = 0

    // 视图
    private lateinit var playerView: PlayerView
    private lateinit var rvCategory: RecyclerView
    private lateinit var rvChannel: RecyclerView
    private lateinit var rvEpg: RecyclerView
    private lateinit var panelChannels: View
    private lateinit var tvChannelName: TextView
    private lateinit var tvNowProgram: TextView
    private lateinit var tvClock: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvToast: TextView
    private lateinit var tvNumber: TextView
    private lateinit var tvChannelNum: TextView
    private lateinit var tvNext: TextView
    private lateinit var tvClockTop: TextView
    private lateinit var tvTsBadge: TextView
    private lateinit var tvPlayLine: TextView
    private lateinit var tvLogo: TextView
    private lateinit var tvStation: TextView
    private lateinit var tvLogoMark: TextView
    private lateinit var tvAnnouncement: TextView
    private lateinit var ivAnnounceQr: ImageView
    private lateinit var eyeCover: View
    private lateinit var panelEpg: View
    private lateinit var panelMenu: View
    private lateinit var panelSub: LinearLayout
    private lateinit var panelInfo: View
    private lateinit var panelStrip: View
    private lateinit var llDates: LinearLayout

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var epgAdapter: EpgAdapter

    private val ui = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            tvClockTop.text = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())
            if (settings.showSpeed) tvSpeed.text = playerManager.sampleSpeed()
            if (settings.showProgramInfo) {
                val cu = catchupItem
                if (cu != null) {
                    // 回看/时移状态：显示节目时段与当前播放到的真实时刻，信息条常驻提醒
                    val tf = SimpleDateFormat("HH:mm", Locale.CHINA)
                    val wall = Date(catchupWallStart + playerManager.player.currentPosition.coerceAtLeast(0))
                    tvNowProgram.text = "正在回放：${cu.title}（${tf.format(Date(cu.start))}-${tf.format(Date(cu.end))}）当前 ${tf.format(wall)}"
                    tvNext.text = ""
                    showInfoBar()
                } else {
                    tvNowProgram.text = app.epgRepo.currentProgram(epgCache)?.title ?: "暂无节目信息"
                    val cur = app.epgRepo.currentProgram(epgCache)
                    val next = epgCache.firstOrNull { it.start >= (cur?.end ?: 0L) }
                    tvNext.text = next?.title ?: ""
                }
            }
            ui.postDelayed(this, 1_000)
        }
    }

    @SuppressLint("CutPasteId")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = app.settings
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.player_view)
        rvCategory = findViewById(R.id.rv_category)
        rvChannel = findViewById(R.id.rv_channel)
        rvEpg = findViewById(R.id.rv_epg)
        panelChannels = findViewById(R.id.panel_channels)
        tvChannelName = findViewById(R.id.tv_channel_name)
        tvNowProgram = findViewById(R.id.tv_now_program)
        tvClock = findViewById(R.id.tv_clock)
        tvSpeed = findViewById(R.id.tv_speed)
        tvToast = findViewById(R.id.tv_toast)
        tvNumber = findViewById(R.id.tv_number)
        tvChannelNum = findViewById(R.id.tv_channel_num)
        tvNext = findViewById(R.id.tv_next_program)
        tvClockTop = findViewById(R.id.tv_clock_top)
        tvTsBadge = findViewById(R.id.tv_ts_badge)
        tvPlayLine = findViewById(R.id.tv_play_line)
        tvLogo = findViewById(R.id.tv_logo)
        tvStation = findViewById(R.id.tv_station_label)
        tvLogoMark = findViewById(R.id.tv_logo_mark)
        tvAnnouncement = findViewById(R.id.tv_announcement)
        ivAnnounceQr = findViewById(R.id.iv_announce_qr)
        panelStrip = findViewById(R.id.panel_strip)
        panelTimeshift = findViewById(R.id.panel_timeshift)
        seekTs = findViewById(R.id.seek_ts)
        tvTsTarget = findViewById(R.id.tv_ts_target)
        tvTsLive = findViewById(R.id.tv_ts_live)
        llDates = findViewById(R.id.ll_dates)
        val stripCatchup = findViewById<TextView>(R.id.tv_strip_catchup)
        val stripAppt = findViewById<TextView>(R.id.tv_strip_appt)
        stripCatchup.setOnClickListener { showEpgPanel() }
        stripAppt.setOnClickListener { showAppointmentList() }
        // 频道列表右移焦点到"回看"按钮
        rvChannel.nextFocusRightId = R.id.tv_strip_catchup
        stripCatchup.nextFocusLeftId = R.id.rv_channel
        stripAppt.nextFocusLeftId = R.id.rv_channel
        eyeCover = findViewById(R.id.eye_cover)
        panelEpg = findViewById(R.id.panel_epg)
        panelMenu = findViewById(R.id.panel_menu)
        panelSub = findViewById(R.id.panel_sub)
        panelInfo = findViewById(R.id.panel_info)
        applyClockVisibility()
        tvSpeed.visibility = if (settings.showSpeed) View.VISIBLE else View.GONE
        tvNowProgram.visibility = if (settings.showProgramInfo) View.VISIBLE else View.GONE
        eyeCover.visibility = if (settings.eyeCare) View.VISIBLE else View.GONE
        applyStationLabel()
        applyClockVisibility()

        playerManager = PlayerManager(this, settings)
        playerManager.listener = this
        playerView.player = playerManager.player
        playerView.useController = false
        playerView.resizeMode = playerManager.resizeModeFor(settings.aspectMode)
        // Web 控制台保存后立即重载频道（手机远程填写，无需重启）
        app.webServer.onSaved = {
            ui.post {
                app.backend.resetAuth()
                app.epgRepo.clearCache()
                epgCache = emptyList()
                tvToast("配置已更新，正在重新加载频道…")
                loadSource()
            }
        }
        // 触屏/模拟器鼠标：单击呼出频道面板，长按呼出主菜单
        playerView.setOnClickListener { togglePanels() }
        playerView.setOnLongClickListener { toggleMenu(); true }

        // 原版右侧 11 项主菜单
        findViewById<TextView>(R.id.menu_line).setOnClickListener { showLineDialog() }
        findViewById<TextView>(R.id.menu_aspect).setOnClickListener { showAspectDialog() }
        findViewById<TextView>(R.id.menu_decode).setOnClickListener { showDecodeDialog() }
        findViewById<TextView>(R.id.menu_timeout).setOnClickListener { showTimeoutDialog() }
        findViewById<TextView>(R.id.menu_manage).setOnClickListener { hidePanels(); showPanels() }
        findViewById<TextView>(R.id.menu_api).setOnClickListener { showApiSub() }
        findViewById<TextView>(R.id.menu_line_cfg).setOnClickListener { showLineCfgSub() }
        findViewById<TextView>(R.id.menu_display).setOnClickListener {
            hidePanels(); startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<TextView>(R.id.menu_pref).setOnClickListener { showPrefSub() }
        findViewById<TextView>(R.id.menu_break).setOnClickListener { showStallSub() }
        findViewById<TextView>(R.id.menu_ext).setOnClickListener { showExtSub() }
        findViewById<View>(R.id.panel_info).setOnLongClickListener { showExtendedMenu(); true }

        categoryAdapter = CategoryAdapter({ idx -> onCategoryPicked(idx) }, { idx -> onCategoryFocused(idx) })
        channelAdapter = ChannelAdapter(settings) { ch, idx -> onChannelPicked(idx) }
        epgAdapter = EpgAdapter(settings, ::playCatchup, ::askAppointment)

        rvCategory.layoutManager = LinearLayoutManager(this)
        rvChannel.layoutManager = LinearLayoutManager(this)
        rvEpg.layoutManager = LinearLayoutManager(this)
        rvCategory.adapter = categoryAdapter
        rvChannel.adapter = channelAdapter
        rvEpg.adapter = epgAdapter

        loadSource()

        ui.post(ticker)
        autoHidePanels()
    }

    /** 从显示设置返回时重新应用时钟开关 */
    override fun onResume() {
        super.onResume()
        if (::tvClockTop.isInitialized) applyClockVisibility()
    }

    private fun loadSource() {
        // 密码门（原版"请输入密码"）
        if (settings.password.isNotBlank() && !passwordOk) { askPassword(); return }
        ensurePermissions()
        // 线路设置选了本地节目线（0/1/2）时直接走本地清单，不连后台
        if (settings.channelLine >= 0) { loadLocalSource(); return }
        // 后台对接：开关启用且地址非空走后台（优先）；仅后台不可达（网络异常/超时/verify 非 200）才回退本地源；
        // 后台可达但频道为空（套餐未配置频道分类）时保持空面板，不静默回退。开关关闭或地址为空完全走本地流程
        if (settings.backendEnabled && settings.backendUrl.isNotBlank()) {
            tvToast("正在连接后台…")
            CoroutineScope(Dispatchers.IO).launch {
                val result = app.backend.connect()
                withContext(Dispatchers.Main) {
                    val data = result.data
                    if (result.success && data != null && data.channelCount > 0) {
                        tvToast(
                            if (app.backend.verifiedAuthCode == com.hometv.app.data.BackendProvider.GUEST_CODE)
                                "游客模式" else "授权成功"
                        )
                        sourceData = data
                        categoryIndex = settings.lastCategory.coerceIn(0, data.categories.size - 1)
                        channelIndex = settings.lastChannel
                        refreshCategory()
                        showChannels(true)
                        startHeartbeat()
                        startAnnouncements()
                        checkVersionUpdate()
                    } else if (result.emptyByPolicy) {
                        // 套餐未配置频道分类：若用户显式填写了节目地址/自定义源则使用之，否则保持空面板提示
                        if (settings.channelUrl.isNotBlank() || settings.customUrl.isNotBlank()) {
                            tvToast("套餐未配置频道分类，已使用接口设置的节目地址")
                            startHeartbeat()  // verify 已成功，保持心跳
                            startAnnouncements()
                            loadLocalSource()
                        } else {
                            tvToast(result.error ?: "套餐未配置频道分类")
                            sourceData = null
                            channels = emptyList()
                            categoryIndex = 0
                            channelIndex = 0
                            categoryAdapter.submit(emptyList(), 0)
                            channelAdapter.submit(emptyList(), 0)
                            showPanels()
                            startHeartbeat()  // verify 已成功，保持心跳
                            startAnnouncements()
                        }
                    } else {
                        // 后台不可达（网络异常/超时/verify 非 200）：回退本地源
                        tvToast(
                            if (settings.backendUrl.contains("10.0.2.2"))
                                "后台地址未配置（默认地址仅模拟器可用），请在 设置→后台地址 填写，暂用本地源"
                            else "后台不可用，已使用本地源"
                        )
                        startHeartbeat()  // verify 已成功时保持心跳；未成功时内部为空操作
                        loadLocalSource()
                    }
                }
            }
            return
        }
        loadLocalSource()
    }

    /** 版本检查：后台连接成功后调用，有新版本时弹窗提示 */
    private fun checkVersionUpdate() {
        val versionCode = try {
            packageManager.getPackageInfo(packageName, 0).versionCode
        } catch (e: Exception) { 0 }
        CoroutineScope(Dispatchers.IO).launch {
            val update = app.backend.checkUpdate(versionCode)
            withContext(Dispatchers.Main) {
                if (update != null && update.versionCode > versionCode) {
                    showUpdateDialog(update)
                }
            }
        }
    }

    /** 版本更新弹窗 */
    private fun showUpdateDialog(update: com.hometv.app.data.UpdateResult) {
        val dialogView = android.view.View.inflate(this, R.layout.dialog_update, null)
        val tvTitle = dialogView.findViewById(R.id.tv_update_title) as TextView
        val tvContent = dialogView.findViewById(R.id.tv_update_content) as TextView
        val btnDownload = dialogView.findViewById(R.id.btn_update_download) as Button
        val btnLater = dialogView.findViewById(R.id.btn_update_later) as Button

        tvTitle.text = "发现新版本 ${update.versionName}"
        tvContent.text = if (update.updateContent.isNotBlank()) update.updateContent else "有新版本可用，是否下载更新？"

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(!update.forceUpdate)
            .create()

        btnDownload.setOnClickListener {
            dialog.dismiss()
            downloadApk(update.downloadUrl, update.versionName, update.forceUpdate)
        }

        btnLater.setOnClickListener {
            dialog.dismiss()
            if (update.forceUpdate) {
                // 强制更新：用户点击稍后再次弹窗
                ui.postDelayed({ showUpdateDialog(update) }, 5000)
            }
        }

        dialog.show()
    }

    /** 在 App 内下载 APK，使用 OkHttp + 下载进度弹窗 */
    private fun downloadApk(url: String, versionName: String, forceUpdate: Boolean) {
        val dialogView = android.view.View.inflate(this, R.layout.dialog_downloading, null)
        val progressBar = dialogView.findViewById(R.id.progress_bar) as ProgressBar
        val tvProgress = dialogView.findViewById(R.id.tv_download_progress) as TextView

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(false)
            .create()
        dialog.show()

        val destFile = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "mytv_${versionName}.apk")

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val client = okhttp3.OkHttpClient()
                val request = okhttp3.Request.Builder().url(url).build()
                val response = client.newCall(request).execute()

                if (!response.isSuccessful) {
                    withContext(Dispatchers.Main) {
                        dialog.dismiss()
                        showDownloadError(forceUpdate)
                    }
                    return@launch
                }

                val input = response.body?.byteStream()
                val output = java.io.FileOutputStream(destFile)
                val buffer = ByteArray(4096)
                var total = 0L
                var read: Int
                val contentLength = response.body?.contentLength() ?: 1

                while (true) {
                    read = input?.read(buffer) ?: -1
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    total += read
                    val progress = (total * 100 / contentLength).toInt()
                    withContext(Dispatchers.Main) {
                        progressBar.progress = progress
                        tvProgress.text = "$progress%"
                    }
                }
                output.close()
                input?.close()

                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    if (total > 0) {
                        installApk(destFile)
                    } else {
                        showDownloadError(forceUpdate)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    showDownloadError(forceUpdate)
                }
            }
        }
    }

    private fun showDownloadError(forceUpdate: Boolean) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("下载失败")
            .setMessage("无法下载更新，请检查网络后重试")
            .setCancelable(!forceUpdate)
            .create()
        dialog.show()
        dialog.setButton(android.app.Dialog.BUTTON_POSITIVE, "重试") { _, _ -> checkVersionUpdate() }
        dialog.setButton(android.app.Dialog.BUTTON_NEGATIVE, "稍后") { _, _ ->
            if (forceUpdate) ui.postDelayed({ checkVersionUpdate() }, 5000)
        }
    }

    private fun installApk(file: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this,
            "com.hometv.app.fileprovider",
            file
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }

    /** 现有本地/网络源加载流程 */
    private fun loadLocalSource() {
        if (settings.channelUrl.isBlank() && settings.customUrl.isBlank() && settings.backendUrl.isBlank()) { showSourceDialog(); return }
        tvToast("加载频道中…")
        CoroutineScope(Dispatchers.IO).launch {
            val result = app.sourceRepo.loadWithReason(true)
            withContext(Dispatchers.Main) {
                val data = result.data
                if (data == null || data.channelCount == 0) {
                    tvToast(result.error ?: "频道加载失败，请检查节目地址")
                    showSourceDialog()
                    return@withContext
                }
                sourceData = data
                categoryIndex = settings.lastCategory.coerceIn(0, data.categories.size - 1)
                channelIndex = settings.lastChannel
                refreshCategory()
                showChannels(true)
            }
        }
    }

    // ---------- 后台心跳 ----------

    /** 播放期间每 5 分钟向后台上报一次心跳 */
    private val heartbeatRunnable: Runnable = object : Runnable {
        override fun run() {
            app.backend.sendHeartbeat(onKicked = { msg -> handleKicked(msg) })
            ui.postDelayed(this, HEARTBEAT_MS)
        }
    }

    /** 被强制下线/禁用/过期：停止播放并退出 */
    private fun handleKicked(msg: String) {
        ui.removeCallbacks(heartbeatRunnable)
        stopAnnouncements()
        playerManager.release()
        tvToast(msg)
        ui.postDelayed({ finishAffinity() }, 2000)
    }

    private fun startHeartbeat() {
        ui.removeCallbacks(heartbeatRunnable)
        ui.post(heartbeatRunnable)
    }

    // ---------- 后台公告（原版机制：轮播 显示N秒→隐藏→间隔→下一条；到期/公告时右上角显示后台二维码图片） ----------

    private var annJob: kotlinx.coroutines.Job? = null
    private var annQrBitmap: android.graphics.Bitmap? = null
    private var annQrLoadedUrl: String = ""

    private fun startAnnouncements() {
        if (annJob?.isActive == true) return
        annJob = CoroutineScope(Dispatchers.Main).launch {
            while (true) {
                val result = withContext(Dispatchers.IO) { app.backend.fetchAnnouncements() }
                val list = result.announcements
                if (list.isEmpty()) {
                    tvAnnouncement.visibility = View.GONE
                    ivAnnounceQr.visibility = View.GONE
                    delay(60_000)
                    continue
                }
                // 预加载二维码图片（后台下发的图片，只加载一次）
                val qrUrl = result.qrcodeUrl
                if (qrUrl.isNotBlank() && (annQrBitmap == null || annQrLoadedUrl != qrUrl)) {
                    val bmp = withContext(Dispatchers.IO) { loadImageBitmap(qrUrl) }
                    if (bmp != null) { annQrBitmap = bmp; annQrLoadedUrl = qrUrl }
                }
                // 轮播：显示N秒 → 隐藏 → 间隔秒 → 下一条（原版行为）
                for (a in list) {
                    tvAnnouncement.text = "📢 ${a.content}"
                    tvAnnouncement.visibility = View.VISIBLE
                    tvAnnouncement.isSelected = true   // marquee 滚动必要条件
                    // 原版：到期提醒按 show_with_expire、普通公告按 show_with_announce 决定右上角二维码
                    val showQr = annQrBitmap != null && annQrLoadedUrl == qrUrl && qrUrl.isNotBlank() &&
                            (if (a.id == "expire_remind") result.qrcodeShowWithExpire else result.qrcodeShowWithAnnounce)
                    if (showQr) ivAnnounceQr.visibility = View.VISIBLE else ivAnnounceQr.visibility = View.GONE
                    annQrBitmap?.let { ivAnnounceQr.setImageBitmap(it) }
                    delay(a.displayTime * 1000L)
                    tvAnnouncement.visibility = View.GONE
                    ivAnnounceQr.visibility = View.GONE
                    delay(a.intervalTime * 1000L)
                }
                delay(30_000)
            }
        }
    }

    /** HTTP 拉取图片（后台公告二维码） */
    private fun loadImageBitmap(url: String): android.graphics.Bitmap? = try {
        val req = okhttp3.Request.Builder().url(url).build()
        okhttp3.OkHttpClient().newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.byteStream()?.let { android.graphics.BitmapFactory.decodeStream(it) }
        }
    } catch (e: Exception) { null }

    private fun stopAnnouncements() {
        annJob?.cancel()
        annJob = null
        if (::tvAnnouncement.isInitialized) tvAnnouncement.visibility = View.GONE
        if (::ivAnnounceQr.isInitialized) ivAnnounceQr.visibility = View.GONE
    }

    private var passwordOk = false

    private fun askPassword() {
        val input = EditText(this)
        AlertDialog.Builder(this)
            .setTitle("提示")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("确定") { d, _ ->
                if (input.text.toString() == settings.password) {
                    passwordOk = true; d.dismiss(); loadSource()
                } else tvToast("密码输入有误")
            }
            .show()
    }

    /** 接口设置（原版：设置节目列表接口） */
    private fun showSourceDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_source, null)
        val etUrl = view.findViewById<EditText>(R.id.et_channel_url)
        val etUrl2 = view.findViewById<EditText>(R.id.et_channel_url2)
        val etUrl3 = view.findViewById<EditText>(R.id.et_channel_url3)
        val etCustom = view.findViewById<EditText>(R.id.et_custom_url)
        val cbBackend = view.findViewById<android.widget.CheckBox>(R.id.cb_backend)
        etUrl.setText(settings.channelUrl)
        etUrl2.setText(settings.channelUrl2)
        etUrl3.setText(settings.channelUrl3)
        etCustom.setText(settings.customUrl)
        cbBackend.isChecked = settings.backendEnabled
        // 遥控器输地址太痛苦：提供手机远程填写入口（Web 控制台，保存后立即生效）
        view.findViewById<TextView>(R.id.tv_remote_fill).setOnClickListener {
            showCustomSourcePanel()
        }
        // 浏览本地文件夹选择直播源文件（直接回填绝对路径，兼容现有 File 读取）
        view.findViewById<TextView>(R.id.tv_browse_source).setOnClickListener {
            showLocalFilePicker(etCustom)
        }
        AlertDialog.Builder(this)
            .setTitle("接口设置")
            .setView(view)
            .setCancelable(true)
            .setOnCancelListener {
                tvToast("可在 菜单-接口设置 中配置节目地址")
            }
            .setPositiveButton("确定") { d, _ ->
                settings.channelUrl = etUrl.text.toString().trim()
                settings.channelUrl2 = etUrl2.text.toString().trim()
                settings.channelUrl3 = etUrl3.text.toString().trim()
                settings.customUrl = etCustom.text.toString().trim()
                val backendChanged = settings.backendEnabled != cbBackend.isChecked
                settings.backendEnabled = cbBackend.isChecked
                d.dismiss()
                tvToast("配置已保存，正在重新加载频道…")
                if (backendChanged) app.backend.resetAuth()
                loadSource()
            }
            .setNeutralButton("更多设置") { _, _ ->
                startActivity(Intent(this, SettingsActivity::class.java))
            }
            .show()
    }

    /**
     * 浏览本地文件夹选择直播源文件。
     * 自研文件浏览器而非系统选择器：电视盒子常无 DocumentsUI，且现有读取逻辑走 File(绝对路径)，
     * 系统选择器返回的 content:// URI 不兼容。选中文件后直接把绝对路径回填到输入框。
     */
    private fun showLocalFilePicker(etCustom: EditText) {
        // Android 11+ 遍历公共存储需「所有文件访问」权限，先判断并引导
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this)
                .setTitle("需要文件访问权限")
                .setMessage("浏览本地文件需要「所有文件访问」权限。请在接下来的设置页面开启本应用的权限，然后返回继续。")
                .setPositiveButton("去开启") { _, _ ->
                    try {
                        val intent = Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                        intent.data = Uri.parse("package:$packageName")
                        startActivity(intent)
                    } catch (e: Exception) {
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Exception) {
                            tvToast("无法打开设置，请手动授予文件访问权限")
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        val root = Environment.getExternalStorageDirectory()
        browseDir(root, etCustom)
    }

    /** 递归浏览目录：文件夹在前，仅列出源码文件与 txt/m3u 后缀 */
    private fun browseDir(dir: File, etCustom: EditText) {
        val all = try {
            dir.listFiles() ?: emptyArray()
        } catch (_: Exception) {
            emptyArray()
        }
        val dirs = all.filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        val files = all.filter { f ->
            f.isFile && (f.name.endsWith(".txt", true) || f.name.endsWith(".m3u", true) || f.name.endsWith(".m3u8", true))
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

        val entries = dirs + files
        val labels = mutableListOf<String>()
        if (dir.parentFile != null) labels.add("⬆ .. 返回上级")
        labels.addAll(entries.map { if (it.isDirectory) "📁 ${it.name}" else "📄 ${it.name}" })
        if (labels.isEmpty()) labels.add("（此文件夹为空）")

        val dialog = AlertDialog.Builder(this)
            .setTitle(dir.absolutePath)
            .setItems(labels.toTypedArray()) { d, which ->
                var idx = which
                if (dir.parentFile != null) {
                    if (idx == 0) {
                        d.dismiss()
                        dir.parentFile?.let { browseDir(it, etCustom) }
                        return@setItems
                    }
                    idx -= 1
                }
                if (idx in entries.indices) {
                    val picked = entries[idx]
                    if (picked.isDirectory) {
                        d.dismiss()
                        browseDir(picked, etCustom)
                    } else {
                        etCustom.setText(picked.absolutePath)
                        d.dismiss()
                        tvToast("已选择：${picked.name}")
                    }
                }
            }
            .setNegativeButton("返回", null)
            .setNeutralButton("选此目录") { _, _ ->
                etCustom.setText(dir.absolutePath)
                tvToast("已选择目录：${dir.absolutePath}")
            }
            .create()
        dialog.show()
    }

    /** 本地源/通知所需权限 */
    private fun ensurePermissions() {
        val perms = mutableListOf<String>()
        if (android.os.Build.VERSION.SDK_INT in 23..32 &&
            checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) perms.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        // 节目下载写公共 Download 目录（API 29+ 走应用外部存储视图无需该权限）
        if (android.os.Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) perms.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) perms.add(android.Manifest.permission.POST_NOTIFICATIONS)
        if (perms.isNotEmpty()) requestPermissions(perms.toTypedArray(), 100)
    }

    private fun refreshCategory() {
        val data = sourceData ?: return
        val cats = buildList {
            addAll(data.categories.map { it.name })
            val fav = data.categories.flatMap { it.channels }.filter { settings.isFavorite(it.name) }
            if (fav.isNotEmpty()) add(0, "我的收藏")
        }
        categoryAdapter.submit(cats, categoryIndex)
        rvCategory.adapter = categoryAdapter
    }

    /** 收藏分类在 0 位时，原分类偏移 +1 */
    private fun favIndexOffset(): Int =
        if (sourceData?.categories?.any { c -> c.channels.any { settings.isFavorite(it.name) } } == true) 1 else 0

    private fun channelsOf(catIndex: Int): List<Channel> {
        val data = sourceData ?: return emptyList()
        val offset = favIndexOffset()
        return if (offset == 1 && catIndex == 0) {
            data.categories.flatMap { it.channels }.filter { settings.isFavorite(it.name) }
        } else {
            data.categories.getOrNull(catIndex - offset)?.channels ?: emptyList()
        }
    }

    private fun showChannels(selectLast: Boolean) {
        channels = channelsOf(categoryIndex)
        channelAdapter.submit(channels, channelIndex.takeIf { selectLast } ?: 0)
        rvChannel.adapter = channelAdapter
        if (selectLast) {
            val idx = channelIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
            onChannelPicked(idx)
        }
    }

    private fun onCategoryPicked(idx: Int) {
        categoryIndex = idx
        settings.lastCategory = idx
        refreshCategory()
        channelIndex = 0
        showChannels(false)
        // 原版行为：选中分类后保持面板打开并聚焦到频道列表第一项
        focusChannelAt(0)
        ui.removeCallbacks(hideRunnable)
        ui.postDelayed(hideRunnable, HIDE_MS)
    }

    /** 遥控器焦点在分类间上下移动时，右侧频道列表自动跟随刷新（不换台、不抢焦点） */
    private fun onCategoryFocused(idx: Int) {
        if (idx == categoryIndex) return
        categoryIndex = idx
        channelIndex = 0
        showChannels(false)
    }

    private fun onChannelPicked(idx: Int) {
        if (idx !in channels.indices) return
        channelIndex = idx
        settings.lastChannel = idx
        channelAdapter.highlight(idx)
        val ch = channels[idx]
        tvChannelNum.text = if (settings.hideChannelNumber) "" else "${ch.number}"
        tvLogo.text = ch.name.take(1)
        updateLogoMark()
        tvChannelName.text = ch.name
        catchupItem = null
        hideTsBar()
        playerManager.play(ch)
        epgDayOffset = 0
        loadEpg(ch)
        showInfoBar()
        hidePanels()
    }

    private fun loadEpg(ch: Channel, dayOffset: Int = 0) {
        tvTsBadge.visibility =
            if (settings.timeshift && settings.showCatchupList) View.VISIBLE else View.GONE
        if (!settings.showEpg) { rvEpg.adapter = null; return }
        CoroutineScope(Dispatchers.IO).launch {
            val items = app.epgRepo.load(ch.name, dayOffset)
            val catchup = if (dayOffset <= 0 && settings.showCatchupList && settings.timeshift)
                app.epgRepo.load(ch.name, -1) else emptyList()
            withContext(Dispatchers.Main) {
                epgCache = items
                epgAdapter.submit(items, catchup)
                rvEpg.adapter = epgAdapter
            }
        }
    }

    private fun playCatchup(item: EpgItem) {
        val ch = channels.getOrNull(channelIndex) ?: return
        val src = ch.sources.getOrNull(0) ?: return
        val url = src.url
        if (url.startsWith("tvbus") || url.startsWith("force") || url.startsWith("p3p", true)) {
            tvToast("该源不支持回看")
            return
        }
        val f = SimpleDateFormat("yyyyMMddHHmmss", Locale.CHINA)
        val sep = if (url.contains('?')) "&" else "?"
        val catchupUrl = url + sep + "playseek=" +
                f.format(Date(item.start)) + "-" + f.format(Date(item.end))
        playerManager.playDirect(catchupUrl)
        catchupItem = item
        catchupWallStart = item.start
        val tf = SimpleDateFormat("HH:mm", Locale.CHINA)
        tvToast("正在回放：${item.title}（${tf.format(Date(item.start))}-${tf.format(Date(item.end))}）")
        hidePanels()
    }

    private fun askAppointment(item: EpgItem) {
        val name = currentChannelName()
        val appointed = settings.appointment(name) == item.start && item.start > System.currentTimeMillis()
        if (appointed) {
            AlertDialog.Builder(this)
                .setTitle("已预约")
                .setMessage("${item.spanText()}\n是否取消该预约？")
                .setPositiveButton("取消预约") { d, _ ->
                    settings.setAppointment(name, 0L)
                    com.hometv.app.receiver.AppointmentReceiver.cancel(this, name, item.start)
                    Toast.makeText(this, "已取消预约：${item.title}", Toast.LENGTH_SHORT).show()
                    d.dismiss()
                }
                .setNegativeButton("保留", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("预约节目")
            .setMessage("${item.spanText()}\n到时间提醒你观看。")
            .setPositiveButton("预约") { d, _ ->
                settings.setAppointment(name, item.start)
                com.hometv.app.receiver.AppointmentReceiver.schedule(this, name, item.title, item.start)
                Toast.makeText(this, "已预约：${item.title}", Toast.LENGTH_SHORT).show()
                d.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun currentChannelName(): String = channels.getOrNull(channelIndex)?.name ?: ""

    // ---------- 面板显隐 ----------

    private fun togglePanels() {
        if (panelChannels.visibility == View.VISIBLE) hidePanels() else showPanels()
    }

    private fun showPanels() {
        panelMenu.visibility = View.GONE
        panelSub.visibility = View.GONE
        panelEpg.visibility = View.GONE
        panelChannels.visibility = View.VISIBLE
        panelStrip.visibility = View.VISIBLE
        panelInfo.visibility = View.GONE
        refreshCategory()
        channelAdapter.highlight(channelIndex)
        focusChannelAt(channelIndex)
        ui.removeCallbacks(hideRunnable)
        ui.postDelayed(hideRunnable, HIDE_MS)
    }

    /** 列表焦点定位：先滚动到位，布局完成后再把焦点交给具体 item（避免焦点落空跳到底部） */
    private fun focusChannelAt(idx: Int) {
        rvChannel.requestFocusFromTouch()
        rvChannel.post {
            rvChannel.scrollToPosition(idx.coerceIn(0, (channels.size - 1).coerceAtLeast(0)))
            rvChannel.postDelayed({
                rvChannel.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus()
            }, 80)
        }
    }

    private fun toggleMenu() {
        if (panelMenu.visibility == View.VISIBLE) {
            hidePanels()
            return
        }
        panelChannels.visibility = View.GONE
        panelEpg.visibility = View.GONE
        panelSub.visibility = View.GONE
        panelMenu.visibility = View.VISIBLE
        panelStrip.visibility = View.GONE
        panelInfo.visibility = View.GONE
        ui.removeCallbacks(hideRunnable)
        ui.postDelayed(hideRunnable, HIDE_MS)
        // 聚焦菜单第一项，遥控器上下键即可移动
        (panelMenu as? android.view.ViewGroup)?.getChildAt(0)?.let {
            it.isFocusable = true
            it.isFocusableInTouchMode = true
            it.requestFocus()
        }
    }

    private fun showEpgPanel() {
        if (!settings.showEpg) { tvToast("EPG 已关闭，请在设置中开启"); return }
        panelChannels.visibility = View.GONE
        panelMenu.visibility = View.GONE
        panelSub.visibility = View.GONE
        panelEpg.visibility = View.VISIBLE
        panelInfo.visibility = View.GONE
        panelStrip.visibility = View.GONE
        rvEpg.adapter = epgAdapter
        buildDateColumn()
        // 焦点落到节目单第一项（回看节目优先显示在顶部）
        rvEpg.requestFocusFromTouch()
        rvEpg.post {
            rvEpg.scrollToPosition(0)
            rvEpg.postDelayed({
                rvEpg.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
            }, 80)
        }
        // 节目单面板不自动隐藏：按返回键或选中节目时才关闭，避免浏览中被收起
        ui.removeCallbacks(hideRunnable)
    }

    /** 原版日期列：周六12-05 … 今天12-11（青色）… 后天12-13 */
    private fun buildDateColumn() {
        llDates.removeAllViews()
        val dayFmt = SimpleDateFormat("MM-dd", Locale.CHINA)
        val weekFmt = SimpleDateFormat("EEEE", Locale.CHINA)
        val labels = arrayOf("前天", "昨天", "今天", "明天", "后天")
        for (off in -2..4) {
            val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_MONTH, off) }
            val label = if (off in -2..2) labels[off + 2]
            else "${arrayOf("周一","周二","周三","周四","周五","周六","周日")[(cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7]}"
            val tv = TextView(this)
            tv.text = "$label\n${dayFmt.format(cal.time)}"
            tv.gravity = android.view.Gravity.CENTER
            tv.setPadding(0, 14, 0, 14)
            tv.textSize = 14f
            tv.isFocusable = true
            tv.setOnClickListener {
                epgDayOffset = off
                buildDateColumn()
                channels.getOrNull(channelIndex)?.let { loadEpg(it, off) }
            }
            if (off == epgDayOffset) tv.setTextColor(0xFF00D2FF.toInt())
            else tv.setTextColor(0xFFDDDDDD.toInt())
            llDates.addView(tv)
        }
    }

    /** 预约列表（原版"预约"入口） */
    private fun showAppointmentList() {
        val all = settings.allAppointments()
        if (all.isEmpty()) { tvToast("暂无预约节目"); return }
        val items = all.entries.map { "${it.key}  ${SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(it.value))}" }
            .toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("我的预约")
            .setItems(items) { d, i ->
                val key = all.keys.elementAt(i)
                settings.setAppointment(key, 0L)
                tvToast("已取消预约：$key")
                d.dismiss()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 长按信息条：扩展菜单（线路/画面比例/解码/超时换源） */
    private fun showExtendedMenu() {
        val opts = arrayOf("线路选择", "画面比例", "解码方式", "超时换源")
        AlertDialog.Builder(this)
            .setTitle("扩展菜单")
            .setItems(opts) { d, i ->
                d.dismiss()
                when (i) {
                    0 -> showLineDialog()
                    1 -> showAspectDialog()
                    2 -> showDecodeDialog()
                    3 -> showTimeoutDialog()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun hidePanels() {
        panelChannels.visibility = View.GONE
        panelMenu.visibility = View.GONE
        panelSub.visibility = View.GONE
        panelEpg.visibility = View.GONE
        panelStrip.visibility = View.GONE
        // 焦点还给播放器，避免残留在已隐藏视图上导致后续按键无反应
        playerView.requestFocus()
        showInfoBar()
        ui.removeCallbacks(hideRunnable)
    }

    private val hideRunnable = Runnable { hidePanels() }
    private val infoHideRunnable = Runnable {
        panelInfo.visibility = View.GONE
    }

    /** 右上角时钟：仅由"显示时间"开关控制，开=常驻，关=隐藏，不随换台信息条消失 */
    private fun applyClockVisibility() {
        tvClockTop.visibility = if (settings.showTime) View.VISIBLE else View.GONE
        tvClock.visibility = if (settings.showTime) View.VISIBLE else View.GONE
    }

    /** 信息条：换台等操作时显示，遥控器无操作 2.5 秒后自动消除（右上角时钟不参与） */
    private fun showInfoBar() {
        panelInfo.visibility = View.VISIBLE
        ui.removeCallbacks(infoHideRunnable)
        ui.postDelayed(infoHideRunnable, INFO_MS)
    }
    private fun autoHidePanels() = ui.postDelayed(hideRunnable, HIDE_MS)

    private fun tvToast(msg: String) {
        tvToast.text = msg
        tvToast.visibility = View.VISIBLE
        ui.removeCallbacks(toastHide)
        ui.postDelayed(toastHide, 3000)
    }
    private val toastHide = Runnable { tvToast.visibility = View.GONE }

    // ---------- 遥控器按键 ----------

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // 有按键就续期面板自动隐藏计时器，避免用户浏览中途面板突然消失
        if (panelChannels.visibility == View.VISIBLE || panelMenu.visibility == View.VISIBLE ||
            panelSub.visibility == View.VISIBLE) {
            ui.removeCallbacks(hideRunnable)
            ui.postDelayed(hideRunnable, HIDE_MS)
        }
        when (keyCode) {
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { toggleMenu(); return true }
            KeyEvent.KEYCODE_BACK -> {
                when {
                    panelTimeshift.visibility == View.VISIBLE -> hideTsBar()
                    panelMenu.visibility == View.VISIBLE -> hidePanels()
                    panelChannels.visibility == View.VISIBLE -> hidePanels()
                    panelEpg.visibility == View.VISIBLE -> panelEpg.visibility = View.GONE
                    settings.quickExit -> finish()
                    else -> showExitDialog()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (panelChannels.visibility == View.VISIBLE || panelMenu.visibility == View.VISIBLE ||
                    panelSub.visibility == View.VISIBLE || panelEpg.visibility == View.VISIBLE) {
                    return false  // 面板打开时交给焦点导航
                }
                // 电视家模型：直播中按左键唤出时间轴进入时移；已唤出/时移中则继续回退调整
                if (panelTimeshift.visibility == View.VISIBLE || catchupItem != null) {
                    adjustTimeshift(-1); return true
                }
                if (settings.timeshift) { enterTimeshiftBar(); return true }
                return false
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (panelChannels.visibility == View.VISIBLE || panelMenu.visibility == View.VISIBLE ||
                    panelSub.visibility == View.VISIBLE || panelEpg.visibility == View.VISIBLE) {
                    return false  // 面板打开时交给焦点导航
                }
                if (catchupItem != null || panelTimeshift.visibility == View.VISIBLE) {
                    adjustTimeshift(1); return true
                }
                return false
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (panelMenu.visibility == View.VISIBLE || panelSub.visibility == View.VISIBLE ||
                    panelEpg.visibility == View.VISIBLE) {
                    return false  // 菜单/子列表/节目单打开时交给系统焦点导航
                }
                if (panelChannels.visibility != View.VISIBLE) {
                    switchChannel(if (settings.invertSwitch) 1 else -1)
                } else if (settings.crossCategory && channels.isNotEmpty() && focusPos() <= 0) {
                    jumpCategory(-1); return true
                }
                return false
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (panelMenu.visibility == View.VISIBLE || panelSub.visibility == View.VISIBLE ||
                    panelEpg.visibility == View.VISIBLE) {
                    return false  // 菜单/子列表/节目单打开时交给系统焦点导航
                }
                if (panelChannels.visibility != View.VISIBLE) {
                    switchChannel(if (settings.invertSwitch) -1 else 1)
                } else if (settings.crossCategory && channels.isNotEmpty() &&
                    focusPos() >= channels.size - 1
                ) {
                    jumpCategory(1); return true
                }
                return false
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                // 时移播放中：OK = 暂停/继续（电视家同款）
                if (catchupItem != null) {
                    val p = playerManager.player
                    if (p.isPlaying) p.pause() else p.play()
                    return true
                }
                // 时移条已唤出（还在直播）：OK = 确认跳转到当前进度
                if (panelTimeshift.visibility == View.VISIBLE) {
                    ui.removeCallbacks(tsCommitRunnable)
                    commitTsSeek()
                    return true
                }
                if (panelChannels.visibility != View.VISIBLE && panelMenu.visibility != View.VISIBLE) {
                    showPanels()
                    return true
                }
                return false
            }
            KeyEvent.KEYCODE_VOLUME_UP -> { adjustVolume(1); return true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { adjustVolume(-1); return true }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3,
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7,
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9 -> {
                onNumber(keyCode - KeyEvent.KEYCODE_0)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    /**
     * 时移（电视家同款模型）：底部"当日时间轴"，刻度=今天 0 点到现在的秒数。
     * - 左右键每按一次 ±0.1%（连续按超 100 次升到 ±0.5%）
     * - 停手 1 秒自动按 playseek 重拉流跳转；拉到距当前 50 秒内 = 回到直播
     * - OK：时移播放中暂停/继续；时间轴唤出时立即确认跳转
     * - BACK：收起时间轴（时移播放保持）
     */
    private lateinit var panelTimeshift: View
    private lateinit var seekTs: android.widget.SeekBar
    private lateinit var tvTsTarget: TextView
    private lateinit var tvTsLive: TextView
    private var tsPressCount = 0f
    private val tsCommitRunnable = Runnable { commitTsSeek() }
    private val tsHideRunnable = Runnable { hideTsBar() }

    private fun secsOfDay(): Int {
        val c = java.util.Calendar.getInstance()
        return c.get(java.util.Calendar.SECOND) +
            c.get(java.util.Calendar.MINUTE) * 60 +
            c.get(java.util.Calendar.HOUR_OF_DAY) * 3600
    }

    private fun todayStartMs(): Long {
        val c = java.util.Calendar.getInstance()
        c.set(java.util.Calendar.HOUR_OF_DAY, 0)
        c.set(java.util.Calendar.MINUTE, 0)
        c.set(java.util.Calendar.SECOND, 0)
        c.set(java.util.Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** 直播中唤出时间轴（progress=当前时间，不立即跳转） */
    private fun enterTimeshiftBar() {
        val src = channels.getOrNull(channelIndex)?.sources
            ?.getOrNull(playerManager.currentLineIndex.coerceAtLeast(0))?.url
        if (src == null || src.startsWith("tvbus") || src.startsWith("force") || src.startsWith("p3p", true)) {
            tvToast("当前源不支持时移")
            return
        }
        seekTs.max = secsOfDay()
        seekTs.progress = seekTs.max
        updateTsLabels()
        panelTimeshift.visibility = View.VISIBLE
        ui.removeCallbacks(tsCommitRunnable)
        ui.removeCallbacks(tsHideRunnable)
        ui.postDelayed(tsHideRunnable, 12_000)
    }

    /** 时移中按左右键：调整进度，停 1 秒自动跳转 */
    private fun adjustTimeshift(delta: Int) {
        tsPressCount += 1f
        val stepF = if (tsPressCount > 100) 0.005f else 0.001f
        seekTs.max = secsOfDay()
        seekTs.progress = (seekTs.progress + delta * (stepF * seekTs.max)).toInt().coerceIn(0, seekTs.max)
        updateTsLabels()
        panelTimeshift.visibility = View.VISIBLE
        ui.removeCallbacks(tsCommitRunnable)
        ui.removeCallbacks(tsHideRunnable)
        ui.postDelayed(tsCommitRunnable, 1000)
    }

    private fun updateTsLabels() {
        val tf = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
        val target = tf.format(Date(todayStartMs() + seekTs.progress * 1000L))
        if (seekTs.progress + 50 >= seekTs.max) {
            tvTsTarget.text = "回到直播"
            tvTsLive.text = tf.format(Date())
        } else {
            tvTsTarget.text = target
            tvTsLive.text = "直播 ${tf.format(Date())}"
        }
    }

    /** 停手 1 秒（或按 OK）：按 playseek 跳转 */
    private fun commitTsSeek() {
        seekTs.max = secsOfDay()
        panelTimeshift.visibility = View.GONE
        if (seekTs.progress + 50 >= seekTs.max) {
            tsPressCount = 0f
            if (catchupItem != null) resumeLive()
            return
        }
        val ch = channels.getOrNull(channelIndex) ?: return
        val src = ch.sources.getOrNull(playerManager.currentLineIndex.coerceAtLeast(0)) ?: return
        val url = src.url
        val now = System.currentTimeMillis()
        val start = todayStartMs() + seekTs.progress * 1000L
        val f = SimpleDateFormat("yyyyMMddHHmmss", Locale.CHINA)
        val sep = if (url.contains('?')) "&" else "?"
        val catchupUrl = url + sep + "playseek=" +
                f.format(Date(start)) + "-" + f.format(Date(now))
        playerManager.playDirect(catchupUrl)
        val prog = app.epgRepo.currentProgram(epgCache)
        catchupItem = prog?.takeIf { start in it.start..it.end } ?: EpgItem(start, now, ch.name)
        catchupWallStart = start
        tsPressCount = 0f
        val tf = SimpleDateFormat("HH:mm", Locale.CHINA)
        tvToast("时移到 ${tf.format(Date(start))} · OK 暂停/继续 · 右键快进回直播")
        showInfoBar()
    }

    private fun hideTsBar() {
        panelTimeshift.visibility = View.GONE
        ui.removeCallbacks(tsCommitRunnable)
        ui.removeCallbacks(tsHideRunnable)
    }

    /** 结束回放/时移，回到直播 */
    private fun resumeLive() {
        catchupItem = null
        val ch = channels.getOrNull(channelIndex) ?: return
        playerManager.play(ch)
        tvToast("已回到直播")
    }

    private fun switchChannel(delta: Int) {
        if (channels.isEmpty()) return
        var idx = channelIndex + delta
        if (idx < 0) idx = channels.size - 1
        if (idx >= channels.size) idx = 0
        onChannelPicked(idx)
    }

    /** 跨选分类：当前焦点频道位置（无焦点子项时回退到已选位置） */
    private fun focusPos(): Int {
        val c = rvChannel.focusedChild ?: return channelIndex
        return rvChannel.getChildAdapterPosition(c)
            .takeIf { it != RecyclerView.NO_POSITION } ?: channelIndex
    }

    /** 跨选分类：频道列表滚动到分类边界时自动跳到上一/下一分类 */
    private fun jumpCategory(delta: Int) {
        val data = sourceData ?: return
        if (data.categories.isEmpty()) return
        val offset = favIndexOffset()
        var idx = categoryIndex - offset + delta
        if (idx < 0) idx = data.categories.size - 1
        if (idx >= data.categories.size) idx = 0
        onCategoryPicked(idx + offset)
        channelIndex = 0
        focusChannelAt(0)
    }

    /** 音量调节并叠加显示（对应原版"音量  NN"提示） */
    private fun adjustVolume(delta: Int) {
        val am = getSystemService(android.media.AudioManager::class.java)
        am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, delta, 0)
        val vol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        tvNumber.text = "音量  $vol/$max"
        tvNumber.visibility = View.VISIBLE
        ui.removeCallbacks(volumeHide)
        ui.postDelayed(volumeHide, 1500)
    }
    private val volumeHide = Runnable { tvNumber.visibility = View.GONE }

    @SuppressLint("SetTextI18n")
    private fun onNumber(d: Int) {
        numberBuf.append(d)
        if (numberBuf.length > 4) numberBuf.setLength(0)
        tvNumber.visibility = View.VISIBLE
        tvNumber.text = numberBuf.toString()
        val num = numberBuf.toString().toIntOrNull() ?: 0
        val target = channels.firstOrNull { it.number == num }
        if (target != null) {
            onChannelPicked(channels.indexOf(target))
            numberBuf.setLength(0)
            tvNumber.visibility = View.GONE
            return
        }
        ui.removeCallbacks(numberRunnable)
        ui.postDelayed(numberRunnable, 1500)
    }
    private val numberRunnable = Runnable {
        numberBuf.setLength(0)
        tvNumber.visibility = View.GONE
    }

    // ---------- 右侧菜单弹窗 ----------

    /** 原版次级竖排列表：显示在主菜单左侧同款深色面板，当前项青色，点选即生效并隐藏 */
    private fun showSub(
        options: List<String>,
        selectedIndex: Int,
        keepOpen: Boolean = false,
        highlightAll: Set<Int> = emptySet(),
        onPick: (Int) -> Unit
    ) {
        panelSub.removeAllViews()
        val d = resources.displayMetrics.density
        options.forEachIndexed { i, text ->
            val tv = TextView(this)
            tv.text = text
            tv.textSize = 15f
            tv.setTextColor(if (i == selectedIndex || i in highlightAll) 0xFF00D2FF.toInt() else 0xFFFFFFFF.toInt())
            tv.setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            tv.isClickable = true
            tv.isFocusable = true
            tv.background = androidx.core.content.ContextCompat.getDrawable(this, R.drawable.menu_item_bg)
            tv.setOnClickListener {
                if (!keepOpen) panelSub.visibility = View.GONE
                onPick(i)
            }
            panelSub.addView(tv)
        }
        panelSub.visibility = View.VISIBLE
        panelStrip.visibility = View.GONE
        ui.removeCallbacks(hideRunnable)
        ui.postDelayed(hideRunnable, HIDE_MS)
    }

    private fun showLineDialog() {
        val ch = channels.getOrNull(channelIndex) ?: run { tvToast("请先选择频道"); return }
        val names = ch.sources.mapIndexed { i, _ -> "线路 ${i + 1}" }
        val sel = playerManager.currentLineIndex.takeIf { it in names.indices } ?: -1
        showSub(names, sel) { i ->
            playerManager.playLine(ch, i)
            tvToast("『线路${i + 1}』")
        }
    }

    private fun showAspectDialog() {
        val opts = listOf("适应画面", "16:9", "4:3", "铺满全屏", "拉伸全屏")
        showSub(opts, settings.aspectMode) { i ->
            settings.aspectMode = i
            playerView.resizeMode = playerManager.resizeModeFor(i)
            tvToast("『${opts[i]}』")
        }
    }

    private fun showDecodeDialog() {
        val opts = listOf("自动", "硬解优先")
        showSub(opts, settings.decodeMode) { i ->
            settings.decodeMode = i
            tvToast(if (i == 1) "『硬解优先』重新进入后生效" else "『自动解码』重新进入后生效")
        }
    }

    private fun showTimeoutDialog() {
        val vals = intArrayOf(0, 10, 15, 20, 30)
        val labels = listOf("关闭", "10 秒", "15 秒", "20 秒", "30 秒")
        val cur = vals.indexOf(settings.timeoutSwitch).let { if (it < 0) 1 else it }
        showSub(labels, cur) { i ->
            settings.timeoutSwitch = vals[i]
            tvToast(if (vals[i] == 0) "『超时换源已关闭』" else "『${labels[i]}自动换源』")
        }
    }

    /** 输入框弹窗（地址类子项，原版：标题+输入框+确定） */
    private fun askInput(title: String, hint: String, current: String, onSave: (String) -> Unit) {
        val input = EditText(this)
        input.hint = hint
        input.setText(current)
        input.setSelection(input.text.length)
        val d = resources.displayMetrics.density
        input.setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("确定") { dialog, _ ->
                dialog.dismiss()
                onSave(input.text.toString().trim())
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 接口设置：子列表 6 项 */
    private fun showApiSub() {
        val opts = listOf("节目地址", "EPG接口", "启动背景", "退出图片", "UserAgent", "自定义源")
        showSub(opts, -1) { i ->
            when (i) {
                0 -> showSourceDialog()
                1 -> askInput("EPG接口设置", "无内置三线EPG,请勿切换线路,若调用网络地址请留空", settings.epgUrl) { v ->
                    settings.epgUrl = v
                    settings.epgCustom = true
                    settings.epgLine = 0
                    app.epgRepo.clearCache()
                    epgCache = emptyList()
                    channels.getOrNull(channelIndex)?.let { loadEpg(it, epgDayOffset) }
                    tvToast("『EPG接口已保存』")
                }
                2 -> askInput("设置启动时背景", "请输入启动背景地址", settings.bootBgUrl) { v ->
                    settings.bootBgUrl = v
                    tvToast("『启动背景已保存』")
                }
                3 -> askInput("设置退出时图片", "请输入图片地址", settings.exitImageUrl) { v ->
                    settings.exitImageUrl = v
                    tvToast("『退出图片已保存』")
                }
                4 -> askInput("设置播放器UA", "请输入UserAgent", settings.userAgent) { v ->
                    settings.userAgent = v.ifBlank { com.hometv.app.data.SettingsStore.DEFAULT_UA }
                    playerManager.updateUserAgent(settings.userAgent)
                    tvToast("『UserAgent已生效』")
                }
                else -> showCustomSourcePanel()
            }
        }
    }

    /** 线路设置：子列表 7 项（EPG 三线 + 后台套餐 + 节目三线，节目线为整份清单切换，原版 DIYP 行为） */
    private fun showLineCfgSub() {
        val opts = listOf(
            "一线EPG", "二线EPG", "三线EPG",
            "后台套餐频道", "节目一线", "节目二线", "节目三线"
        )
        val epgUrls = listOf(settings.epgUrl, settings.epgUrl2, settings.epgUrl3)
        val cur = settings.channelLine
        val hl = buildSet {
            add(settings.epgLine.coerceIn(0, 2))
            add(if (cur < 0) 3 else 4 + cur.coerceIn(0, 2))
        }
        showSub(opts, -1, highlightAll = hl) { i ->
            if (i < 3) {
                if (epgUrls[i].isBlank()) {
                    tvToast("该线路未配置")
                } else {
                    settings.epgLine = i
                    epgCache = emptyList()
                    app.epgRepo.clearCache()
                    tvToast("EPG线路切换成功")
                    channels.getOrNull(channelIndex)?.let { loadEpg(it, epgDayOffset) }
                }
            } else if (i == 3) {
                // 回到后台套餐频道：完整走后台连接流程
                settings.channelLine = -1
                app.sourceRepo.clearCache()
                epgCache = emptyList()
                tvToast("已切换到后台套餐频道")
                loadSource()
            } else {
                val n = i - 4   // 节目线路 0..2
                val urls = listOf(settings.channelUrl, settings.channelUrl2, settings.channelUrl3)
                if (urls[n].isBlank()) {
                    tvToast("节目${"一二三"[n]}线未填写地址，请在 接口设置 里填写")
                } else {
                    settings.channelLine = n
                    app.sourceRepo.clearCache()
                    epgCache = emptyList()
                    tvToast("已切换到节目${"一二三"[n]}线清单")
                    loadLocalSource()
                }
            }
        }
    }

    /** 偏好设置：子列表开关型（开启项『名称』青色，点击切换后列表不关闭可连续切换） */
    private fun showPrefSub(focus: Int = -1) {
        val labels = listOf(
            "快速退出", "换台反转", "玩转原力", "记忆进度", "记忆多源",
            "跨选分类", "开启时移", "清除数据", "开机自启"
        )
        val onIdx = labels.indices.filter { isPrefOn(it) }.toSet()
        showSub(labels, -1, keepOpen = true, highlightAll = onIdx) { i ->
            when (i) {
                0 -> { settings.quickExit = !settings.quickExit; tvToast(prefToast("快速退出", settings.quickExit)) }
                1 -> { settings.invertSwitch = !settings.invertSwitch; tvToast(prefToast("换台反转", settings.invertSwitch)) }
                2 -> { settings.funForce = !settings.funForce; tvToast(prefToast("玩转原力", settings.funForce)) }
                3 -> { settings.rememberProgress = !settings.rememberProgress; tvToast(prefToast("记忆进度", settings.rememberProgress)) }
                4 -> { settings.rememberSource = !settings.rememberSource; tvToast(prefToast("记忆多源", settings.rememberSource)) }
                5 -> { settings.crossCategory = !settings.crossCategory; tvToast(prefToast("跨选分类", settings.crossCategory)) }
                6 -> { settings.showCatchupList = !settings.showCatchupList; tvToast(prefToast("开启时移", settings.showCatchupList)) }
                7 -> confirmClearData()
                else -> toggleBootStart()
            }
            if (i != 7) showPrefSub(focus = i)
        }
        if (focus in labels.indices) (panelSub.getChildAt(focus) as? TextView)?.requestFocus()
    }

    private fun isPrefOn(i: Int): Boolean = when (i) {
        0 -> settings.quickExit
        1 -> settings.invertSwitch
        2 -> settings.funForce
        3 -> settings.rememberProgress
        4 -> settings.rememberSource
        5 -> settings.crossCategory
        6 -> settings.showCatchupList
        7 -> false
        else -> settings.bootAutoStart
    }

    private fun prefToast(name: String, on: Boolean) =
        if (on) "『${name}已开启』" else "『${name}已关闭』"

    /** 开机自启：切换设置值（BootReceiver 启动时读取） */
    private fun toggleBootStart() {
        settings.bootAutoStart = !settings.bootAutoStart
        tvToast(prefToast("开机自启", settings.bootAutoStart))
    }

    /** 偏好设置-清除数据：确认后清空频道缓存/EPG缓存/源记忆数据并重新加载 */
    private fun confirmClearData() {
        AlertDialog.Builder(this)
            .setTitle("清除数据")
            .setMessage("将清空频道缓存、EPG缓存与源记忆数据，确定继续吗？")
            .setPositiveButton("确定") { d, _ ->
                d.dismiss()
                clearAllData()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun clearAllData() {
        CoroutineScope(Dispatchers.IO).launch {
            app.sourceRepo.clearCache()
            withContext(Dispatchers.Main) {
                app.epgRepo.clearCache()
                epgCache = emptyList()
                settings.lastCategory = 0
                settings.lastChannel = 0
                settings.clearPlaybackData()
                tvToast("『数据已清除』")
                // 后台模式下重走后台对接流程（频道为空不回退本地源）；未对接时仍走本地加载
                loadSource()
            }
        }
    }

    /** 断流控制：子列表 9 项（选中项青色高亮） */
    private fun showStallSub() {
        val labels = listOf(
            "关闭重载", "30K 5秒", "30K 10秒", "30K 15秒", "50K 5秒",
            "50K 10秒", "50K 15秒", "70K 5秒", "70K 10秒"
        )
        val ks = intArrayOf(0, 30, 30, 30, 50, 50, 50, 70, 70)
        val secs = intArrayOf(0, 5, 10, 15, 5, 10, 15, 5, 10)
        val cur = ks.indices.firstOrNull { ks[it] == settings.stallK && secs[it] == settings.stallSec } ?: 0
        showSub(labels, cur) { i ->
            settings.stallK = ks[i]
            settings.stallSec = secs[i]
            tvToast("『${labels[i]}』")
        }
    }

    /** 扩展菜单：子列表 3 项（节目下载 / 台标文字 / 台名水印开关） */
    private fun showExtSub() {
        val opts = listOf("节目下载", "台标设置", "台名水印")
        showSub(opts, -1, highlightAll = if (settings.showLogo) setOf(2) else emptySet()) { i ->
            when (i) {
                0 -> downloadChannelList()
                1 -> askInput("台标设置", "请输入台标文字", settings.stationLabel) { v ->
                    settings.stationLabel = v
                    applyStationLabel()
                    tvToast(if (v.isBlank()) "『台标已隐藏』" else "『台标已设置：$v』")
                }
                else -> {
                    settings.showLogo = !settings.showLogo
                    updateLogoMark()
                    tvToast(if (settings.showLogo) "『已开启台名水印』" else "『已关闭台名水印』")
                }
            }
        }
    }

    /** 节目下载：当前源全部频道导出为 txt（"分类名,#genre#" + "名称,URL"）到系统 Download 目录 */
    private fun downloadChannelList() {
        val data = sourceData
        if (data == null || data.channelCount == 0) { tvToast("『暂无频道可下载』"); return }
        tvToast("『正在下载节目…』")
        CoroutineScope(Dispatchers.IO).launch {
            val sb = StringBuilder()
            for (cat in data.categories) {
                sb.append(cat.name).append(",#genre#").append('\n')
                for (ch in cat.channels) {
                    for (src in ch.sources) {
                        sb.append(ch.name).append(',').append(src.url).append('\n')
                    }
                }
            }
            val path = writeToDownloads("节目下载.txt", sb.toString())
            withContext(Dispatchers.Main) {
                tvToast(if (path != null) "『已保存到 $path』" else "『节目下载失败』")
            }
        }
    }

    /** 写入公共 Download 目录：API 28 及以下直接写文件；API 29+ 分区存储走 MediaStore */
    private fun writeToDownloads(name: String, content: String): String? {
        return try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, name)
            f.writeText(content)
            f.absolutePath
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 29) try {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver
                    .insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                "Download/$name"
            } catch (e2: Exception) { null } else null
        }
    }

    /** 自定义源：启动 Web 控制台，居中显示控制台地址与二维码，扫码或浏览器访问 */
    @SuppressLint("SetTextI18n")
    private fun showCustomSourcePanel() {
        app.webServer.start()
        val url = "http://${deviceIp()}:${WebConsoleServer.DEFAULT_PORT}"
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding((30 * d).toInt(), (26 * d).toInt(), (30 * d).toInt(), (26 * d).toInt())
        }
        val tvTip = TextView(this).apply {
            text = "手机扫码远程填写：节目线路/地址/后台/EPG，保存后立即生效"
            setTextColor(0xFFCCCCCC.toInt())
            textSize = 15f
            gravity = android.view.Gravity.CENTER
        }
        val tvUrl = TextView(this).apply {
            text = "浏览器输入\n$url"
            setTextColor(0xFF00D2FF.toInt())
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER
            setPadding(0, (12 * d).toInt(), 0, (4 * d).toInt())
        }
        val ivQr = ImageView(this).apply {
            setPadding(0, (8 * d).toInt(), 0, (10 * d).toInt())
            setBackgroundColor(Color.WHITE)  // 白色背景确保二维码可扫
        }
        CoroutineScope(Dispatchers.IO).launch {
            val bmp = try { qrBitmap(url) } catch (e: Exception) { null }
            withContext(Dispatchers.Main) {
                if (bmp != null) {
                    ivQr.setImageBitmap(bmp)
                    ivQr.visibility = View.VISIBLE
                } else {
                    ivQr.visibility = View.GONE
                }
            }
        }
        val btnMore = TextView(this).apply {
            text = "更多自定义"
            setTextColor(0xFF00D2FF.toInt())
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            isFocusable = true
            isClickable = true
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x3300D2FF)
                cornerRadius = 8f * d
            }
            setPadding((24 * d).toInt(), (10 * d).toInt(), (24 * d).toInt(), (10 * d).toInt())
        }
        box.addView(tvTip)
        box.addView(tvUrl)
        box.addView(ivQr)
        box.addView(btnMore)
        var dlg: AlertDialog? = null
        btnMore.setOnClickListener { dlg?.dismiss() }
        val wrap = android.widget.FrameLayout(this).apply {
            val p = (16 * d).toInt()
            setPadding(p, p, p, p)
            addView(box)
        }
        dlg = AlertDialog.Builder(this)
            .setTitle("自定义源")
            .setView(wrap)
            .show()
    }

    /** 用 ZXing 生成二维码位图（带白边 + 纠错级别 H，确保可扫） */
    private fun qrBitmap(content: String, size: Int = 480): Bitmap {
        val hints = mapOf(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.H
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        }
        return bmp
    }

    /** 设备局域网 IP：优先 WifiManager（intToInetAddress 格式），回退网卡枚举，再回退 backendUrl host */
    private fun deviceIp(): String {
        // 1) WifiManager 的 ipAddress（模拟器/真机常返回 0，不可靠）
        val wifiIp = try {
            ((applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.connectionInfo?.ipAddress ?: 0)
        } catch (e: Exception) { 0 }
        if (wifiIp != 0) {
            return "${wifiIp and 0xFF}.${(wifiIp shr 8) and 0xFF}.${(wifiIp shr 16) and 0xFF}.${(wifiIp shr 24) and 0xFF}"
        }
        // 2) 网卡枚举（过滤 0.0.0.0 / 127.x / 不可用）
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (host != "0.0.0.0" && !host.startsWith("127.")) return host
                    }
                }
            }
        } catch (e: Exception) { }
        // 3) 回退：从 backendUrl 的 host 取 IP（如果 backendUrl 是 IP:port 形式）
        val url = settings.backendUrl
        if (url.contains("/")) {
            try {
                val host = java.net.URL(url).host
                // 只接受 IP 形式（数字+点），拒绝域名（tv8.lsxxy6.de5.net 这类）
                if (host.isNotEmpty() && host.contains(".") && host.none { it.isLetter() }) {
                    return host
                }
            } catch (_: Exception) { }
        }
        return "127.0.0.1"
    }

    /** 左上角台标显示（台标文字为空则隐藏） */
    private fun applyStationLabel() {
        val label = settings.stationLabel
        tvStation.text = label
        tvStation.visibility = if (label.isBlank()) View.GONE else View.VISIBLE
    }

    /** 左上角台名水印（扩展菜单-台标设置开启时显示当前台名，换台更新） */
    private fun updateLogoMark() {
        val ch = channels.getOrNull(channelIndex)
        if (settings.showLogo && ch != null) {
            tvLogoMark.text = ch.name
            tvLogoMark.visibility = View.VISIBLE
        } else {
            tvLogoMark.visibility = View.GONE
        }
    }

    private fun showExitDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_exit, null)
        val img = view.findViewById<android.widget.ImageView>(R.id.iv_exit_img)
        val url = settings.exitImageUrl
        if (url.isNotBlank()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val req = okhttp3.Request.Builder().url(url)
                        .header("User-Agent", settings.userAgent).build()
                    val b = okhttp3.OkHttpClient().newCall(req).execute().use { r ->
                        if (!r.isSuccessful) null else r.body?.bytes()
                    } ?: return@launch
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)
                    withContext(Dispatchers.Main) { img.setImageBitmap(bmp) }
                } catch (e: Exception) { /* 忽略 */ }
            }
        }
        val dlg = AlertDialog.Builder(this).setView(view).create()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        // 默认焦点落在「退出」（否则 AlertDialog 会聚焦第一个控件「设置」，按确认会误入设置）
        dlg.setOnShowListener {
            view.findViewById<TextView>(R.id.btn_exit_ok).post {
                view.findViewById<TextView>(R.id.btn_exit_ok).requestFocus()
            }
        }
        dlg.show()
        view.findViewById<TextView>(R.id.btn_exit_ok).setOnClickListener {
            dlg.dismiss(); finishAffinity()
        }
        view.findViewById<TextView>(R.id.btn_exit_back).setOnClickListener { dlg.dismiss() }
        view.findViewById<TextView>(R.id.btn_exit_settings).setOnClickListener {
            dlg.dismiss()
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        // 图片加载成功才显示，避免空白占位
        img.visibility = if (url.isBlank()) View.GONE else View.VISIBLE
    }

    // ---------- PlayerManager.Listener ----------

    override fun onPlaying(source: com.hometv.app.data.SourceLine, lineIndex: Int) {
        tvPlayLine.text = "播放中：线路 ${lineIndex + 1}"
        showInfoBar()
    }

    override fun onError(msg: String) = tvToast(friendlyError(msg))

    /** 把 ExoPlayer 错误码翻译成用户能看懂的提示 */
    private fun friendlyError(raw: String): String = when {
        raw.contains("PARSING_CONTAINER_UNSUPPORTED") ->
            "该频道为 H.265/HEVC 编码，当前设备不支持解码（真机电视盒子通常可播放）"
        raw.contains("DECODING_FAILED") || raw.contains("DECODER_INIT") ->
            "解码失败：设备不支持该视频编码"
        raw.contains("IO_NETWORK_READ_FAILED") || raw.contains("CONNECT") ->
            "网络读取失败，请检查网络连接"
        raw.contains("TIMEOUT") -> "连接超时，请稍后再试"
        raw.contains("HTTP") -> "源服务器返回错误：$raw"
        else -> "播放失败：$raw"
    }

    override fun onBuffering(loading: Boolean) {
        findViewById<View>(R.id.pb_buffer)?.visibility = if (loading) View.VISIBLE else View.GONE
    }

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode) {
            // 离开界面继续播放（后台播放），由 PiP 接管
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterPictureInPictureMode(
                android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(16, 9)).build()
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        stopAnnouncements()
        playerManager.release()
    }

    companion object {
        private const val HIDE_MS = 6000L
        private const val INFO_MS = 2500L
        private const val HEARTBEAT_MS = 5 * 60 * 1000L
    }
}
