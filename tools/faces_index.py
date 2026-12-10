#!/usr/bin/env python3
"""
Builds the player face index the app reads (faces.json on the faces-data branch).

For every squad in the football leagues Fenêtres shows, finds one picture per player, keyed by
ESPN athlete id, so the phone never has to do the slow lookups itself. Only pictures in the
player's current kit (Ludwig: every face should wear the team's jersey, so it looks clean):
  "e"        ESPN has a headshot (a.espncdn.com/i/headshots/soccer/players/full/<id>.png)
  "c:<path>" TheSportsDB studio cutout (https://r2.thesportsdb.com/images/media/player/<path>)
Order:
  1. ESPN headshots, checked 16 at a time (no limit).
  2. TheSportsDB (30 lookups a minute on the free key) with the time left, in league order.
     Later runs carry on. Players without either show their shirt number in the app.
Misses are retried after a week.
"""
import json
import os
import re
import sys
import time
import unicodedata
from concurrent.futures import ThreadPoolExecutor
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, datetime, timezone

# Ludwig's leagues first, so his matches are covered on the first run.
LEAGUES = [
    "uefa.champions", "esp.1", "eng.1", "fra.1", "usa.1", "uefa.europa", "ita.1", "ger.1",
    "por.1", "ned.1", "mex.1", "concacaf.champions",
]
BROWSER_UA = ("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) "
              "Chrome/131.0 Mobile Safari/537.36")
BOT_UA = "FenetresFacesIndex/1.0 (GitHub Actions; personal launcher)"
R2 = "https://r2.thesportsdb.com/images/media/player/"
DB_GAP = 2.1
RETRY_NONE_DAYS = 7

_last_db = 0.0


def get(url, ua=BROWSER_UA, method="GET", tries=3):
    """(status, bytes or None); 429 waits and tries again."""
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, method=method, headers={"User-Agent": ua, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=25) as r:
                return r.status, (r.read() if method == "GET" else b"")
        except urllib.error.HTTPError as e:
            if e.code == 429 and attempt < tries - 1:
                time.sleep(20 * (attempt + 1))
                continue
            return e.code, None
        except Exception:
            time.sleep(3)
    return -1, None


def get_json(url, ua=BROWSER_UA):
    code, body = get(url, ua)
    if code != 200 or body is None:
        return None
    try:
        return json.loads(body)
    except ValueError:
        return None


def ascii_(s):
    s = unicodedata.normalize("NFD", s)
    s = re.sub(r"[̀-ͯ]+", "", s)
    return s.replace("Ø", "O").replace("ø", "o").replace("ß", "ss").replace("ł", "l").replace("Ł", "L")


def key(s):
    return re.sub(r"[^a-z0-9]+", " ", ascii_(s or "").lower()).strip()


def same_club(a, b):
    x = re.sub(r"\b(fc|cf|afc|sc|ac)\b", "", key(a)).replace(" ", "")
    y = re.sub(r"\b(fc|cf|afc|sc|ac)\b", "", key(b)).replace(" ", "")
    if len(x) < 3 or len(y) < 3:
        return False
    return x == y or x in y or y in x


def squads():
    """[(espn id, name, club)] for every team of every league, each player once."""
    seen = {}
    for slug in LEAGUES:
        data = get_json(f"https://site.api.espn.com/apis/site/v2/sports/soccer/{slug}/teams?limit=200")
        teams = []
        try:
            for t in data["sports"][0]["leagues"][0]["teams"]:
                teams.append((t["team"]["id"], t["team"].get("displayName", "")))
        except (TypeError, KeyError, IndexError):
            print(f"  {slug}: no teams")
            continue
        n = 0
        for tid, club in teams:
            r = get_json(f"https://site.api.espn.com/apis/site/v2/sports/soccer/{slug}/teams/{tid}/roster")
            if not r:
                continue
            club = (r.get("team") or {}).get("displayName") or club
            for a in r.get("athletes") or []:
                items = a.get("items") if isinstance(a, dict) and "items" in a else [a]
                for p in items:
                    pid = str(p.get("id") or "")
                    name = p.get("displayName") or p.get("fullName") or ""
                    if pid and name and pid not in seen:
                        seen[pid] = (pid, name, club)
                        n += 1
            time.sleep(0.15)
        print(f"  {slug}: {len(teams)} teams, {n} new players")
    return list(seen.values())


