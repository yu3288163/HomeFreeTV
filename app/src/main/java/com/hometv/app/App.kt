package com.hometv.app

import android.app.Application
import com.hometv.app.data.EpgRepository
import com.hometv.app.data.SettingsStore
import com.hometv.app.data.SourceRepository

class App : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var sourceRepo: SourceRepository
        private set
    lateinit var epgRepo: EpgRepository
        private set
    lateinit var webServer: com.hometv.app.server.WebConsoleServer
        private set
    lateinit var backend: com.hometv.app.data.BackendProvider
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        sourceRepo = SourceRepository(settings, cacheDir)
        epgRepo = EpgRepository(settings)
        webServer = com.hometv.app.server.WebConsoleServer(settings)
        backend = com.hometv.app.data.BackendProvider(settings, this)
        // 自定义源控制台常驻启动（原版 http://IP:2020）
        webServer.start()
    }
}
