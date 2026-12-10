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
from datetime import date, datetime, timedelta, timezone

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
_db_gap = DB_GAP
_db_429 = 0
_db_fail = 0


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


# Club names that ESPN and TheSportsDB spell differently.
CLUB_ALIASES = {
    "inter milan": "internazionale", "fc internazionale milano": "internazionale", "inter": "internazionale",
    "paris saint germain": "psg", "paris sg": "psg",
    "manchester united": "man united", "man utd": "man united", "manchester city": "man city",
    "wolverhampton wanderers": "wolves", "tottenham hotspur": "tottenham",
    "bayern munich": "bayern", "bayern munchen": "bayern", "fc bayern munchen": "bayern",
    "brighton hove albion": "brighton", "brighton and hove albion": "brighton",
    "nott m forest": "nottingham forest",
}
# Words many clubs share: matching on them alone would pair Real Madrid with Real Betis.
CLUB_COMMON = {
    "real", "united", "city", "club", "sporting", "athletic", "atletico", "deportivo", "racing",
    "olympique", "manchester", "madrid", "milan", "borussia", "football", "futbol", "calcio",
    "union", "dynamo", "wanderers", "rovers", "albion", "town", "county", "hotspur", "young",
    "athletico", "saint", "forest", "sankt", "royal", "lokomotiv", "spartak", "nacional", "independiente",
}


def club_key(s):
    k = re.sub(r"\b(fc|cf|afc|sc|ac|cd|ud|sd|rc|ssc|as|sv|vfb|vfl|tsg|1)\b", " ", key(s))
    k = re.sub(r"\s+", " ", k).strip()
    return CLUB_ALIASES.get(k, CLUB_ALIASES.get(key(s), k))


def same_club(a, b):
    x, y = club_key(a), club_key(b)
    xs, ys = x.replace(" ", ""), y.replace(" ", "")
    if len(xs) < 3 or len(ys) < 3:
        return False
    if xs == ys or xs in ys or ys in xs:
        return True
    shared = (set(x.split()) & set(y.split())) - CLUB_COMMON
    return any(len(w) >= 5 for w in shared)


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


# The most followed clubs: their players go right after the teams playing in the next days.
BIG_CLUBS = [
    "Real Madrid", "Barcelona", "Manchester United", "Manchester City", "Liverpool", "Arsenal",
    "Chelsea", "Tottenham Hotspur", "Bayern Munich", "Borussia Dortmund", "Paris Saint-Germain",
    "Juventus", "Internazionale", "AC Milan", "Atletico Madrid", "Napoli", "Benfica", "Porto",
    "Ajax", "Newcastle United", "Inter Miami CF", "Bayer Leverkusen", "Marseille", "AS Roma",
]


def playing_soon():
    """Club names in matches from yesterday to three days ahead, in every league."""
    today = date.today()
    span = f"{(today - timedelta(days=1)).strftime('%Y%m%d')}-{(today + timedelta(days=3)).strftime('%Y%m%d')}"
    clubs = set()
    for slug in LEAGUES:
        base = f"https://site.api.espn.com/apis/site/v2/sports/soccer/{slug}/scoreboard"
        data = get_json(f"{base}?dates={span}")
        evs = list((data or {}).get("events") or [])
        if data is None:  # some leagues refuse date ranges: day by day
            for i in range(-1, 4):
                day = (today + timedelta(days=i)).strftime("%Y%m%d")
                evs += (get_json(f"{base}?dates={day}") or {}).get("events") or []
        for ev in evs:
            for comp in ev.get("competitions") or []:
                for c in comp.get("competitors") or []:
                    name = (c.get("team") or {}).get("displayName")
                    if name:
                        clubs.add(name)
    print(f"{len(clubs)} clubs play from yesterday to 3 days ahead")
    return clubs


def priority(club, soon):
    if club in soon:
        return 0
    if any(same_club(club, b) for b in BIG_CLUBS):
        return 1
    return 2


