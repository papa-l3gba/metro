#!/usr/bin/env python3
"""
Builds the boxing schedule the sports page's "fights" pivot reads (fights.json on the
fights-data branch).

ESPN has no boxing data feed, so boxing comes from TheSportsDB's Boxing league (id 4445),
one day at a time (the free key answers only one event for "next"/"past" calls, but a day
call lists that day's fights). The free key allows about 30 calls a minute, so this runs in
CI every few hours instead of on the phone. UFC comes straight from ESPN in the app.
"""
import json
import sys
import time
import urllib.error
import urllib.request
from datetime import date, datetime, timedelta, timezone

LEAGUE = "4445"
DAYS_BACK = 30
DAYS_AHEAD = 90
GAP = 2.1
UA = ("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/131.0 Mobile Safari/537.36")
API = "https://www.thesportsdb.com/api/v1/json/123/eventsday.php?d={day}&l=" + LEAGUE


def get(url, tries=3):
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=25) as r:
                return json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code == 429 and attempt < tries - 1:
                time.sleep(20 * (attempt + 1))
                continue
            return None
        except Exception:
            time.sleep(3)
    return None


def clean(s):
    s = (s or "").strip()
    return "" if s.lower() in ("null", "none") else s


def epoch_ms(ev):
    ts = clean(ev.get("strTimestamp"))
    if ts:
        try:
            dt = datetime.fromisoformat(ts.replace("Z", "").split("+")[0]).replace(tzinfo=timezone.utc)
            return int(dt.timestamp() * 1000), not ts.endswith("T00:00:00")
        except ValueError:
            pass
    day = clean(ev.get("dateEvent"))
    t = clean(ev.get("strTime")) or "00:00:00"
    try:
        dt = datetime.fromisoformat(f"{day}T{t[:8]}").replace(tzinfo=timezone.utc)
        return int(dt.timestamp() * 1000), t[:8] != "00:00:00"
    except ValueError:
        return None, False


def main(path):
    old = {}
    try:
        with open(path) as f:
            for e in json.load(f).get("events", []):
                old[e["id"]] = e
    except Exception:
        pass
    today = date.today()
    found = {}
    ok_days = 0
    for i in range(-DAYS_BACK, DAYS_AHEAD + 1):
        day = (today + timedelta(days=i)).isoformat()
        t0 = time.time()
        data = get(API.format(day=day))
        if data is not None:
            ok_days += 1
            for ev in data.get("events") or []:
                if str(ev.get("idLeague")) != LEAGUE:
                    continue
                ms, timed = epoch_ms(ev)
                if ms is None:
                    continue
                eid = str(ev.get("idEvent"))
                found[eid] = {
                    "id": eid,
                    "name": clean(ev.get("strEvent")),
                    "ts": ms,
                    "timed": timed,
                    "venue": clean(ev.get("strVenue")),
                    "city": clean(ev.get("strCity")),
                    "country": clean(ev.get("strCountry")),
                    "status": clean(ev.get("strStatus")),
                    "result": clean(ev.get("strResult")),
                    "desc": clean(ev.get("strDescriptionEN")),
                    "poster": clean(ev.get("strPoster")),
                    "thumb": clean(ev.get("strThumb")),
                }
        time.sleep(max(0.0, GAP - (time.time() - t0)))
    # keep what an earlier run saw in range when a day call failed this time
    lo = int(datetime.combine(today - timedelta(days=DAYS_BACK), datetime.min.time(), timezone.utc).timestamp() * 1000)
    for eid, e in old.items():
        if eid not in found and e.get("ts", 0) >= lo:
            found[eid] = e
    events = sorted(found.values(), key=lambda e: e["ts"])
    print(f"{ok_days} days answered, {len(events)} boxing events")
    if ok_days == 0 and old:
        print("TheSportsDB did not answer; keeping the old file")
        return
    with open(path, "w") as f:
        json.dump({"updated": datetime.now(timezone.utc).isoformat(timespec="seconds"), "events": events},
                  f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "fights.json")