def espn(pid):
    code, _ = get(f"https://a.espncdn.com/i/headshots/soccer/players/full/{pid}.png", method="HEAD", tries=2)
    return "e" if code == 200 else None


def sportsdb(name, club):
    """'c:path' / 't:path' for the exact name (or a one-word name of theirs at the same club),
    '' when the site answered without one, None when it gave no answer."""
    global _last_db
    for query in dict.fromkeys([name, ascii_(name)]):
        wait = _last_db + DB_GAP - time.time()
        if wait > 0:
            time.sleep(wait)
        data = get_json("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p="
                        + urllib.parse.quote(query.replace(" ", "_")))
        _last_db = time.time()
        if data is None:
            return None
        want = key(name)
        for p in data.get("player") or []:
            if (p.get("strSport") or "").lower() != "soccer":
                continue
            theirs = key(p.get("strPlayer"))
            nick = " " not in theirs and len(theirs) >= 3 and theirs in want.split(" ") and same_club(club, p.get("strTeam"))
            if theirs != want and not nick:
                continue
            # cutouts only: studio shots in the current club's kit (Ludwig wants every face to match)
            u = p.get("strCutout") or ""
            if u.startswith(R2):
                return f"c:{u[len(R2):]}"
    return ""


def main():
    out = sys.argv[1]
    budget = float(os.environ.get("BUDGET_MIN", "45")) * 60
    start = time.time()
    try:
        with open(out) as f:
            idx = json.load(f)
    except (OSError, ValueError):
        idx = {}
    faces = idx.get("faces") or {}
    none = idx.get("none") or {}
    db_tried = idx.get("db") or {}
    today = date.today()
    # only current-kit pictures: drop Wikipedia ("w:") and TheSportsDB action photos ("t:")
    for pid in [k for k, v in faces.items() if v.startswith(("w:", "t:"))]:
        del faces[pid]
        if pid in db_tried:
            none[pid] = db_tried[pid]  # TheSportsDB had no cutout then: retried after a week

    def save():
        idx.update({
            "v": 1,
            "updated": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            "faces": faces,
            "none": none,
            "db": db_tried,
        })
        tmp = out + ".tmp"
        with open(tmp, "w") as f:
            json.dump(idx, f, separators=(",", ":"), ensure_ascii=False, sort_keys=True)
        os.replace(tmp, out)

    print("squads:")
    players = squads()
    todo = []
    for pid, name, club in players:
        if pid in faces:
            continue
        missed = none.get(pid)
        if missed and (today - date.fromisoformat(missed)).days < RETRY_NONE_DAYS:
            continue
        todo.append((pid, name, club))
    print(f"{len(players)} players, {len(faces)} already have a face, {len(todo)} to look up")
    found = {"e": 0, "c": 0}

    # 1. ESPN headshots, in parallel
    with ThreadPoolExecutor(16) as pool:
        for (pid, _, _), v in zip(todo, pool.map(lambda p: espn(p[0]), todo)):
            if v:
                faces[pid] = v
                found["e"] += 1
    left = [p for p in todo if p[0] not in faces]
    print(f"espn: {found['e']} headshots, {len(left)} left")

    save()

    # 2. TheSportsDB cutouts with the time left, in league order
    queue = left
    done = 0
    for pid, name, club in queue:
        if time.time() - start > budget:
            print("time budget used, the next run carries on")
            break
        db = sportsdb(name, club)
        done += 1
        if db is None:
            continue  # no answer: try again next run
        db_tried[pid] = today.isoformat()
        if db:
            faces[pid] = db
            none.pop(pid, None)
            found[db[0]] += 1
        elif pid not in faces:
            none[pid] = today.isoformat()
        if done % 50 == 0:
            save()
            print(f"  thesportsdb: {done}/{len(queue)} looked up")
    save()
    covered = sum(1 for p in players if p[0] in faces)
    print(f"this run: espn {found['e']}, cutout {found['c']}; "
          f"thesportsdb looked up {done} of {len(queue)}")
    print(f"coverage: {covered}/{len(players)} players have a face ({100 * covered // max(1, len(players))}%)")


if __name__ == "__main__":
    main()
