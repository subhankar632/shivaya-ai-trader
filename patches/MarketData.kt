package com.shivaya.aitrader

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

data class MarketQuote(
    val symbol: String,
    val price: Double,
    val changePercent: Double,
    val bias: String,
    val detail: String,
    val updated: String
)

object MarketData {
    fun fetch(symbol: String): MarketQuote {
        val encoded = URLEncoder.encode(symbol, "UTF-8")
        val url = URL("https://query1.finance.yahoo.com/v8/finance/chart/$encoded?range=1d&interval=1m")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 7000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0 SHIVAYA-AI-TRADER/1.0")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Quote provider returned HTTP $code")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val result = root.getJSONObject("chart").getJSONArray("result").getJSONObject(0)
            val meta = result.getJSONObject("meta")
            val price = meta.optDouble("regularMarketPrice", Double.NaN)
            if (price.isNaN() || price <= 0.0) throw IllegalStateException("No current quote returned")
            val previous = meta.optDouble("chartPreviousClose",
                meta.optDouble("previousClose", price))
            val change = if (previous > 0) ((price - previous) / previous) * 100.0 else 0.0
            val closes = result.getJSONObject("indicators").getJSONArray("quote")
                .getJSONObject(0).getJSONArray("close")
            val values = mutableListOf<Double>()
            for (i in 0 until closes.length()) {
                if (!closes.isNull(i)) {
                    val v = closes.optDouble(i, Double.NaN)
                    if (!v.isNaN() && v > 0) values.add(v)
                }
            }
            val ema9 = ema(values, 9)
            val ema21 = ema(values, 21)
            val rsi = rsi(values, 14)
            val bias = when {
                values.size >= 22 && price > ema9 && ema9 > ema21 && rsi in 50.0..70.0 -> "BULLISH BIAS"
                values.size >= 22 && price < ema9 && ema9 < ema21 && rsi in 30.0..50.0 -> "BEARISH BIAS"
                else -> "NEUTRAL / WAIT"
            }
            val detail = "EMA9 ${fmt(ema9)}  •  EMA21 ${fmt(ema21)}  •  RSI ${fmt(rsi)}"
            val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                .format(java.util.Date())
            return MarketQuote(symbol, price, change, bias, detail, stamp)
        } finally {
            connection.disconnect()
        }
    }

    private fun ema(values: List<Double>, period: Int): Double {
        if (values.isEmpty()) return 0.0
        val alpha = 2.0 / (period + 1.0)
        var value = values.take(period).average()
        for (i in period until values.size) value = values[i] * alpha + value * (1.0 - alpha)
        return value
    }

    private fun rsi(values: List<Double>, period: Int): Double {
        if (values.size <= period) return 50.0
        var gains = 0.0
        var losses = 0.0
        for (i in 1..period) {
            val delta = values[i] - values[i - 1]
            if (delta >= 0) gains += delta else losses -= delta
        }
        var avgGain = gains / period
        var avgLoss = losses / period
        for (i in period + 1 until values.size) {
            val delta = values[i] - values[i - 1]
            avgGain = (avgGain * (period - 1) + if (delta > 0) delta else 0.0) / period
            avgLoss = (avgLoss * (period - 1) + if (delta < 0) -delta else 0.0) / period
        }
        return if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
    }

    private fun fmt(value: Double) = String.format(java.util.Locale.US, "%.1f", value)
}
