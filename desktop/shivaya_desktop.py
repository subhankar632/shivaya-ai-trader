import json
import os
import sys
import math
import queue
import threading
import time
import urllib.request
import urllib.parse
import xml.etree.ElementTree as ET
from datetime import datetime
import tkinter as tk
from tkinter import ttk

import mss
import pytesseract
from PIL import Image

APP_NAME = "SHIVAYA AI TRADER DESKTOP"
REFRESH_SECONDS = 15
YAHOO = "https://query1.finance.yahoo.com/v8/finance/chart/{}?range=1d&interval=1m"
NEWS_URL = "https://news.google.com/rss/search?q={}&hl=en-IN&gl=IN&ceid=IN:en"
HEADERS = {"User-Agent": "Mozilla/5.0 SHIVAYA-AI-TRADER/1.0"}

def fetch_url(url, timeout=12):
    req = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(req, timeout=timeout) as response:
        return response.read()

def get_market(symbol):
    raw = json.loads(fetch_url(YAHOO.format(urllib.parse.quote(symbol, safe=""))))
    result = raw["chart"]["result"][0]
    quote = result["indicators"]["quote"][0]
    raw_close = quote.get("close") or []
    closes = [float(x) for x in raw_close if x is not None]
    def clean_series(name):
        values = quote.get(name) or []
        return [float(x) if x is not None else None for x in values]
    opens, highs, lows = clean_series("open"), clean_series("high"), clean_series("low")
    volumes = clean_series("volume")
    candles = []
    for i in range(min(len(raw_close), len(opens), len(highs), len(lows))):
        if all(v is not None for v in (opens[i], highs[i], lows[i], raw_close[i])):
            candles.append({"open": opens[i], "high": highs[i], "low": lows[i], "close": float(raw_close[i]),
                            "volume": volumes[i] if i < len(volumes) and volumes[i] is not None else 0})
    timestamps = [int(x) for x in (result.get("timestamp") or [])]
    if not closes:
        raise ValueError("No recent candles returned by market-data source")
    meta = result.get("meta", {})
    price = closes[-1]
    prev = float(meta.get("chartPreviousClose") or meta.get("previousClose") or closes[0])
    change = price - prev
    pct = (change / prev * 100) if prev else 0.0
    return {"price": price, "change": change, "pct": pct, "closes": closes, "candles": candles,
            "timestamp": timestamps[-1] if timestamps else int(time.time()),
            "currency": meta.get("currency", "INR")}

def ema(values, period):
    if not values:
        return 0.0
    k = 2.0 / (period + 1)
    out = values[0]
    for value in values[1:]:
        out = value * k + out * (1-k)
    return out

def rsi(values, period=14):
    if len(values) < period + 1:
        return 50.0
    changes = [values[i] - values[i-1] for i in range(1, len(values))]
    gains = sum(max(x, 0) for x in changes[-period:]) / period
    losses = sum(max(-x, 0) for x in changes[-period:]) / period
    if losses == 0:
        return 100.0 if gains else 50.0
    return 100.0 - (100.0 / (1.0 + gains / losses))

def analyse(closes):
    e9, e21 = ema(closes[-80:], 9), ema(closes[-100:], 21)
    r = rsi(closes)
    macd = ema(closes, 12) - ema(closes, 26)
    momentum = ((closes[-1] / closes[-4]) - 1) * 100 if len(closes) >= 4 and closes[-4] else 0
    score = 0
    score += 1 if e9 > e21 else -1
    score += 1 if macd > 0 else -1
    score += 1 if momentum > 0.025 else (-1 if momentum < -0.025 else 0)
    if r >= 70: score -= 1
    if r <= 30: score += 1
    if score >= 2 and 42 <= r <= 70:
        signal, bias = "CALL SETUP WATCH", "BULLISH"
    elif score <= -2 and 30 <= r <= 58:
        signal, bias = "PUT SETUP WATCH", "BEARISH"
    else:
        signal, bias = "WAIT — NO CLEAR SETUP", "NEUTRAL"
    confidence = min(75, 45 + abs(score) * 7)
    return {"ema9": e9, "ema21": e21, "rsi": r, "macd": macd,
            "momentum": momentum, "signal": signal, "bias": bias,
            "confidence": confidence}

