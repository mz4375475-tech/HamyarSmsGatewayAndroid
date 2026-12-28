package ir.hamyardanesh.smsgateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class GatewayService : Service() {
    @Volatile private var running = false
    private val prefs by lazy { getSharedPreferences("gateway", MODE_PRIVATE) }
    private var worker: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopWork(); stopSelf(); return START_NOT_STICKY }
        if (!running) {
            startForeground(NOTIFICATION_ID, buildNotification("در انتظار پیام‌های سامانه"))
            running = true
            worker = Thread { pollingLoop() }.also { it.name = "HamyarSmsPoller"; it.start() }
        }
        return START_STICKY
    }

    private fun pollingLoop() {
        while (running) {
            try {
                val base = prefs.getString("server", "") ?: ""
                val token = prefs.getString("token", "") ?: ""
                if (base.isBlank() || token.isBlank()) throw Exception("تنظیمات اتصال موجود نیست")
                val response = request("$base/api/sms-gateway/poll", "GET", token, null)
                val job = response.optJSONObject("message")
                if (job != null) {
                    val id = job.getInt("id")
                    val phone = job.getString("phone")
                    val message = job.getString("text")
                    updateNotification("در حال ارسال پیام شماره $id")
                    sendSms(id, phone, message, base, token)
                    Thread.sleep(1500)
                } else {
                    updateNotification("متصل؛ در انتظار پیام جدید")
                    Thread.sleep((response.optInt("poll_seconds", 12).coerceIn(8, 60)) * 1000L)
                }
            } catch (e: Exception) {
                updateNotification("اختلال ارتباط؛ تلاش مجدد در ۲۰ ثانیه")
                try { Thread.sleep(20000) } catch (_: InterruptedException) { }
            }
        }
    }

    private fun sendSms(id: Int, phone: String, text: String, base: String, token: String) {
        try {
            @Suppress("DEPRECATION")
            val sms = if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sms.divideMessage(text)
            val sentIntents = ArrayList<PendingIntent>()
            val stateKey = "sms_$id"
            prefs.edit().putInt("${stateKey}_count", parts.size).putInt("${stateKey}_done", 0)
                .putBoolean("${stateKey}_failed", false).putString("${stateKey}_base", base)
                .putString("${stateKey}_token", token).putString("${stateKey}_phone", phone).apply()
            parts.forEachIndexed { index, _ ->
                val intent = Intent(this, SmsSentReceiver::class.java).apply {
                    action = "ir.hamyardanesh.smsgateway.SMS_SENT_${id}_${index}"
                    putExtra("job_id", id); putExtra("part_count", parts.size)
                }
                sentIntents.add(PendingIntent.getBroadcast(this, id * 1000 + index, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            }
            if (parts.size == 1) sms.sendTextMessage(phone, null, text, sentIntents[0], null)
            else sms.sendMultipartTextMessage(phone, null, parts, sentIntents, null)
        } catch (e: Exception) {
            reportResult(id, "failed", e.message ?: "خطا در ارسال پیامک", base, token)
        }
    }

    private fun request(url: String, method: String, token: String, body: String?): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Accept", "application/json")
            if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json; charset=utf-8") }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
            if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}: $raw")
            return JSONObject(raw)
        } finally { conn.disconnect() }
    }

    fun reportResult(id: Int, status: String, detail: String, base: String, token: String) {
        try {
            request("$base/api/sms-gateway/result", "POST", token,
                JSONObject().put("id", id).put("status", status).put("detail", detail).toString())
        } catch (_: Exception) { updateNotification("نتیجه پیام $id به سرور نرسید؛ بررسی اتصال لازم است") }
    }

    private fun buildNotification(message: String): Notification {
        val channelId = "hamyar_sms_gateway"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(channelId, "درگاه پیامک همیار دانش", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.sym_action_email).setContentTitle("درگاه پیامک همیار دانش")
            .setContentText(message).setOngoing(true).setContentIntent(open).build()
    }

    private fun updateNotification(message: String) {
        try { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message)) } catch (_: Exception) { }
    }
    private fun stopWork() { running = false; worker?.interrupt(); worker = null; stopForeground(STOP_FOREGROUND_REMOVE) }
    override fun onDestroy() { stopWork(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "ir.hamyardanesh.smsgateway.START"
        const val ACTION_STOP = "ir.hamyardanesh.smsgateway.STOP"
        const val NOTIFICATION_ID = 4107
    }
}
