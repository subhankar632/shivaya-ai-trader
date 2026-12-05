package com.shivaya.aitrader

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private val bg = Color.rgb(7, 19, 15)
    private val card = Color.rgb(17, 37, 29)
    private val green = Color.rgb(32, 201, 151)
    private val white = Color.WHITE
    private val muted = Color.rgb(171, 190, 180)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var niftyText: TextView
    private lateinit var bankText: TextView
    private lateinit var feedText: TextView
    private lateinit var signalText: TextView
    private lateinit var newsStatus: TextView
    private lateinit var newsList: LinearLayout
    private lateinit var niftyChart: PriceChartView
    private lateinit var bankChart: PriceChartView
    private var fetching = false
    private var newsFetching = false
    private var lastUpdatedAt = 0L
    private var lastAttemptAt = 0L
    private var lastNewsAt = 0L
    private var lastStatus = "Waiting for first quote"
    private val poll = object : Runnable {
        override fun run() {
            if (!isFinishing) {
                refreshMarket()
                if (lastNewsAt == 0L || System.currentTimeMillis() - lastNewsAt >= 300000) refreshNews()
                updateAge()
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        refreshMarket()
        refreshNews()
    }

    override fun onResume() {
        super.onResume()
        if (::feedText.isInitialized) updatePermissions()
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(24))
            setBackgroundColor(bg)
        }
        root.addView(text("SHIVAYA", 30f, green, true))
        root.addView(text("AI TRADER  •  OPTIONS MARKET ASSISTANT", 12f, muted, true).apply { setPadding(0, dp(3), 0, dp(16)) })

        val marketCard = cardLayout()
        marketCard.addView(text("LIVE PUBLIC MARKET DATA  •  1-MINUTE CANDLES", 11f, green, true))
        niftyText = text("NIFTY 50  •  Loading quote…", 16f, white, true)
        bankText = text("BANK NIFTY  •  Loading quote…", 16f, white, true)
        marketCard.addView(niftyText)
        marketCard.addView(bankText.apply { setPadding(0, dp(9), 0, 0) })
        feedText = text("Connecting to free quote provider…", 11f, muted, false).apply { setPadding(0, dp(9), 0, 0) }
        marketCard.addView(feedText)
        root.addView(marketCard)

        val signalCard = cardLayout()
        signalCard.addView(text("TECHNICAL SIGNAL FILTER • NOT A BUY ORDER", 11f, green, true))
        signalText = text("WAIT — awaiting candle confirmation", 17f, white, true).apply { setPadding(0, dp(7), 0, dp(4)) }
        signalCard.addView(signalText)
        signalCard.addView(text("EMA 9/21 + RSI 14 + MACD + short momentum. News sentiment is a separate context signal; confirm the option chain before any trade.", 11f, muted, false))
        root.addView(signalCard)

        val chartCard = cardLayout()
        chartCard.addView(text("PRICE CHARTS • RECENT 1-MINUTE CLOSES", 12f, green, true))
        chartCard.addView(text("NIFTY 50", 13f, white, true))
        niftyChart = PriceChartView()
        chartCard.addView(niftyChart, LinearLayout.LayoutParams(-1, dp(150)))
        chartCard.addView(text("BANK NIFTY", 13f, white, true).apply { setPadding(0, dp(10), 0, dp(2)) })
        bankChart = PriceChartView()
        chartCard.addView(bankChart, LinearLayout.LayoutParams(-1, dp(150)))
        chartCard.addView(text("Charts show recent index closes, not option-premium candles.", 10f, muted, false))
        root.addView(chartCard)

        val newsCard = cardLayout()
        val newsHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        newsHeader.addView(text("MARKET NEWS • KEYWORD SENTIMENT", 12f, green, true), LinearLayout.LayoutParams(0, -2, 1f))
        newsHeader.addView(button("REFRESH") { refreshNews() })
        newsCard.addView(newsHeader)
        newsStatus = text("Loading India market headlines…", 10f, muted, false)
        newsCard.addView(newsStatus)
        newsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        newsCard.addView(newsList)
        newsCard.addView(text("Sentiment uses headline keywords only. It is not AI fact-checking and may misread context.", 10f, muted, false).apply { setPadding(0, dp(8), 0, 0) })
        root.addView(newsCard)

        root.addView(text("ASSISTANT PERMISSIONS", 14f, white, true).apply { setPadding(0, dp(12), 0, dp(5)) })
        root.addView(text("Enable overlay permission, then start SHIVAYA. The compact panel appears immediately and can be dragged.", 12f, muted, false))
        root.addView(button(if (hasOverlayPermission()) "OVERLAY PERMISSION: ENABLED" else "ENABLE FLOATING WINDOW") {
            if (!hasOverlayPermission()) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, buttonParams())
        root.addView(button(if (hasUsageAccess()) "USAGE ACCESS: ENABLED" else "ENABLE USAGE ACCESS (OPTIONAL)") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }, buttonParams())
        root.addView(button("START FLOATING SHIVAYA") { startAssistant() }.apply { setTextColor(Color.BLACK); setBackgroundColor(green) }, buttonParams())
        root.addView(button("STOP FLOATING ASSISTANT") { stopService(Intent(this, FloatingAssistantService::class.java)) }, buttonParams())
        root.addView(button("REFRESH MARKET NOW") { refreshMarket() }, buttonParams())
        root.addView(text("Public data may be delayed or rate-limited. Quotes are checked about every 15 seconds; the age counter updates each second. News refreshes about every 5 minutes. No high-accuracy guarantee.", 10f, muted, false).apply { setPadding(0, dp(16), 0, 0) })

        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        setContentView(scroll)
        updatePermissions()
    }

    private fun refreshMarket() {
        if (!::feedText.isInitialized || fetching) return
        val now = System.currentTimeMillis()
        if (lastAttemptAt > 0 && now - lastAttemptAt < 15000) {
            lastStatus = "Next public quote check in ${((15000 - (now-lastAttemptAt))/1000).coerceAtLeast(0)}s"
            return
        }
        fetching = true
        lastAttemptAt = now
        feedText.text = "Refreshing public quotes…"
        Thread {
            try {
                val nifty = MarketData.fetch("^NSEI")
                val bank = MarketData.fetch("^NSEBANK")
                runOnUiThread {
                    niftyText.text = "NIFTY 50  ${fmt(nifty.price)}  (${fmt(nifty.changePercent)}%)"
                    bankText.text = "BANK NIFTY  ${fmt(bank.price)}  (${fmt(bank.changePercent)}%)"
                    signalText.text = "NIFTY: ${nifty.bias}  •  BANK: ${bank.bias}"
                    niftyChart.setValues(nifty.history)
                    bankChart.setValues(bank.history)
                    lastUpdatedAt = System.currentTimeMillis()
                    lastStatus = "Last quote received ${nifty.updated} • public feed may be delayed"
                    fetching = false
                    updateAge()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    lastStatus = "Quote unavailable: ${e.message ?: "provider/network error"}"
                    signalText.text = "WAIT — no fresh market data"
                    fetching = false
                    updateAge()
                }
            }
        }.start()
    }

    private fun refreshNews() {
        if (!::newsList.isInitialized || newsFetching) return
        newsFetching = true
        newsStatus.text = "Fetching public India market headlines…"
        Thread {
            try {
                val headlines = NewsData.fetch()
                runOnUiThread {
                    newsList.removeAllViews()
                    if (headlines.isEmpty()) {
                        newsStatus.text = "No headlines returned. Try again later."
                    } else {
                        val positive = headlines.count { it.sentiment.startsWith("POSITIVE") }
                        val negative = headlines.count { it.sentiment.startsWith("NEGATIVE") }
                        val overall = when { positive > negative -> "HEADLINES LEAN POSITIVE"; negative > positive -> "HEADLINES LEAN NEGATIVE"; else -> "HEADLINES MIXED / NEUTRAL" }
                        newsStatus.text = "$overall  •  +$positive / -$negative of ${headlines.size} headlines  •  updated ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())}"
                        headlines.forEach { item ->
                            val line = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
                            line.addView(text(item.title, 12f, white, true))
                            line.addView(text("${item.sentiment}  •  ${item.published}", 10f, muted, false))
                            newsList.addView(line)
                            val divider = View(this).apply { setBackgroundColor(Color.rgb(44, 69, 57)) }
                            newsList.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
                        }
                        lastNewsAt = System.currentTimeMillis()
                    }
                    newsFetching = false
                }
            } catch (e: Exception) {
                runOnUiThread {
                    newsStatus.text = "News unavailable: ${e.message ?: "check internet"}"
                    newsFetching = false
                }
            }
        }.start()
    }

    private fun updateAge() {
        if (!::feedText.isInitialized) return
        val age = if (lastUpdatedAt == 0L) "not received yet" else "${((System.currentTimeMillis()-lastUpdatedAt)/1000)}s since last quote"
        feedText.text = "$lastStatus  •  $age"
    }
    private fun updatePermissions() { if (::feedText.isInitialized && lastUpdatedAt == 0L) feedText.text = "Internet ready • Overlay: ${if (hasOverlayPermission()) "ON" else "OFF"} • waiting for quote" }
    private fun startAssistant() {
        if (!hasOverlayPermission()) { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))); return }
        try {
            val intent = Intent(this, FloatingAssistantService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        } catch (e: Exception) { feedText.text = "Could not start assistant: ${e.message ?: "check permissions"}" }
    }

    private inner class PriceChartView : View(this@MainActivity) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = green; strokeWidth = dp(2).toFloat(); style = Paint.Style.STROKE }
        private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(52, 75, 63); strokeWidth = dp(1).toFloat() }
        private val caption = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted; textSize = dp(10).toFloat() }
        private var values: List<Double> = emptyList()
        fun setValues(next: List<Double>) { values = next; invalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val left = dp(8).toFloat(); val right = width - dp(8).toFloat()
            val top = dp(18).toFloat(); val bottom = height - dp(20).toFloat()
            for (i in 0..3) {
                val y = top + (bottom-top)*i/3f
                canvas.drawLine(left, y, right, y, grid)
            }
            if (values.size < 2) {
                canvas.drawText("Waiting for price history…", left, height/2f, caption)
                return
            }
            val low = values.minOrNull() ?: 0.0
            val high = values.maxOrNull() ?: 1.0
            val range = (high-low).takeIf { it > 0.0 } ?: 1.0
            val path = android.graphics.Path()
            values.forEachIndexed { index, value ->
                val x = left + (right-left)*index/(values.size-1).toFloat()
                val y = bottom - ((value-low)/range).toFloat()*(bottom-top)
                if (index == 0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            canvas.drawPath(path,line)
            canvas.drawText("H ${String.format(java.util.Locale.US,"%.1f",high)}", left, dp(12).toFloat(), caption)
            canvas.drawText("L ${String.format(java.util.Locale.US,"%.1f",low)}", right-dp(75), height-dp(4).toFloat(), caption)
        }
    }

    private fun cardLayout() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(13), dp(14), dp(13)); setBackgroundColor(card); val params=LinearLayout.LayoutParams(-1,-2); params.bottomMargin=dp(12); layoutParams=params }
    private fun fmt(v: Double) = String.format(java.util.Locale.US, "%,.2f", v)
    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply { text=value; textSize=size; setTextColor(color); if(bold) setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(0,dp(6),0,dp(4)) }
    private fun button(label: String, action: () -> Unit) = Button(this).apply { text=label; isAllCaps=false; textSize=12f; setTextColor(white); setOnClickListener { action() } }
    private fun buttonParams() = LinearLayout.LayoutParams(-1, dp(49)).apply { topMargin=dp(6) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun hasOverlayPermission() = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}
