package ir.hamyardanesh.smsgateway

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("gateway", MODE_PRIVATE) }
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var server: EditText
    private lateinit var code: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (18 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        root.addView(TextView(this).apply {
            text = "درگاه پیامک همیار دانش"
            textSize = 23f
            setTextColor(0xFF124B3D.toInt())
            gravity = Gravity.CENTER
        }, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        root.addView(TextView(this).apply {
            text = "این گوشی پیامک‌های صف‌شده در سامانه را با سیم‌کارت ارسال می‌کند. برای شروع، نشانی سرور و کد اتصال مدیر را وارد کنید."
            textSize = 15f
            setPadding(0, pad, 0, pad)
        })
        server = EditText(this).apply {
            hint = "نشانی سرور، مانند https://hamyare-danesh.ir"
            setSingleLine(true)
            setText(prefs.getString("server", "https://hamyare-danesh.ir"))
        }
        root.addView(server, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        code = EditText(this).apply {
            hint = "کد اتصال یک‌بارمصرف"
            setSingleLine(true)
        }
        root.addView(code, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        val pair = Button(this).apply {
            text = "اتصال گوشی به سامانه"
            setOnClickListener { pairDevice() }
        }
        root.addView(pair, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        val start = Button(this).apply {
            text = "شروع دریافت و ارسال پیامک‌ها"
            setOnClickListener { startGateway() }
        }
        root.addView(start, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        val stop = Button(this).apply {
            text = "توقف ارسال پیامک‌ها"
            setOnClickListener { stopService(Intent(this@MainActivity, GatewayService::class.java)); setStatus("ارسال متوقف شد.") }
        }
        root.addView(stop, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        status = TextView(this).apply {
            textSize = 15f
            setPadding(0, pad, 0, 0)
            text = if (prefs.getString("token", null).isNullOrBlank()) "وضعیت: هنوز متصل نشده است." else "وضعیت: گوشی متصل است؛ برای ارسال، دکمه شروع را بزنید."
        }
        root.addView(status, match(LinearLayout.LayoutParams.MATCH_PARENT, wrap()))
        setContentView(root)
        requestNeededPermissions()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf(Manifest.permission.SEND_SMS)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 77)
    }

    private fun pairDevice() {
        val base = server.text.toString().trim().trimEnd('/')
        val pairCode = code.text.toString().trim()
        if (!base.startsWith("https://") || pairCode.isBlank()) {
            toast("نشانی HTTPS و کد اتصال را وارد کنید.")
            return
        }
        prefs.edit().putString("server", base).apply()
        setStatus("در حال اتصال به سامانه...")
        executor.execute {
            try {
                val deviceId = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
                    prefs.edit().putString("device_id", it).apply()
                }
                val body = JSONObject().put("pair_code", pairCode)
                    .put("device_id", deviceId).put("device_name", "realme Android ${Build.VERSION.RELEASE}")
                val response = request("$base/api/sms-gateway/pair", "POST", null, body.toString())
                if (response.optBoolean("ok") && response.has("token")) {
                    prefs.edit().putString("token", response.getString("token")).apply()
                    runOnUiThread { code.setText(""); setStatus("اتصال با موفقیت انجام شد. اکنون دکمه شروع را بزنید.") }
                } else throw Exception(response.optString("error", "پاسخ نامعتبر سرور"))
            } catch (e: Exception) {
                runOnUiThread { setStatus("خطا در اتصال: ${e.message}") }
            }
        }
    }

    private fun startGateway() {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions(); toast("ابتدا مجوز ارسال پیامک را تأیید کنید."); return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions(); toast("برای نمایش وضعیت دائمی، مجوز اعلان را تأیید کنید."); return
        }
        val token = prefs.getString("token", null)
        val base = prefs.getString("server", null)
        if (token.isNullOrBlank() || base.isNullOrBlank()) { toast("ابتدا گوشی را به سامانه متصل کنید."); return }
        val intent = Intent(this, GatewayService::class.java).apply { action = GatewayService.ACTION_START }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        setStatus("درگاه فعال شد. اعلان دائمی وضعیت ارسال را نشان می‌دهد.")
    }

    private fun request(url: String, method: String, token: String?, body: String?): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json; charset=utf-8") }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            if (conn.responseCode !in 200..299) throw Exception(JSONObject(text).optString("error", "HTTP ${conn.responseCode}"))
            return JSONObject(text)
        } finally { conn.disconnect() }
    }

    private fun setStatus(value: String) { status.text = "وضعیت: $value" }
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    private fun match(w: Int, h: Int) = LinearLayout.LayoutParams(w, h).apply { bottomMargin = 8 }
    private fun wrap() = LinearLayout.LayoutParams.WRAP_CONTENT
}
