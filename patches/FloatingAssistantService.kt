package com.shivaya.aitrader

import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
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
    private var growwInForeground = false
    private var userDismissed = false
    private val growwPackage = "com.nextbillion.groww"
    private val prefs by lazy { getSharedPreferences("floating_panel", Context.MODE_PRIVATE) }

    private val watcher = object : Runnable {
        override fun run() {
            try {
                val usage = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val now = System.currentTimeMillis()
                val events = usage.queryEvents(now - 15_000, now)
                val event = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    if (event.packageName == growwPackage &&
                        (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                         (Build.VERSION.SDK_INT >= 29 && event.eventType == UsageEvents.Event.ACTIVITY_RESUMED))) {
                        growwInForeground = true
                    } else if (event.packageName == growwPackage &&
                        (event.eventType == UsageEvents.Event.MOVE_TO_BACKGROUND ||
                         (Build.VERSION.SDK_INT >= 29 && event.eventType == UsageEvents.Event.ACTIVITY_PAUSED))) {
                        growwInForeground = false
                        userDismissed = false
                    }
                }
                if (growwInForeground && !userDismissed) showPanel() else if (!growwInForeground) hidePanel()
            } catch (_: Exception) { hidePanel() }
            handler.postDelayed(this, 1200)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = Notification.Builder(this, "shivaya_assistant")
            .setContentTitle("SHIVAYA AI TRADER")
            .setContentText("Compact floating assistant is ready")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(77, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(77, notification)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        handler.post(watcher)
    }

    private fun showPanel() {
        if (isVisible || !android.provider.Settings.canDrawOverlays(this)) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.rgb(10, 31, 24))
            elevation = dp(10).toFloat()
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = label("SHIVAYA", 13f, Color.rgb(75, 235, 170), true).apply {
            setPadding(dp(2), dp(5), dp(8), dp(5))
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(34), 1f))
        header.addView(actionButton("−") { setExpanded(!isExpanded) })
        header.addView(actionButton("×") {
            userDismissed = true
            hidePanel()
        })
        root.addView(header)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(5), dp(2), dp(2))
            addView(label("NIFTY 50  •  BANK NIFTY", 12f, Color.WHITE, true))
            addView(label("SIGNAL  ·  WAIT", 17f, Color.WHITE, true).apply {
                setPadding(0, dp(5), 0, dp(3))
            })
            addView(label("Market feed not connected yet. No live trade call.", 10f, Color.LTGRAY, false))
            addView(label("Open SHIVAYA to configure data", 9f, Color.rgb(160, 190, 176), false).apply {
                setPadding(0, dp(5), 0, 0)
            })
        }
        root.addView(content)

        // Drag only from the SHIVAYA title area; the buttons remain independently clickable.
        title.setOnTouchListener(DragTouchListener())
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val savedX = prefs.getInt("x", -1)
        val savedY = prefs.getInt("y", dp(110))
        val width = dp(260)
        val screenWidth = resources.displayMetrics.widthPixels
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (savedX >= 0) savedX.coerceAtMost((screenWidth - dp(70)).coerceAtLeast(0)) else (screenWidth - width - dp(12)).coerceAtLeast(0)
            y = savedY.coerceAtLeast(0)
        }
        layoutParams = params
        try {
            windowManager?.addView(root, params)
            panel = root
            isVisible = true
            setExpanded(isExpanded)
        } catch (_: Exception) { isVisible = false }
    }

    private inner class DragTouchListener : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val params = layoutParams ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (startX + event.rawX - touchX).toInt().coerceAtLeast(0)
                    params.y = (startY + event.rawY - touchY).toInt().coerceAtLeast(0)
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
            val minimize = header.getChildAt(1) as? TextView
            minimize?.text = if (expanded) "−" else "+"
            try { windowManager?.updateViewLayout(root, layoutParams) } catch (_: Exception) { }
        }
    }

    private fun actionButton(value: String, action: () -> Unit) = TextView(this).apply {
        text = value
        textSize = 17f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(28, 66, 50))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { leftMargin = dp(5) }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(3))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun hidePanel() {
        if (!isVisible) return
        try { panel?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        panel = null
        content = null
        layoutParams = null
        isVisible = false
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("shivaya_assistant", "SHIVAYA Assistant", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onDestroy() { handler.removeCallbacks(watcher); hidePanel(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}
