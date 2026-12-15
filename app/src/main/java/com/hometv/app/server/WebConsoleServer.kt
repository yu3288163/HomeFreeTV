package com.hometv.app.server

import com.hometv.app.data.SettingsStore
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.NetworkInterface

/**
 * Web 传源控制台（对应原版"自定义源：浏览器输入 http://IP:2020"）。
 * 手机/电脑浏览器访问 http://盒子IP:2020 即可远程设置节目地址。
 * 原生 ServerSocket 实现，仅支持 GET / 与 POST /save。
 */
class WebConsoleServer(private val settings: SettingsStore, private val port: Int = DEFAULT_PORT) {

    companion object {
        /** 原版自定义源控制台端口 */
        const val DEFAULT_PORT = 2020
    }

    @Volatile private var running = false
    private var thread: Thread? = null

    /** 保存后回调（电视端重新加载频道，无需重启），在服务器线程触发 */
    var onSaved: (() -> Unit)? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread {
            try {
                ServerSocket(port).use { server ->
                    server.reuseAddress = true
                    while (running) {
                        val socket = try { server.accept() } catch (e: Exception) { break }
                        handle(socket)
                    }
                }
            } catch (_: Exception) { /* 端口占用等情况静默退出 */ }
        }.also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    /** 控制台地址（取本机第一个局域网 IPv4） */
    fun consoleUrl(): String = "http://${localIp().firstOrNull() ?: "0.0.0.0"}:$port"

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 8000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length", true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                val body = if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = reader.read(buf, read, contentLength - read)
                        if (n < 0) break
                        read += n
                    }
                    String(buf, 0, read)
                } else ""

                val parts = requestLine.split(" ")
                if (parts.size < 2) return write(s, "400 Bad Request", "Bad Request")
                val (status, content) = route(parts[0], parts[1], body)
                write(s, status, content)
            }
        } catch (_: Exception) { }
    }

    private fun route(method: String, path: String, body: String): Pair<String, String> {
        return when {
            method == "GET" && (path == "/" || path.startsWith("/index")) ->
                "200 OK" to page()
            method == "POST" && path.startsWith("/save") -> {
                val form = parseForm(body)
                settings.channelUrl = form["channel"]?.trim().orEmpty()
                settings.channelUrl2 = form["channel2"]?.trim().orEmpty()
                settings.channelUrl3 = form["channel3"]?.trim().orEmpty()
                settings.customUrl = form["custom"]?.trim().orEmpty()
                settings.backendUrl = form["backend"]?.trim().orEmpty()
                settings.authCode = form["authcode"]?.trim().orEmpty()
                settings.backendEnabled = form["backend_enabled"] == "1"
                settings.epgUrl = form["epg"]?.trim().orEmpty().ifBlank { com.hometv.app.data.SettingsStore.DEFAULT_EPG_URL }
                val line = form["channel_line"]?.toIntOrNull() ?: -1
                settings.channelLine = if (line in -1..2) line else -1
                onSaved?.invoke()
                "200 OK" to okPage()
            }
            else -> "404 Not Found" to "<meta charset='utf-8'>Not Found"
        }
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split('&')
            .mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null
                else URLDecoder.decode(it.substring(0, i), "UTF-8") to
                        URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()

    private fun page(): String {
        val ips = localIp()
        val list = ips.joinToString("") { "<span class='addr'>http://$it:$port</span>" }
        val lineOptions = listOf(-1 to "后台套餐频道", 0 to "节目一线", 1 to "节目二线", 2 to "节目三线")
        val lineSel = lineOptions.joinToString("") { (v, label) ->
            "<option value='$v'${if (settings.channelLine == v) " selected" else ""}>$label</option>"
        }
        return """<!DOCTYPE html>
<meta charset='utf-8'>
<meta name='viewport' content='width=device-width,initial-scale=1'>
<title>家庭免费TV · 本地云平台</title>
<style>
  * { box-sizing:border-box; margin:0; padding:0; }
  body { background:#0d1117; color:#e6edf3; font:15px/1.6 -apple-system,'Microsoft YaHei',sans-serif; }
  .wrap { max-width:560px; margin:0 auto; padding:24px 16px 48px; }
  .head { text-align:center; padding:20px 0 14px; }
  .head h1 { font-size:21px; color:#fff; letter-spacing:1px; }
  .head .logo { display:inline-block; width:40px; height:40px; line-height:40px; border-radius:10px;
       background:linear-gradient(135deg,#00d2ff,#3377ff); color:#fff; font-weight:bold; font-size:20px; margin-bottom:8px; }
  .addr-box { background:#161b22; border:1px solid #30363d; border-radius:10px; padding:10px 14px;
       text-align:center; font-size:13px; color:#8b949e; margin-bottom:18px; }
  .addr { color:#58a6ff; font-family:Consolas,monospace; }
  .card { background:#161b22; border:1px solid #30363d; border-radius:12px; padding:16px; margin-bottom:14px; }
  .card h2 { font-size:14px; color:#00d2ff; margin-bottom:12px; font-weight:600; }
  label { display:block; font-size:13px; color:#8b949e; margin:10px 0 4px; }
  input[type=text] { width:100%; background:#0d1117; border:1px solid #30363d; border-radius:8px;
       padding:10px 12px; color:#e6edf3; font-size:14px; font-family:Consolas,monospace; }
  input[type=text]:focus { outline:none; border-color:#00d2ff; }
  select { width:100%; background:#0d1117; border:1px solid #30363d; border-radius:8px;
       padding:10px 12px; color:#e6edf3; font-size:14px; }
  .switch { display:flex; align-items:center; gap:10px; margin-top:4px; cursor:pointer; }
  .switch input[type=checkbox] { width:18px; height:18px; accent-color:#00d2ff; }
  .switch span { font-size:14px; color:#e6edf3; }
  .hint { font-size:12px; color:#6e7681; margin-top:2px; }
  .save { width:100%; margin-top:16px; background:linear-gradient(135deg,#00d2ff,#3377ff); color:#fff;
       border:none; border-radius:10px; padding:13px; font-size:16px; font-weight:600; letter-spacing:2px; cursor:pointer; }
  .save:active { opacity:.85; }
</style>
<div class='wrap'>
  <div class='head'>
    <div class='logo'>TV</div>
    <h1>家庭免费TV · 本地云平台</h1>
  </div>
  <div class='addr-box'>手机与电视连同一 Wi-Fi · 控制台地址<br>$list</div>
  <form method='post' action='/save'>
    <div class='card'>
      <h2>频道来源</h2>
      <label>当前节目线路（频道清单来源）</label>
      <select name='channel_line'>$lineSel</select>
      <label class='switch' style='margin-top:12px'>
        <input type='checkbox' name='backend_enabled' value='1'${if (settings.backendEnabled) " checked" else ""}>
        <span>启用后台对接（后台套餐频道模式下生效）</span>
      </label>
    </div>
    <div class='card'>
      <h2>节目线路地址</h2>
      <label>节目一线地址</label>
      <input type='text' name='channel' value='${esc(settings.channelUrl)}' placeholder='http://'>
      <label>节目二线地址<span class='hint'>（可留空）</span></label>
      <input type='text' name='channel2' value='${esc(settings.channelUrl2)}' placeholder='http://'>
      <label>节目三线地址<span class='hint'>（可留空）</span></label>
      <input type='text' name='channel3' value='${esc(settings.channelUrl3)}' placeholder='http://'>
      <label>自定义源<span class='hint'>（优先于节目线路）</span></label>
      <input type='text' name='custom' value='${esc(settings.customUrl)}' placeholder='http:// 或本地路径'>
    </div>
    <div class='card'>
      <h2>节目单 · 后台</h2>
      <label>EPG 地址（节目单）</label>
      <input type='text' name='epg' value='${esc(settings.epgUrl)}'>
      <label>后台地址</label>
      <input type='text' name='backend' value='${esc(settings.backendUrl)}' placeholder='http://IP/api.php'>
      <label>后台授权码<span class='hint'>（留空 = 游客）</span></label>
      <input type='text' name='authcode' value='${esc(settings.authCode)}' placeholder='GUEST'>
    </div>
    <button class='save' type='submit'>保 存</button>
  </form>
</div>"""
    }

    private fun okPage(): String =
        """<!DOCTYPE html>
<meta charset='utf-8'>
<meta name='viewport' content='width=device-width,initial-scale=1'>
<title>保存成功</title>
<style>
  body { background:#0d1117; color:#e6edf3; text-align:center; font:15px/1.6 -apple-system,'Microsoft YaHei',sans-serif; padding-top:80px; }
  .ok { font-size:40px; }
  h2 { font-size:18px; font-weight:500; margin:16px 0 24px; }
  a { color:#58a6ff; text-decoration:none; border:1px solid #30363d; border-radius:8px; padding:9px 22px; display:inline-block; }
</style>
<div class='ok'>✅</div>
<h2>保存成功，电视端正在重新加载频道…</h2>
<a href='/'>返回继续设置</a>"""

    /** HTML 属性转义（地址常含 & 等） */
    private fun esc(v: String): String =
        v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;")

    private fun localIp(): List<String> {
        val out = mutableListOf<String>()
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr.isLoopbackAddress) continue
                    if (addr is java.net.Inet4Address) {
                        val host = addr.hostAddress ?: continue
                        if (host != "0.0.0.0" && !host.startsWith("127.")) out.add(host)
                    }
                }
            }
        } catch (_: Exception) { }
        if (out.isEmpty()) out.add("127.0.0.1")
        return out
    }

    private fun write(socket: Socket, status: String, html: String) {
        val data = html.toByteArray(Charsets.UTF_8)
        socket.getOutputStream().write(
            ("HTTP/1.1 $status\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${data.size}\r\n" +
                    "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8) + data
        )
        socket.getOutputStream().flush()
    }
}
