#!/usr/bin/env python3
"""Lädt 10 Jahre Tageskurse (Xetra, EUR) der Start-ETFs für den Rückblick-Test.

Nur fürs Entwickeln am PC. Gesendet werden ausschließlich Börsenkürzel.
Ausschüttungen werden über adjclose eingerechnet (OHLC proportional angepasst).
Ausgabe: data/<ISIN>.csv mit date,open,high,low,close
"""
import csv, json, sys, time, urllib.request
from datetime import datetime, timezone
from pathlib import Path

UNIVERSE = {  # ISIN: (Xetra-Kürzel, Name)
    "IE00B4L5Y983": ("EUNL.DE", "iShares Core MSCI World"),
    "IE00B5BMR087": ("SXR8.DE", "iShares Core S&P 500"),
    "IE00B53SZB19": ("SXRV.DE", "iShares Nasdaq 100"),
    "DE0002635307": ("EXSA.DE", "iShares STOXX Europe 600"),
    "DE0005933931": ("EXS1.DE", "iShares Core DAX"),
    "IE00BKM4GZ66": ("IS3N.DE", "iShares Core MSCI EM IMI"),
    "DE000A0S9GB0": ("4GLD.DE", "Xetra-Gold"),
    "IE00BF4RFH31": ("IUSN.DE", "iShares MSCI World Small Cap"),
}

out = Path(__file__).resolve().parent.parent / "data"
out.mkdir(exist_ok=True)
for isin, (ticker, name) in UNIVERSE.items():
    url = f"https://query1.finance.yahoo.com/v8/finance/chart/{ticker}?range=10y&interval=1d&events=div"
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=30) as r:
        res = json.load(r)["chart"]["result"][0]
    q = res["indicators"]["quote"][0]
    adj = res["indicators"].get("adjclose", [{}])[0].get("adjclose") or q["close"]
    rows = 0
    with open(out / f"{isin}.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["date", "open", "high", "low", "close"])
        for i, ts in enumerate(res["timestamp"]):
            o, h, l, c, a = q["open"][i], q["high"][i], q["low"][i], q["close"][i], adj[i]
            if None in (o, h, l, c, a) or c <= 0 or min(o, h, l) <= 0:
                continue  # Feiertage/Lücken
            k = a / c
            day = datetime.fromtimestamp(ts, timezone.utc).date().isoformat()
            w.writerow([day] + [f"{v * k:.4f}" for v in (o, h, l, c)])
            rows += 1
    print(f"{isin} {ticker:8} {name:32} {rows:5} Tage, letzter Schluss {q['close'][-1]:.2f} €")
    time.sleep(0.5)
