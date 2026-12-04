package com.shivaya.aitrader

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

class FloatingAssistantService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var panel: LinearLayout? = null
    private var content: LinearLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isVisible = false
    private var isExpanded = true
    private var dismissed = false
    private var niftyLabel: TextView? = null
    private var bankLabel: TextView? = null
    private var signalLabel: TextView? = null
    private var feedLabel: TextView? = null
    private val prefs by lazy { getSharedPreferences("floating_panel", Context.MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = Notification.Builder(this, "shivaya_assistant")
            .setContentTitle("SHIVAYA AI TRADER")
            .setContentText("Floating market panel is running")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(77, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(77, notification)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showPanel()
        refreshQuotes()
    }

    private fun showPanel() {
        if (isVisible || dismissed || !android.provider.Settings.canDrawOverlays(this)) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(8))
            setBackgroundColor(Color.rgb(10, 31, 24))
            elevation = dp(10).toFloat()
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = label("SHIVAYA  ⋮", 13f, Color.rgb(75, 235, 170), true).apply {
            setPadding(dp(2), dp(4), dp(8), dp(4))
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(32), 1f))
        header.addView(actionButton("−") { setExpanded(!isExpanded) })
        header.addView(actionButton("×") { dismissed = true; hidePanel() })
        root.addView(header)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), 0)
            niftyLabel = label("NIFTY 50  •  Loading…", 11f, Color.WHITE, true)
            bankLabel = label("BANK NIFTY  •  Loading…", 11f, Color.WHITE, true)
            signalLabel = label("SIGNAL  ·  WAIT", 15f, Color.WHITE, true)
            feedLabel = label("Connecting to public quote feed…", 9f, Color.LTGRAY, false)
            addView(niftyLabel); addView(bankLabel); addView(signalLabel); addView(feedLabel)
        }
        root.addView(content)
        title.setOnTouchListener(DragTouchListener())
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val screenWidth = resources.displayMetrics.widthPixels
        val width = dp(255)
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", (screenWidth - width - dp(10)).coerceAtLeast(0)).coerceAtLeast(0)
            y = prefs.getInt("y", dp(115)).coerceAtLeast(0)
        }
        layoutParams = params
        try {
            windowManager?.addView(root, params)
            panel = root
            isVisible = true
            setExpanded(isExpanded)
        } catch (e: Exception) {
            feedLabel?.text = "Overlay error: ${e.message ?: "permission denied"}"
            isVisible = false
        }
    }

    private fun refreshQuotes() {
        Thread {
            try {
                val nifty = MarketData.fetch("^NSEI")
                val bank = MarketData.fetch("^NSEBANK")
                handler.post {
                    niftyLabel?.text = "NIFTY 50  ${fmt(nifty.price)}  ${fmt(nifty.changePercent)}%"
                    bankLabel?.text = "BANK NIFTY  ${fmt(bank.price)}  ${fmt(bank.changePercent)}%"
                    signalLabel?.text = "BIAS  ${nifty.bias.replace(" BIAS", "")} / ${bank.bias.replace(" BIAS", "")}"
                    feedLabel?.text = "Public quotes • ${nifty.updated} • may be delayed"
                }
            } catch (e: Exception) {
                handler.post {
                    signalLabel?.text = "SIGNAL  ·  WAIT"
                    feedLabel?.text = "Feed unavailable • check internet"
                }
            }
        }.start()
        handler.postDelayed({ if (isVisible) refreshQuotes() }, 60_000)
    }

    private fun fmt(v: Double) = String.format(java.util.Locale.US, "%,.1f", v)

    private inner class DragTouchListener : View.OnTouchListener {
        private var sx = 0; private var sy = 0; private var tx = 0f; private var ty = 0f
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val params = layoutParams ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { sx = params.x; sy = params.y; tx = event.rawX; ty = event.rawY; return true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (sx + event.rawX - tx).toInt().coerceAtLeast(0)
                    params.y = (sy + event.rawY - ty).toInt().coerceAtLeast(0)
                    try { panel?.let { windowManager?.updateViewLayout(it, params) } } catch (_: Exception) { }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    return true
                }
            }
            return false
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        content?.visibility = if (expanded) View.VISIBLE else View.GONE
        panel?.let { root ->
            val header = root.getChildAt(0) as? LinearLayout ?: return@let
            (header.getChildAt(1) as? TextView)?.text = if (expanded) "−" else "+"
            try { layoutParams?.let { windowManager?.updateViewLayout(root, it) } } catch (_: Exception) { }
        }
    }
    private fun actionButton(value: String, action: () -> Unit) = TextView(this).apply {
        text = value; textSize = 17f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(28, 66, 50)); setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { leftMargin = dp(5) }
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(3))
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun hidePanel() {
        if (!isVisible) return
        try { panel?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        panel = null; content = null; layoutParams = null; isVisible = false
    }
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("shivaya_assistant", "SHIVAYA Assistant", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); hidePanel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
