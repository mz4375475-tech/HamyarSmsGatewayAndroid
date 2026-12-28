package ir.hamyardanesh.smsgateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class SmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("job_id", -1)
        val count = intent.getIntExtra("part_count", 1)
        if (id < 0) return
        val prefs = context.getSharedPreferences("gateway", Context.MODE_PRIVATE)
        val key = "sms_$id"
        val failed = resultCode != android.app.Activity.RESULT_OK
        val done = prefs.getInt("${key}_done", 0) + 1
        val anyFailed = prefs.getBoolean("${key}_failed", false) || failed
        prefs.edit().putInt("${key}_done", done).putBoolean("${key}_failed", anyFailed).apply()
        if (done >= count) {
            val status = if (anyFailed) "failed" else "sent"
            val detail = if (anyFailed) "ارسال یک یا چند بخش پیامک ناموفق بود (کد $resultCode)" else "پیامک از طریق سیم‌کارت به شبکه ارسال شد."
            val base = prefs.getString("${key}_base", "") ?: ""
            val token = prefs.getString("${key}_token", "") ?: ""
            Thread {
                try {
                    val conn = URL("$base/api/sms-gateway/result").openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"; conn.connectTimeout = 15000; conn.readTimeout = 15000
                    conn.doOutput = true
                    conn.setRequestProperty("Authorization", "Bearer $token")
                    conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val body = JSONObject().put("id", id).put("status", status).put("detail", detail).toString()
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    conn.inputStream.close(); conn.disconnect()
                } catch (_: Exception) { }
            }.start()
            prefs.edit().remove("${key}_base").remove("${key}_token").remove("${key}_count")
                .remove("${key}_done").remove("${key}_failed").remove("${key}_phone").apply()
        }
    }
}