def detect_chart_patterns(candles):
    """Conservative OHLC pattern checks; descriptive context, not trade certainty."""
    if len(candles) < 20:
        return ["Not enough OHLC candles for pattern analysis."]
    recent = candles[-60:]
    highs = [c["high"] for c in recent]
    lows = [c["low"] for c in recent]
    closes = [c["close"] for c in recent]
    last = recent[-1]
    patterns = []
    peaks, troughs = [], []
    for i in range(2, len(recent)-2):
        if highs[i] >= max(highs[i-2:i+3]) and (not peaks or i-peaks[-1] >= 3):
            peaks.append(i)
        if lows[i] <= min(lows[i-2:i+3]) and (not troughs or i-troughs[-1] >= 3):
            troughs.append(i)
    span = max(highs)-min(lows) or 1
    tolerance = span * 0.10
    if len(peaks) >= 2 and abs(highs[peaks[-1]]-highs[peaks[-2]]) <= tolerance:
        patterns.append("Possible double-top / resistance retest")
    if len(troughs) >= 2 and abs(lows[troughs[-1]]-lows[troughs[-2]]) <= tolerance:
        patterns.append("Possible double-bottom / support retest")
    if len(peaks) >= 3 and highs[peaks[-1]] < highs[peaks[-2]] < highs[peaks[-3]]:
        patterns.append("Lower highs — descending resistance")
    if len(troughs) >= 3 and lows[troughs[-1]] > lows[troughs[-2]] > lows[troughs[-3]]:
        patterns.append("Higher lows — rising support")
    body = abs(last["close"]-last["open"])
    candle_range = max(last["high"]-last["low"], 1e-9)
    upper = last["high"]-max(last["open"], last["close"])
    lower = min(last["open"], last["close"])-last["low"]
    if body/candle_range < 0.12:
        patterns.append("Doji-like candle — indecision")
    elif lower > body*2 and upper < body:
        patterns.append("Hammer-like candle — possible bullish rejection")
    elif upper > body*2 and lower < body:
        patterns.append("Shooting-star-like candle — possible bearish rejection")
    if closes[-1] > max(highs[-10:-1]):
        patterns.append("Short-term upside breakout attempt")
    elif closes[-1] < min(lows[-10:-1]):
        patterns.append("Short-term downside breakdown attempt")
    patterns.append(f"20-candle range: support ~{min(lows[-20:]):,.2f} | resistance ~{max(highs[-20:]):,.2f}")
    return patterns[:6] or ["No clear classical pattern detected"]


def get_news():
    queries = ["NIFTY 50 Indian stock market", "BANK NIFTY RBI Indian economy"]
    items = []
    for query in queries:
        url = NEWS_URL.format(urllib.parse.quote(query))
        try:
            root = ET.fromstring(fetch_url(url, 10))
            for item in root.findall(".//item")[:8]:
                title = (item.findtext("title") or "").strip()
                pub = (item.findtext("pubDate") or "").strip()
                if title and title not in [x[0] for x in items]:
                    items.append((title, pub))
        except Exception:
            continue
    return items[:12]

