package com.hometv.app.net

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 后台接口访问封装：HttpURLConnection POST（form 表单）+ org.json 解析。
 * 同步阻塞实现，必须在子线程调用；连接/读取超时均为 10 秒。
 *
 * 后台响应格式：HTTP 恒为 200，业务码在 JSON body 中 {code, msg, data}。
 */
object ApiClient {

    /** 连接/读取超时（毫秒） */
    const val TIMEOUT_MS = 10_000

    /** 一次接口调用的结果 */
    data class ApiResult(
        val ok: Boolean,       // 业务 code == 200
        val code: Int,         // 业务码（网络/解析异常时为 -1）
        val msg: String,       // 提示信息（含网络错误原因）
        val body: JSONObject?  // 完整 JSON 响应
    )

    /**
     * POST {baseUrl}?action=xxx（baseUrl 已含 ? 时用 & 拼接），表单参数 UTF-8 编码。
     * @param baseUrl 形如 http://192.168.1.100/mytv_admin/api.php
     */
    fun postAction(baseUrl: String, action: String, params: Map<String, String>): ApiResult {
        val root = baseUrl.trim()
        if (root.isBlank()) return ApiResult(false, -1, "后台地址为空", null)
        val urlStr = if (root.contains('?')) "$root&action=$action" else "$root?action=$action"
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.doOutput = true
            conn.useCaches = false

            val form = StringBuilder()
            for ((k, v) in params) {
                if (form.isNotEmpty()) form.append('&')
                form.append(URLEncoder.encode(k, "UTF-8"))
                    .append('=')
                    .append(URLEncoder.encode(v, "UTF-8"))
            }
            val bytes = form.toString().toByteArray(Charsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.setRequestProperty("X-Api-Key", "mytv_secret_key_2024")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.outputStream.use { it.write(bytes) }

            val httpCode = conn.responseCode
            val text = readText(conn, httpCode)
            if (httpCode != 200) return ApiResult(false, httpCode, "HTTP $httpCode", null)
            val json = JSONObject(text ?: "")
            val code = json.optInt("code", -1)
            val msg = json.optString("msg", "")
            ApiResult(code == 200, code, msg.ifBlank { "未知错误" }, json)
        } catch (e: Exception) {
            ApiResult(false, -1, e.message ?: e.javaClass.simpleName, null)
        } finally {
            conn?.disconnect()
        }
    }

    private fun readText(conn: HttpURLConnection, httpCode: Int): String? = try {
        val stream = if (httpCode in 200..299) conn.inputStream
        else conn.errorStream ?: conn.inputStream
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { r ->
            val sb = StringBuilder()
            var line: String? = r.readLine()
            while (line != null) {
                sb.append(line)
                line = r.readLine()
            }
            sb.toString()
        }
    } catch (_: Exception) {
        null
    }
}
