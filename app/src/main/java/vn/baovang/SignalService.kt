package vn.baovang

import android.app.*
import android.content.Intent
import android.os.*
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class SignalService : Service() {
    companion object {
        @Volatile var status = "Đang tắt"
        val log = CopyOnWriteArrayList<String>()
    }
    private val h = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private var ws: WebSocket? = null
    private val bars = TreeMap<Long, Bar>()
    private var last = 0L
    private var opened = 0L
    private var id = 100
    private val KL_MIN = 2000.0      // ngưỡng khối lượng nến M5 (đổi số này nếu muốn)
    private val sigSent = HashSet<String>()   // "giờnến-MUA/BÁN" đã báo, tránh báo lặp trong cùng nến
    private val klSent = HashSet<Long>()      // giờ nến đã báo KL, tránh báo lặp trong cùng nến
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("run", "Đang chạy", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("sig", "Tín hiệu", NotificationManager.IMPORTANCE_HIGH))
        startForeground(1, note("run", "Báo Vàng đang chạy"))
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "baovang:run")
        wake?.acquire()
        h.post(object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                if (ws == null || (now - last > 90_000 && now - opened > 90_000)) connect()
                else check()
                h.postDelayed(this, 10_000)
            }
        })
    }

    override fun onStartCommand(i: Intent?, f: Int, s: Int) = START_STICKY

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null); ws?.cancel(); wake?.release(); status = "Đang tắt"
        super.onDestroy()
    }

    private fun note(ch: String, title: String) = Notification.Builder(this, ch)
        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun push(msg: String) {
        getSystemService(NotificationManager::class.java).notify(id++, note("sig", msg))
        log.add(0, SimpleDateFormat("HH:mm dd/MM", Locale.US).format(Date()) + "  " + msg)
        while (log.size > 50) log.removeAt(log.size - 1)
    }

    private fun send(w: WebSocket, m: String, vararg p: Any) {
        val s = JSONObject().put("m", m).put("p", JSONArray(p.toList())).toString()
        w.send("~m~${s.length}~m~$s")
    }

    private fun connect() {
        ws?.cancel(); bars.clear(); status = "Đang kết nối..."
        opened = System.currentTimeMillis()
        val req = Request.Builder().url("wss://data.tradingview.com/socket.io/websocket")
            .header("Origin", "https://www.tradingview.com").build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(w: WebSocket, r: Response) {
                send(w, "set_auth_token", "unauthorized_user_token")
                send(w, "chart_create_session", "cs_bv", "")
                send(w, "resolve_symbol", "cs_bv", "s1", "={\"symbol\":\"OANDA:XAUUSD\"}")
                send(w, "create_series", "cs_bv", "sds", "s1", "s1", "5", 5000)
            }
            override fun onMessage(w: WebSocket, text: String) { h.post { if (w === ws) read(w, text) } }
            override fun onFailure(w: WebSocket, t: Throwable, r: Response?) { h.post { if (w === ws) { ws = null; status = "Mất kết nối, sẽ thử lại" } } }
            override fun onClosed(w: WebSocket, c: Int, r: String) { h.post { if (w === ws) ws = null } }
        })
    }

    private fun read(w: WebSocket, text: String) {
        for (part in text.split(Regex("~m~\\d+~m~"))) {
            if (part.startsWith("~h~")) { w.send("~m~${part.length}~m~$part"); continue }
            if (!part.startsWith("{")) continue
            val o = JSONObject(part)
            val m = o.optString("m")
            if (m != "timescale_update" && m != "du") continue
            val arr = o.getJSONArray("p").optJSONObject(1)?.optJSONObject("sds")?.optJSONArray("s") ?: continue
            for (i in 0 until arr.length()) {
                val v = arr.getJSONObject(i).getJSONArray("v")
                val t = v.getLong(0)
                bars[t] = Bar(t, v.getDouble(1), v.getDouble(2), v.getDouble(3), v.getDouble(4), v.optDouble(5, 0.0))
                last = System.currentTimeMillis()
            }
        }
    }

    private fun check() {
        if (bars.size < 200) return
        val all = bars.values.toList()
        status = "Đang theo dõi XAUUSD M5: ${Math.round(all.last().c)} (${all.size} nến)"
        // MUA / BÁN theo nến đang chạy (giống Pine). Chuỗi cùng chiều chỉ báo cột đầu:
        // nến trước đã có tín hiệu cùng chiều (EMA 34 hay 100 đều tính) thì bỏ qua; cách 1 nến trống thì chu kỳ mới.
        val live = all.last()
        val r = Signals.compute(all)
        for (side in listOf("MUA", "BÁN")) {
            val name = r.now.firstOrNull { it.startsWith(side) } ?: continue
            if (r.prev.any { it.startsWith(side) }) continue
            if (!sigSent.add("${live.t}-$side")) continue
            push((if (side == "BÁN") "🔴 " else "🟢 ") + "$name - ${hm(live.t)}")
        }
        if (sigSent.size > 50) sigSent.removeAll { !it.startsWith("${live.t}-") }
        // KL > 2K theo nến đang chạy: nến trước đã > ngưỡng thì cùng chuỗi, bỏ qua; nến trước <= ngưỡng thì chu kỳ mới
        val prevBar = all[all.size - 2]
        if (live.v > KL_MIN && prevBar.v <= KL_MIN && klSent.add(live.t)) push("📊 KL > 2K - ${hm(live.t)}")
        if (klSent.size > 50) klSent.removeAll { it != live.t }
    }

    private fun hm(t: Long): String = SimpleDateFormat("HH:mm", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh") }.format(Date(t * 1000))
}