class ShivayaApp:
    def __init__(self, root):
        self.root = root
        self.root.title(APP_NAME)
        self.root.geometry("1120x760")
        self.root.minsize(900, 620)
        self.root.configure(bg="#0b1220")
        self.data = {}
        self.analysis = {}
        self.news = []
        self.last_update = None
        self.busy = False
        self.events = queue.Queue()
        self.floating = False
        self.screen_scan_enabled = False
        self.screen_scan_busy = False
        self.last_screen_scan_at = 0
        self.last_screen_text = "Screen scanning is OFF. Turn it on while any broker/trading chart is visible."
        self._configure_ocr()
        self._build()
        if self.screen_scan_enabled and not self.screen_scan_busy and time.time() - self.last_screen_scan_at >= 5:
            self.scan_screen_now()
        self.root.after(1000, self._clock)
        self.root.after(300, self._poll)
        self.refresh()
        self.root.after(300000, self._news_refresh)

    def label(self, parent, text, size=11, color="#dbe5f5", bold=False):
        return tk.Label(parent, text=text, bg=parent.cget("bg"), fg=color,
                        font=("Segoe UI", size, "bold" if bold else "normal"))

    def _build(self):
        top = tk.Frame(self.root, bg="#111c30", padx=18, pady=13)
        top.pack(fill="x")
        self.label(top, "SHIVAYA AI TRADER", 20, "#ffffff", True).pack(side="left")
        self.status = self.label(top, "Connecting to public market data…", 10, "#fbbf24")
        self.status.pack(side="left", padx=20)
        self.clock_label = self.label(top, "", 10, "#9fb1ca")
        self.clock_label.pack(side="right")
        actions = tk.Frame(self.root, bg="#0b1220", padx=18, pady=10)
        actions.pack(fill="x")
        self.refresh_btn = tk.Button(actions, text="REFRESH NOW", command=self.refresh,
                                     bg="#2563eb", fg="white", activebackground="#1d4ed8",
                                     relief="flat", padx=16, pady=8, cursor="hand2")
        self.refresh_btn.pack(side="left")
        tk.Button(actions, text="FLOATING MODE", command=self.toggle_float,
                  bg="#24344e", fg="white", relief="flat", padx=14, pady=8).pack(side="left", padx=8)
        tk.Button(actions, text="SCAN TRADING SCREEN", command=self.scan_screen_now,
                  bg="#0f766e", fg="white", relief="flat", padx=14, pady=8).pack(side="left", padx=8)
        self.scan_toggle_btn = tk.Button(actions, text="AUTO SCREEN SCAN: OFF", command=self.toggle_screen_scan,
                  bg="#334155", fg="white", relief="flat", padx=14, pady=8)
        self.scan_toggle_btn.pack(side="left", padx=4)
        self.age_label = self.label(actions, "Waiting for first update", 10, "#9fb1ca")
        self.age_label.pack(side="right")
        cards = tk.Frame(self.root, bg="#0b1220", padx=14)
        cards.pack(fill="x")
        self.market_cards = {}
        for key, title in (("NIFTY", "NIFTY 50"), ("BANKNIFTY", "BANK NIFTY")):
            card = tk.Frame(cards, bg="#142238", padx=16, pady=13, highlightthickness=1,
                            highlightbackground="#253b5c")
            card.pack(side="left", fill="both", expand=True, padx=5, pady=5)
            self.label(card, title, 10, "#9fb1ca", True).pack(anchor="w")
            price = self.label(card, "—", 25, "#ffffff", True); price.pack(anchor="w", pady=(5,0))
            change = self.label(card, "Waiting for feed", 11, "#9fb1ca"); change.pack(anchor="w")
            signal = self.label(card, "ANALYSING…", 12, "#fbbf24", True); signal.pack(anchor="w", pady=(10,0))
            self.market_cards[key] = (price, change, signal)
        mid = tk.Frame(self.root, bg="#0b1220", padx=18, pady=8)
        mid.pack(fill="both", expand=True)
        left = tk.Frame(mid, bg="#142238", padx=14, pady=12)
        left.pack(side="left", fill="both", expand=True, padx=(0,6))
        self.label(left, "TECHNICAL SNAPSHOT", 12, "#ffffff", True).pack(anchor="w")
        self.metrics = tk.Text(left, height=10, bg="#142238", fg="#dbe5f5", relief="flat",
                               font=("Consolas", 11), wrap="word", padx=5, pady=8)
        self.metrics.pack(fill="x")
        self.label(left, "RECENT PRICE MOVEMENT", 11, "#ffffff", True).pack(anchor="w", pady=(10,5))
        self.chart = tk.Canvas(left, height=190, bg="#0e192b", highlightthickness=0)
        self.chart.pack(fill="both", expand=True)
        right = tk.Frame(mid, bg="#142238", padx=14, pady=12, width=390)
        right.pack(side="right", fill="both", expand=True, padx=(6,0))
        right.pack_propagate(False)
        self.label(right, "MARKET NEWS HEADLINES", 12, "#ffffff", True).pack(anchor="w")
        self.label(right, "BROKER-AGNOSTIC SCREEN ANALYSIS (LOCAL OCR)", 10, "#38bdf8", True).pack(anchor="w", pady=(10,2))
        self.screen_text = tk.Text(right, height=9, bg="#0e192b", fg="#dbe5f5", relief="flat",
                                   font=("Consolas", 9), wrap="word", padx=5, pady=5)
        self.screen_text.pack(fill="x")
        self.screen_text.insert("end", self.last_screen_text)
        self.label(right, "MARKET NEWS HEADLINES", 12, "#ffffff", True).pack(anchor="w", pady=(10,0))
        self.news_text = tk.Text(right, bg="#142238", fg="#dbe5f5", relief="flat",
                                 font=("Segoe UI", 10), wrap="word", padx=4, pady=8)
        self.news_text.pack(fill="both", expand=True)
        footer = tk.Frame(self.root, bg="#111c30", padx=14, pady=10)
        footer.pack(fill="x")
        self.label(footer, "Educational signals only • Public index feed may be delayed • Screen OCR is not full visual AI • Not financial advice",
                   9, "#9fb1ca").pack(anchor="w")

    def refresh(self):
        if self.busy:
            return
        self.busy = True
        self.refresh_btn.configure(state="disabled", text="UPDATING…")
        threading.Thread(target=self._worker, daemon=True).start()

    def _worker(self):
        result = {}
        errors = {}
        for key, symbol in (("NIFTY", "^NSEI"), ("BANKNIFTY", "^NSEBANK")):
            try:
                result[key] = get_market(symbol)
            except Exception as exc:
                errors[key] = str(exc)
        self.events.put(("market", result, errors))
        try:
            self.events.put(("news", get_news(), None))
        except Exception:
            pass

    def _news_refresh(self):
        threading.Thread(target=lambda: self.events.put(("news", get_news(), None)), daemon=True).start()
        self.root.after(300000, self._news_refresh)

    def _poll(self):
        try:
            while True:
                event = self.events.get_nowait()
                if event[0] == "market":
                    _, result, errors = event
                    self.data = result
                    self.analysis = {k: analyse(v["closes"]) for k, v in result.items()}
                    self.last_update = time.time()
                    self.busy = False
                    self.refresh_btn.configure(state="normal", text="REFRESH NOW")
                    self._render_market(errors)
                elif event[0] == "news":
                    self.news = event[1]
                    self._render_news()
                elif event[0] == "screen":
                    self.screen_scan_busy = False
                    self.last_screen_text = event[1]
                    self.screen_text.delete("1.0", "end")
                    self.screen_text.insert("end", self.last_screen_text)
        except queue.Empty:
            pass
        self.root.after(300, self._poll)

    def _render_market(self, errors):
        if self.data:
            self.status.configure(text="PUBLIC FEED CONNECTED", fg="#34d399")
        else:
            self.status.configure(text="MARKET FEED UNAVAILABLE", fg="#fb7185")
        for key, (price_lbl, change_lbl, signal_lbl) in self.market_cards.items():
            if key not in self.data:
                price_lbl.configure(text="—")
                change_lbl.configure(text=errors.get(key, "No data"))
                signal_lbl.configure(text="FEED UNAVAILABLE", fg="#fb7185")
                continue
            d, a = self.data[key], self.analysis[key]
            price_lbl.configure(text=f"{d['price']:,.2f}")
            change_lbl.configure(text=f"{d['change']:+,.2f}  ({d['pct']:+.2f}%)",
                                 fg="#34d399" if d["change"] >= 0 else "#fb7185")
            color = "#34d399" if a["bias"] == "BULLISH" else ("#fb7185" if a["bias"] == "BEARISH" else "#fbbf24")
            signal_lbl.configure(text=a["signal"], fg=color)
        self._render_metrics()
        self._draw_chart()

    def _render_metrics(self):
        self.metrics.delete("1.0", "end")
        for key in ("NIFTY", "BANKNIFTY"):
            if key not in self.analysis: continue
            a = self.analysis[key]
            self.metrics.insert("end", f"{key}: {a['bias']}  |  {a['signal']}\n")
            self.metrics.insert("end", f"  EMA 9: {a['ema9']:.2f}    EMA 21: {a['ema21']:.2f}\n")
            self.metrics.insert("end", f"  RSI 14: {a['rsi']:.1f}    MACD: {a['macd']:.2f}\n")
            self.metrics.insert("end", f"  Momentum: {a['momentum']:+.3f}%  |  Model score: {a['confidence']} (heuristic)\n")
            for pattern in detect_chart_patterns(self.data[key].get("candles", [])):
                self.metrics.insert("end", f"  Chart: {pattern}\n")
            self.metrics.insert("end", "\n")

    def _draw_chart(self):
        c = self.chart
        c.delete("all")
        if "NIFTY" not in self.data:
            c.create_text(15, 20, text="Chart appears when market candles are available",
                          anchor="nw", fill="#9fb1ca")
            return
        values = self.data["NIFTY"]["closes"][-60:]
        w, h = max(c.winfo_width(), 250), max(c.winfo_height(), 150)
        lo, hi = min(values), max(values)
        if hi == lo: hi += 1
        points = []
        for i, value in enumerate(values):
            x = 12 + i * (w - 24) / max(1, len(values)-1)
            y = h - 12 - ((value-lo)/(hi-lo))*(h-24)
            points.extend((x,y))
        for j in range(1,4):
            y = j*h/4
            c.create_line(0,y,w,y,fill="#24344e")
        if len(points) >= 4:
            c.create_line(*points, fill="#38bdf8", width=2, smooth=True)
        c.create_text(12, 10, text=f"NIFTY last {len(values)} one-minute closes", anchor="nw", fill="#9fb1ca")

    def _render_news(self):
        self.news_text.delete("1.0", "end")
        if not self.news:
            self.news_text.insert("end", "No headlines loaded. Check internet connection and refresh later.")
        else:
            for title, pub in self.news:
                self.news_text.insert("end", "• " + title + "\n")
                if pub: self.news_text.insert("end", "  " + pub + "\n")
                self.news_text.insert("end", "\n")

    def _clock(self):
        self.clock_label.configure(text=datetime.now().strftime("%d %b %Y  %I:%M:%S %p"))
        if self.last_update:
            age = int(time.time() - self.last_update)
            self.age_label.configure(text=f"Last successful refresh: {age}s ago • next refresh in {max(0, REFRESH_SECONDS-age%REFRESH_SECONDS)}s")
            if age >= REFRESH_SECONDS and not self.busy:
                self.refresh()
        else:
            self.age_label.configure(text="Waiting for market data…")
        self.root.after(1000, self._clock)

    def _configure_ocr(self):
        # Tesseract and English language data are bundled into the Windows executable.
        base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
        tess_dir = os.path.join(base, "tesseract")
        exe = os.path.join(tess_dir, "tesseract.exe")
        if os.path.exists(exe):
            pytesseract.pytesseract.tesseract_cmd = exe
            os.environ["TESSDATA_PREFIX"] = os.path.join(tess_dir, "tessdata")

    def toggle_screen_scan(self):
        self.screen_scan_enabled = not self.screen_scan_enabled
        if self.screen_scan_enabled:
            self.scan_toggle_btn.configure(text="AUTO SCREEN SCAN: ON", bg="#b45309")
            self.last_screen_text = "Automatic local screen scan enabled. Keep your broker/trading chart visible on your primary monitor."
            self.screen_text.delete("1.0", "end")
            self.screen_text.insert("end", self.last_screen_text)
            self.scan_screen_now()
        else:
            self.scan_toggle_btn.configure(text="AUTO SCREEN SCAN: OFF", bg="#334155")
            self.last_screen_text = "Screen scanning is OFF."
            self.screen_text.delete("1.0", "end")
            self.screen_text.insert("end", self.last_screen_text)

    def scan_screen_now(self):
        if self.screen_scan_busy:
            return
        self.screen_scan_busy = True
        self.last_screen_scan_at = time.time()
        self.screen_text.delete("1.0", "end")
        self.screen_text.insert("end", "Capturing primary monitor and reading visible text locally…")
        threading.Thread(target=self._screen_scan_worker, daemon=True).start()

    def _screen_scan_worker(self):
        try:
            with mss.mss() as sct:
                monitor = sct.monitors[1]  # primary display only
                shot = sct.grab(monitor)
                image = Image.frombytes("RGB", shot.size, shot.rgb)
            text = pytesseract.image_to_string(image, lang="eng", config="--psm 6")
            lines = [line.strip() for line in text.splitlines() if line.strip()]
            if not lines:
                result = "No readable text detected. Make Groww visible, zoom in, and try again."
            else:
                # Highlight likely option-chain / quote rows without inventing values.
                keys = ("call", "put", "ce", "pe", "ltp", "strike", "nifty", "oi", "volume", "change", "angel", "groww", "buy", "sell", "price", "chart", "bank")
                relevant = [line for line in lines if any(k in line.lower() for k in keys)]
                result = "LOCAL OCR — broker-independent screen text (verify values visually):\n"
                result += "\n".join(relevant[:35] if relevant else lines[:35])
                if len(lines) > 35:
                    result += f"\n\n… plus {len(lines)-35} more detected lines."
            self.events.put(("screen", result, None))
        except Exception as exc:
            self.events.put(("screen", "Screen scan failed: " + str(exc) +
                             "\nCheck that OCR components are bundled and try again.", None))

    def toggle_float(self):
        self.floating = not self.floating
        self.root.attributes("-topmost", self.floating)
        if self.floating:
            self.root.geometry("760x500+80+80")
            self.status.configure(text="FLOATING MODE • ALWAYS ON TOP", fg="#38bdf8")
        else:
            self.root.geometry("1120x760")
            self.status.configure(text="Dashboard mode", fg="#9fb1ca")

def main():
    root = tk.Tk()
    ShivayaApp(root)
    root.mainloop()

if __name__ == "__main__":
    main()
