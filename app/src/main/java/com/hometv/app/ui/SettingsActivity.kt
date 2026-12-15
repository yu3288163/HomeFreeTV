package com.hometv.app.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.hometv.app.App
import com.hometv.app.R

/**
 * 设置页：与原版功能一一对应。
 */
class SettingsActivity : AppCompatActivity() {

    private val settings by lazy { (application as App).settings }
    private val app by lazy { application as App }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val etEpg = findViewById<EditText>(R.id.et_epg_url)
        val etEpg2 = findViewById<EditText>(R.id.et_epg_url2)
        val etEpg3 = findViewById<EditText>(R.id.et_epg_url3)
        val etUa = findViewById<EditText>(R.id.et_ua)
        val etSplash = findViewById<EditText>(R.id.et_splash)
        val etExit = findViewById<EditText>(R.id.et_exit_img)
        val spTimeout = findViewById<Spinner>(R.id.sp_timeout)
        val spAspect = findViewById<Spinner>(R.id.sp_aspect)
        val etCustom = findViewById<EditText>(R.id.et_custom_url)
        val etPassword = findViewById<EditText>(R.id.et_password)
        val etBackendUrl = findViewById<EditText>(R.id.et_backend_url)
        val etAuthCode = findViewById<EditText>(R.id.et_auth_code)

        etEpg.setText(settings.epgUrl)
        etEpg2.setText(settings.epgUrl2)
        etEpg3.setText(settings.epgUrl3)
        etUa.setText(settings.userAgent)
        etSplash.setText(settings.splashUrl)
        etExit.setText(settings.exitImageUrl)
        etCustom.setText(settings.customUrl)
        etPassword.setText(settings.password)
        etBackendUrl.setText(settings.backendUrl)
        etAuthCode.setText(settings.authCode)

        spTimeout.adapter = spinnerOf(arrayOf("不换源", "5秒", "10秒", "15秒", "20秒", "25秒", "30秒"))
        spTimeout.setSelection(listOf(0, 5, 10, 15, 20, 25, 30).indexOf(settings.timeoutSwitch).coerceAtLeast(0))

        spAspect.adapter = spinnerOf(arrayOf("适应", "16:9", "4:3", "铺满", "拉伸"))
        spAspect.setSelection(settings.aspectMode)

        fun bindSwitch(id: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
            val b = findViewById<Button>(id)
            fun refresh() { b.text = "${b.tag}：${if (get()) "开" else "关"}" }
            b.tag = b.text
            refresh()
            b.setOnClickListener { set(!get()); refresh() }
        }

        bindSwitch(R.id.btn_show_epg, settings::showEpg) { settings.showEpg = it }
        bindSwitch(R.id.btn_catchup, settings::showCatchupList) { settings.showCatchupList = it }
        bindSwitch(R.id.btn_show_time, settings::showTime) { settings.showTime = it }
        bindSwitch(R.id.btn_show_speed, settings::showSpeed) { settings.showSpeed = it }
        bindSwitch(R.id.btn_show_info, settings::showProgramInfo) { settings.showProgramInfo = it }
        bindSwitch(R.id.btn_hide_num, settings::hideChannelNumber) { settings.hideChannelNumber = it }
        bindSwitch(R.id.btn_eye_care, settings::eyeCare) { settings.eyeCare = it }
        bindSwitch(R.id.btn_classic, settings::classicList) { settings.classicList = it }
        bindSwitch(R.id.btn_cross_cat, settings::crossCategory) { settings.crossCategory = it }
        bindSwitch(R.id.btn_invert, settings::invertSwitch) { settings.invertSwitch = it }
        bindSwitch(R.id.btn_remember_src, settings::rememberSource) { settings.rememberSource = it }
        bindSwitch(R.id.btn_boot, settings::bootAutoStart) { settings.bootAutoStart = it }
        bindSwitch(R.id.btn_quick_exit, settings::quickExit) { settings.quickExit = it }
        bindSwitch(R.id.btn_timeshift, settings::timeshift) { settings.timeshift = it }
        bindSwitch(R.id.btn_exit_confirm, settings::exitConfirm) { settings.exitConfirm = it }
        bindSwitch(R.id.btn_web_push, settings::webPush) {
            settings.webPush = it
            Toast.makeText(this, if (it) "Web传源已开启，需重启才能生效" else "Web传源已关闭，需重启才能生效", Toast.LENGTH_SHORT).show()
        }

        // 下载节目到本地（立即刷新缓存，下次启动生效）
        findViewById<Button>(R.id.btn_download_program).setOnClickListener {
            Toast.makeText(this, "节目列表正在下载中，请稍后...", Toast.LENGTH_SHORT).show()
            Thread {
                val result = (application as App).sourceRepo.loadWithReason(true)
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (result.data != null) "节目列表下载完成，下次启动生效" else "下载节目列表失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }.start()
        }

        // 清除所有数据（需二次确认）
        findViewById<Button>(R.id.btn_clear_all).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("清除(慎重)")
                .setMessage("将清除节目地址、收藏、预约等所有数据，确定继续？")
                .setPositiveButton("确定") { _, _ ->
                    settings.clearAll()
                    Toast.makeText(this, "所有数据已经清空", Toast.LENGTH_SHORT).show()
                    finish()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        findViewById<Button>(R.id.btn_save).setOnClickListener {
            val oldBackendUrl = settings.backendUrl
            val oldAuthCode = settings.authCode
            // 用户改过 EPG 填写项则视为自定义 EPG，后台线路不再覆盖
            val epgChanged = etEpg.text.toString().trim() != settings.epgUrl ||
                    etEpg2.text.toString().trim() != settings.epgUrl2 ||
                    etEpg3.text.toString().trim() != settings.epgUrl3
            if (epgChanged) settings.epgCustom = true
            settings.epgUrl = etEpg.text.toString().trim()
            settings.epgUrl2 = etEpg2.text.toString().trim()
            settings.epgUrl3 = etEpg3.text.toString().trim()
            settings.userAgent = etUa.text.toString().trim().ifBlank { com.hometv.app.data.SettingsStore.DEFAULT_UA }
            settings.splashUrl = etSplash.text.toString().trim()
            settings.exitImageUrl = etExit.text.toString().trim()
            settings.customUrl = etCustom.text.toString().trim()
            settings.password = etPassword.text.toString().trim()
            settings.backendUrl = etBackendUrl.text.toString().trim()
            settings.authCode = etAuthCode.text.toString().trim()
            // 后台地址/授权码变更后清除已验证状态，下次连接重新 verify
            if (settings.backendUrl != oldBackendUrl || settings.authCode != oldAuthCode) {
                app.backend.resetAuth()
            }
            settings.timeoutSwitch = listOf(0, 5, 10, 15, 20, 25, 30)[spTimeout.selectedItemPosition]
            settings.aspectMode = spAspect.selectedItemPosition
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun spinnerOf(items: Array<String>) =
        ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
}
