package com.shivaya.aitrader

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.HttpURLConnection
import java.net.URL

data class MarketNews(val title: String, val published: String, val sentiment: String)

object NewsData {
    fun fetch(): List<MarketNews> {
        val address = "https://news.google.com/rss/search?q=NIFTY+OR+BANK+NIFTY+OR+Indian+stock+market&hl=en-IN&gl=IN&ceid=IN:en"
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0 SHIVAYA-AI-TRADER/1.0")
        }
        try {
            if (connection.responseCode !in 200..299) throw IllegalStateException("News feed HTTP ${connection.responseCode}")
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(connection.inputStream, "UTF-8")
            val items = mutableListOf<MarketNews>()
            var event = parser.eventType
            var inItem = false
            var title = ""
            var published = ""
            while (event != XmlPullParser.END_DOCUMENT && items.size < 12) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "item" -> { inItem = true; title = ""; published = "" }
                        "title" -> if (inItem) title = parser.nextText().trim()
                        "pubDate" -> if (inItem) published = parser.nextText().trim()
                    }
                } else if (event == XmlPullParser.END_TAG && parser.name == "item" && inItem) {
                    if (title.isNotBlank()) items.add(MarketNews(title, published, classify(title)))
                    inItem = false
                }
                event = parser.next()
            }
            return items
        } finally {
            connection.disconnect()
        }
    }

    private fun classify(title: String): String {
        val value = title.lowercase()
        val positive = listOf("surge", "rally", "gain", "gains", "rise", "rises", "higher", "bull", "record high", "buy", "upgrade", "profit", "inflow", "growth")
        val negative = listOf("fall", "falls", "crash", "drop", "drops", "lower", "bear", "selloff", "sell-off", "loss", "losses", "outflow", "weak", "cut", "downgrade")
        val p = positive.count { value.contains(it) }
        val n = negative.count { value.contains(it) }
        return when { p > n -> "POSITIVE KEYWORDS"; n > p -> "NEGATIVE KEYWORDS"; else -> "NEUTRAL / MIXED" }
    }
}
