package com.shivaya.aitrader

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.Color
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val bg = Color.rgb(7, 19, 15)
    private val card = Color.rgb(17, 37, 29)
    private val green = Color.rgb(32, 201, 151)
    private val white = Color.WHITE
    private val muted = Color.rgb(171, 190, 180)
    private lateinit var niftyText: TextView
    private lateinit var bankText: TextView
    private lateinit var feedText: TextView
    private lateinit var signalText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        refreshMarket()
    }

    override fun onResume() {
        super.onResume()
        if (::feedText.isInitialized) updatePermissions()
    }

    private fun render() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(bg)
        }
        root.addView(text("SHIVAYA", 30f, green, true))
        root.addView(text("AI TRADER  •  OPTIONS MARKET ASSISTANT", 12f, muted, true).apply {
            setPadding(0, dp(3), 0, dp(18))
        })
        val marketCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            setBackgroundColor(card)
        }
        marketCard.addView(text("PUBLIC MARKET DATA  •  MAY BE DELAYED", 11f, green, true))
        niftyText = text("NIFTY 50  •  Loading quote…", 16f, white, true)
        bankText = text("BANK NIFTY  •  Loading quote…", 16f, white, true)
        marketCard.addView(niftyText)
        marketCard.addView(bankText.apply { setPadding(0, dp(10), 0, 0) })
        feedText = text("Connecting to free quote provider…", 11f, muted, false).apply { setPadding(0, dp(10), 0, 0) }
        marketCard.addView(feedText)
        root.addView(marketCard)

        val signalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            setBackgroundColor(card)
        }
        signalCard.addView(text("TECHNICAL TREND (NOT AN OPTION ENTRY)", 11f, green, true))
        signalText = text("WAIT — analysing recent candles", 17f, white, true).apply { setPadding(0, dp(7), 0, dp(4)) }
        signalCard.addView(signalText)
        signalCard.addView(text("EMA 9/21 + RSI 14. No option-chain data or order execution is connected.", 11f, muted, false))
        root.addView(signalCard.apply { (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(12) })

        root.addView(text("ASSISTANT PERMISSIONS", 14f, white, true).apply { setPadding(0, dp(10), 0, dp(5)) })
        root.addView(text("Enable overlay permission, then start SHIVAYA. The compact panel will appear immediately and can be dragged.", 12f, muted, false))
        root.addView(button(if (hasOverlayPermission()) "OVERLAY PERMISSION: ENABLED" else "ENABLE FLOATING WINDOW") {
            if (!hasOverlayPermission()) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, buttonParams())
        root.addView(button(if (hasUsageAccess()) "USAGE ACCESS: ENABLED" else "ENABLE USAGE ACCESS (OPTIONAL)") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }, buttonParams())
        root.addView(button("START FLOATING SHIVAYA") { startAssistant() }.apply {
            setTextColor(Color.BLACK); setBackgroundColor(green)
        }, buttonParams())
        root.addView(button("STOP FLOATING ASSISTANT") {
            stopService(Intent(this, FloatingAssistantService::class.java))
        }, buttonParams())
        root.addView(button("REFRESH MARKET DATA") { refreshMarket() }, buttonParams())
        root.addView(text("Free public quotes may be delayed or unavailable. Analysis only — no buy/sell guarantee and no automatic orders.", 10f, muted, false).apply {
            setPadding(0, dp(16), 0, 0)
        })
        setContentView(root)
        updatePermissions()
    }

    private fun updatePermissions() {
        if (!::feedText.isInitialized) return
        feedText.text = "Internet: available to app  •  Overlay: ${if (hasOverlayPermission()) "ON" else "OFF"}"
    }

    private fun startAssistant() {
        if (!hasOverlayPermission()) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val intent = Intent(this, FloatingAssistantService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        } catch (e: Exception) {
            feedText.text = "Could not start assistant: ${e.message ?: "check permissions"}"
        }
    }

    private fun refreshMarket() {
        if (!::feedText.isInitialized) return
        feedText.text = "Connecting to free public quote provider…"
        Thread {
            try {
                val nifty = MarketData.fetch("^NSEI")
                val bank = MarketData.fetch("^NSEBANK")
                runOnUiThread {
                    niftyText.text = "NIFTY 50  ${fmt(nifty.price)}  (${fmt(nifty.changePercent)}%)"
                    bankText.text = "BANK NIFTY  ${fmt(bank.price)}  (${fmt(bank.changePercent)}%)"
                    signalText.text = "${nifty.bias}  •  ${bank.bias}"
                    feedText.text = "Quotes received at ${nifty.updated} IST device time. Public feed; delay/provider limits may apply."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    feedText.text = "Quote feed unavailable: ${e.message ?: "network/provider error"}. Check internet and retry."
                    signalText.text = "WAIT — no fresh data, no trade call"
                }
            }
        }.start()
    }

    private fun fmt(v: Double) = String.format(java.util.Locale.US, "%,.2f", v)
    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(7), 0, dp(5))
    }
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; setTextColor(white)
        setOnClickListener { action() }
    }
    private fun buttonParams() = LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(7) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun hasOverlayPermission() = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)
    private fun hasUsageAccess(): Boolean {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
}
