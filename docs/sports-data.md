# Using Fenêtres' sports data in another launcher

Everything the sports page uses is public and needs no key, so any other app
(for example tableau-launcher) can read the same data with plain HTTP GETs.

## 1. Player faces (football)

The faces are found by CI (`.github/workflows/faces.yml`, hourly, runs `tools/faces_index.py`)
and published as one JSON file:

```
https://raw.githubusercontent.com/papa-l3gba/metro/faces-data/faces.json
```

Shape (keys are **ESPN athlete ids**):

```json
{
  "v": 1,
  "updated": "2026-12-11T06:53:28+00:00",
  "faces": {
    "101934": "e",
    "102053": "c:cutout/lwqw271788591866.png"
  },
  "none":  { "101451": "2026-12-10" },
  "db":    { "102053": "2026-12-10" },
  "club":  { "102053": "2026-12-10" }
}
```

Only `faces` matters for showing a picture:

| value       | picture URL                                                             |
|-------------|-------------------------------------------------------------------------|
| `"e"`       | `https://a.espncdn.com/i/headshots/soccer/players/full/<id>.png`        |
| `"c:<path>"`| `https://r2.thesportsdb.com/images/media/player/<path>` (studio cutout) |
| missing     | no face known: show the shirt number instead                            |

`none`, `db` and `club` are bookkeeping for the script (dates of misses and re-checks); ignore them.
Download the file at most every 12 hours and cache it; the app does the same (`PlayerPhotos.kt`).

### Kotlin example

```kotlin
import org.json.JSONObject
import java.net.URL

object Faces {
    private const val INDEX = "https://raw.githubusercontent.com/papa-l3gba/metro/faces-data/faces.json"
    private const val ESPN = "https://a.espncdn.com/i/headshots/soccer/players/full/"
    private const val TSDB = "https://r2.thesportsdb.com/images/media/player/"

    @Volatile private var faces: JSONObject? = null

    /** Call off the main thread (Dispatchers.IO). Cache the text on disk for 12h in a real app. */
    fun load() {
        val text = URL(INDEX).readText()
        faces = JSONObject(text).optJSONObject("faces")
    }

    /** Picture URL for an ESPN athlete id, or null (show the shirt number). */
    fun urlFor(espnId: String): String? {
        val v = faces?.optString(espnId).orEmpty()
        return when {
            v == "e" -> "$ESPN$espnId.png"
            v.startsWith("c:") -> TSDB + v.removePrefix("c:")
            else -> null
        }
    }
}
```

Then load the URL with Coil (Compose): `AsyncImage(model = Faces.urlFor(id), contentDescription = name)`.

## 2. Matches, line-ups, tables (ESPN)

Base: `https://site.api.espn.com/apis/site/v2/sports/<sport>/<league>/...`
Sport is `soccer`, `hockey`, `basketball`, `football`, `baseball` or `mma`. League slugs used by
the app: `uefa.champions`, `esp.1`, `eng.1`, `fra.1`, `ita.1`, `ger.1`, `usa.1`, `nhl`, `nba`, `nfl`, `mlb`, `ufc`.

| what                          | URL                                                                                   |
|-------------------------------|---------------------------------------------------------------------------------------|
| today's matches / scores      | `.../site/v2/sports/soccer/esp.1/scoreboard` (add `?dates=20261211` for another day) |
| one match (line-ups, goals, stats) | `.../site/v2/sports/soccer/esp.1/summary?event=<event id>`                      |
| table                         | `https://site.api.espn.com/apis/v2/sports/soccer/esp.1/standings`                     |
| teams of a league             | `.../site/v2/sports/soccer/esp.1/teams?limit=200`                                     |
| squad of a team               | `.../site/v2/sports/soccer/esp.1/teams/<team id>/roster`                              |
| UFC cards                     | `.../site/v2/sports/mma/ufc/scoreboard`                                               |

The player ids that go into `Faces.urlFor` come from the summary:
`rosters[].roster[].athlete.id` (each roster has `homeAway`), or from the team `roster` call.
UFC fighter faces: `https://a.espncdn.com/i/headshots/mma/players/full/<athlete id>.png`.

## 3. Boxing

ESPN has no boxing feed. CI (`.github/workflows/fights.yml`, every 3h) gathers it from TheSportsDB into:

```
https://raw.githubusercontent.com/papa-l3gba/metro/fights-data/fights.json
```

```json
{ "updated": "...", "events": [ { "id": "2626477", "name": "A vs B", "ts": 1794526200000,
  "timed": true, "venue": "...", "city": "...", "country": "...", "status": "", "result": "",
  "desc": "...", "poster": "https://...jpg", "thumb": "https://...jpg" } ] }
```

`ts` is milliseconds since epoch (UTC).

## Notes

- The repo must stay public for the raw URLs to work without a token.
- Add internet permission (`android.permission.INTERNET`) in the other app's manifest.
- New leagues for faces: add the slug to `LEAGUES` in `tools/faces_index.py`; the next hourly run fills them.
