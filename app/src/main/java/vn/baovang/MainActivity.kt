package vn.baovang

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 60, 40, 40) }
        val tv = TextView(this).apply { textSize = 16f }
        fun nut(t: String, f: () -> Unit) = box.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        nut("BẬT BÁO TÍN HIỆU") { startForegroundService(Intent(this, SignalService::class.java)) }
        nut("TẮT") { stopService(Intent(this, SignalService::class.java)) }
        nut("TẮT TỐI ƯU PIN") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        box.addView(tv)
        setContentView(ScrollView(this).apply { addView(box) })
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        h.post(object : Runnable {
            override fun run() {
                tv.text = SignalService.status + "\n\n" + SignalService.log.joinToString("\n")
                h.postDelayed(this, 2000)
            }
        })
    }
    override fun onDestroy() { h.removeCallbacksAndMessages(null); super.onDestroy() }
}
