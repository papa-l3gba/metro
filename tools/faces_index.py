#!/usr/bin/env python3
"""
Builds the player face index the app reads (faces.json on the faces-data branch).

For every squad in the football leagues Fenêtres shows, finds one picture per player, keyed by
ESPN athlete id, so the phone never has to do the slow lookups itself:
  "e"        ESPN has a headshot (a.espncdn.com/i/headshots/soccer/players/full/<id>.png)
  "c:<path>" TheSportsDB cutout  (https://r2.thesportsdb.com/images/media/player/<path>)
  "t:<path>" TheSportsDB photo   (same host)
  "w:<url>"  the player's own Wikipedia page picture
TheSportsDB's free key allows 30 lookups a minute, so this runs slowly within a time budget and
keeps what it already has: each run only looks up players it has not found yet (misses are
retried after a week). A full first pass takes a few runs; after that only new players.
"""
import json
import os
import re
import sys
import time
import unicodedata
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
            for field, tag in (("strCutout", "c"), ("strThumb", "t")):
                u = p.get(field) or ""
                if u.startswith(R2):
                    return f"{tag}:{u[len(R2):]}"
    return ""


def wikipedia(name):
    want = key(name)
    if " " not in want:
        return None  # one-word names can match the wrong person
    q = urllib.parse.quote(f"{name} footballer")
    data = get_json("https://en.wikipedia.org/w/api.php?action=query&format=json&redirects=1&generator=search"
                    f"&gsrlimit=3&prop=pageimages&piprop=thumbnail&pithumbsize=300&gsrsearch={q}", BOT_UA)
    pages = ((data or {}).get("query") or {}).get("pages") or {}
    for page in pages.values():
        title = key(page.get("title"))
        if title != want and not title.startswith(want + " footballer"):
            continue
        src = (page.get("thumbnail") or {}).get("source")
        if src:
            return "w:" + src
    return None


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
    today = date.today()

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

    found = {"e": 0, "c": 0, "t": 0, "w": 0}
    missed_now = 0
    done = 0

    def save():
        idx.update({
            "v": 1,
            "updated": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            "faces": faces,
            "none": none,
        })
        tmp = out + ".tmp"
        with open(tmp, "w") as f:
            json.dump(idx, f, separators=(",", ":"), ensure_ascii=False, sort_keys=True)
        os.replace(tmp, out)

    for pid, name, club in todo:
        if time.time() - start > budget:
            print("time budget used, the next run carries on")
            break
        v = espn(pid)
        answered = True
        if not v:
            db = sportsdb(name, club)
            if db is None:
                answered = False
            v = db or None
        if not v:
            v = wikipedia(name)
        if v:
            faces[pid] = v
            none.pop(pid, None)
            found[v[0]] += 1
        elif answered:
            none[pid] = today.isoformat()
            missed_now += 1
        done += 1
        if done % 50 == 0:
            save()
            print(f"  {done}/{len(todo)} looked up, found {sum(found.values())}")
    save()
    covered = sum(1 for p in players if p[0] in faces)
    print(f"this run: {done} looked up, found espn {found['e']}, cutout {found['c']}, photo {found['t']}, "
          f"wikipedia {found['w']}, none {missed_now}")
    print(f"coverage: {covered}/{len(players)} players have a face ({100 * covered // max(1, len(players))}%)")


if __name__ == "__main__":
    main()