def espn(pid):
    code, _ = get(f"https://a.espncdn.com/i/headshots/soccer/players/full/{pid}.png", method="HEAD", tries=2)
    return "e" if code == 200 else None


def sportsdb_get(url):
    """TheSportsDB with backoff: over the limit, wait out the minute and slow down for the rest of the run."""
    global _db_gap, _db_429, _last_db, _db_fail
    for _ in range(3):
        code, body = get(url, tries=1)
        if code == 429:
            _db_429 += 1
            _db_gap = min(_db_gap + 0.5, 6.0)
            time.sleep(61)
            _last_db = time.time()
            continue
        if code != 200 or body is None:
            _db_fail += 1
            return None
        try:
            return json.loads(body)
        except ValueError:
            return None
    return None


def sportsdb(name, club):
    """'c:path' / 't:path' for the exact name (or a one-word name of theirs at the same club),
    '' when the site answered without one, None when it gave no answer."""
    global _last_db
    for query in dict.fromkeys([name, ascii_(name)]):
        wait = _last_db + _db_gap - time.time()
        if wait > 0:
            time.sleep(wait)
        data = sportsdb_get("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p="
                            + urllib.parse.quote(query.replace(" ", "_")))
        _last_db = time.time()
        if data is None:
            return None
        want = key(name)
        for p in data.get("player") or []:
            if (p.get("strSport") or "").lower() != "soccer":
                continue
            theirs = key(p.get("strPlayer"))
            nick = " " not in theirs and len(theirs) >= 3 and theirs in want.split(" ")
            if theirs != want and not nick:
                continue
            # the cutout must be at the club he plays for now, or it shows an old kit
            if not same_club(club, p.get("strTeam")):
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
    club_ok = idx.get("club") or {}  # players whose cutout was checked against their current club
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
            "club": club_ok,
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

    # 2. TheSportsDB cutouts with the time left, in league order: players with nothing first,
    #    then cutouts found before the club check, which may show an old club
    recheck = [p for p in players if faces.get(p[0], "").startswith("c:") and p[0] not in club_ok]
    # most wanted first: clubs playing in the next days, then the big clubs, then everyone else;
    # within each, players with no face before re-checks
    soon = playing_soon()
    queue = sorted([(p, 0) for p in left] + [(p, 1) for p in recheck],
                   key=lambda pr: (priority(pr[0][2], soon), pr[1]))
    queue = [p for p, _ in queue]
    print(f"{len(recheck)} cutouts to check against the current club")
    done = 0
    for pid, name, club in queue:
        if time.time() - start > budget:
            print("time budget used, the next run carries on")
            # tells the workflow to start the next run right away (scheduled runs can be skipped)
            open(os.path.join(os.path.dirname(out) or ".", "more"), "w").close()
            break
        db = sportsdb(name, club)
        done += 1
        if db is None:
            continue  # no answer: try again next run
        db_tried[pid] = today.isoformat()
        if db:
            faces[pid] = db
            none.pop(pid, None)
            club_ok[pid] = today.isoformat()
            found[db[0]] += 1
        else:
            if faces.get(pid, "").startswith("c:"):
                del faces[pid]  # only a cutout at another club: the shirt number looks cleaner
                club_ok.pop(pid, None)
            if pid not in faces:
                none[pid] = today.isoformat()
        if done % 50 == 0:
            save()
            print(f"  thesportsdb: {done}/{len(queue)} looked up")
    save()
    covered = sum(1 for p in players if p[0] in faces)
    print(f"thesportsdb: over the limit {_db_429} times, {_db_fail} errors/timeouts, ended {_db_gap:.1f}s apart")
    print(f"this run: espn {found['e']}, cutout {found['c']}; "
          f"thesportsdb looked up {done} of {len(queue)}")
    print(f"coverage: {covered}/{len(players)} players have a face ({100 * covered // max(1, len(players))}%)")


if __name__ == "__main__":
    main()
