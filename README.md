# AchievementHub Web

AchievementHub is a web dashboard for tracking game completion. It syncs publicly visible Steam achievements and lets you track Epic Games Store titles and other games manually.

![AchievementHub game library dashboard](docs/dashboard.png)

## What you can do

- Enter a Steam profile ID to import visible owned and recently played games and sync their achievements.
- Search your library, sort by completion, and open a game to see unlock dates and global achievement rates when Steam provides them. Artwork refreshes in the background.
- Add manual games with an achievement checklist or completed and total counts. Tag Epic Games Store titles in the game settings.
- Import titles from a saved copy of your Steam profile’s **All Games** page.

## How saving works

**Hosted on Render.** Games you add and manual achievement edits are saved in the same browser and restored after the server restarts. Enter your Steam ID again to reload public Steam progress. Clearing site data removes the browser save.

**Running locally.** The server stores your personal library, linked Steam ID, and synced progress in `data/library.json`.

**Built with** Java 21, Spring Boot, vanilla JavaScript, Maven, and Docker.

## Run on your Mac

Use JDK 21 through 27. The packaged server runs directly with Java. To build from source, use Maven 3.6.3 or later. From the repository root:

```sh
mvn package
java -jar target/achievementhub-web-0.1.0.jar
```

Open [AchievementHub](http://127.0.0.1:8080/) in your browser. Stop the server with Control-C. Start from `achievementhubweb/` so the relative data paths point to the same library on each launch. One server process owns the local file. The server binds to loopback for single-user use.

### Enable Steam achievements

1. Sign in on Valve's registration page, complete the registration form and copy your personal Web API key. [Steam key registration](https://steamcommunity.com/dev/apikey)
2. In a zsh terminal, use the hidden prompt below. It keeps the key out of shell history. Run the server in that terminal so it inherits the variable.

   ```zsh
   read -rs 'STEAM_API_KEY?Steam Web API key: '
   echo
   export STEAM_API_KEY
   java -jar target/achievementhub-web-0.1.0.jar
   ```

3. To read your progress, set **Game details** to **Public** under **Edit Profile → Privacy Settings** in Steam. Click **Link Steam account** and enter your Steam profile URL, vanity name or SteamID64. A link selects the player for this local library. It does not grant access to private Steam data.

The server attaches the key as an HTTPS request header to authenticated Web API calls. Search, store previews and manual tracking work without a key. The key is excluded from URLs, browser responses and the saved library. After stopping the server, `unset STEAM_API_KEY` removes it from that shell. [Valve’s authentication guide](https://partner.steamgames.com/doc/webapi_overview/auth)

## Use the dashboard

Linking an account or syncing imports its visible owned games, including unplayed purchases and played free games. Recently played games also appear when Steam reports them. Repeated syncs reuse existing cards. Removing an owned title lets the next sync rediscover it. Unlinking removes automatically imported cards and keeps titles you added yourself. Large libraries can take longer on the first achievement sync.

For a title that appears only in your Steam profile, open **Games → All Games** in signed-in Chrome and scroll until the list is loaded. Save the page with **⌘S (Mac) or Ctrl+S (Windows)** using **Webpage, HTML Only**. On the dashboard choose **Import Steam profile games**, select the saved HTML, review the titles, and confirm. The browser reads the file locally and submits only game identifiers and titles. Select **Sync with Steam** to fetch achievements.

Search for a Steam game by title, choose a match, review its artwork and edition, then select **Add to library**. Open a card for the achievement list, descriptions, dates and global unlock rates. Unknown progress appears as **Not loaded**. With a linked account, **Sync with Steam** refreshes progress immediately and the footer shows the latest successful sync.

Choose **Add manual game** to track a title without Steam. Turn on **Track by achievement totals** to enter completed and total counts, or use the checklist to track individual achievements. Turn on **Epic Games Store** for Epic titles. You can change either option under **Edit tracking settings** on the game page. Use the sort menu to see highest or lowest completion first. The original standalone prototype remains accessible through the top-level HTML file with its own browser-local data.

## Preview the public visitor experience locally

From this folder, launch the packaged server with visitor mode:

```sh
java -jar target/achievementhub-web-0.1.0.jar --achievementhub.visitor-mode=true
```

Choose **Enter Steam ID** and enter a publicly visible profile. A Steam ID selects the profile to look up. Each browser session has separate manual games, achievement edits and sync state, even when two visitors enter the same Steam ID. The browser saves games visitors add and their manual achievement edits. They return in the same browser after an idle timeout or restart. Visitors can re-enter their Steam ID to reload Steam progress. Clearing browser site data removes the saved games. It leaves the personal library on disk for the normal local mode. The server still uses its own configured Steam Web API key.

## Try the API

Run these examples in a second terminal. The first returns a list of matches. Copy the chosen match’s `choice` value, inspect its metadata, then confirm it. That value is a temporary library search token.

```sh
base=http://127.0.0.1:8080/api
curl --get --data-urlencode 'q=Portal' "$base/search"
choice='paste-choice-token-here'
curl "$base/search/$choice"
curl -H 'Content-Type: application/json' -d "{\"choice\":\"$choice\"}" "$base/games"
```

To link a player, replace the sample profile with your URL, vanity name, or SteamID64. Adding a Steam game while linked triggers its first progress lookup. A sync request immediately refreshes all tracked Steam games and returns a result per game.

```sh
curl -X PUT -H 'Content-Type: application/json' \
  -d '{"profile":"https://steamcommunity.com/id/your-vanity-name"}' "$base/account"
curl -H 'Content-Type: application/json' -d '{}' "$base/sync"
```

| Request | Behavior |
| --- | --- |
| `GET /api/search?q=…` | English, US Steam Store matches with titles, thumbnails and selection tokens. Filters out store packages and deduplicates repeated apps. |
| `GET /api/search/{choice}` | Preview the selected edition, type, developer, release date, DLC parent and artwork when available. |
| `POST /api/games` | Send `{"choice":"…"}` to confirm a Steam app, or `{"title":"Game night"}` for a manual entry. |
| `GET /api/games?sort=insertion` | List views include artwork, completion, last successful sync and any sync error. Sort also accepts `highest` and `lowest`. Unknown completion comes last, and ties retain insertion order. |
| `GET /api/games/{id}` | Detail, personal achievements and artwork. Refreshes stale Steam data when linked. |
| `GET /api/games/{id}/artwork` | Refresh stale artwork without syncing achievements. |
| `GET /api/games/{id}/catalog` | Achievement definitions with descriptions, icons and available global percentages. Requires a key for Steam games but works without linking a player. |
| `PUT /api/games/{id}/achievements` | Save a manual game's complete achievement list, e.g. `[{"name":"First win","unlocked":true}]`. |
| `DELETE /api/games/{id}` | Remove the game from this web library. |
| `GET /api/account` | Linked SteamID64 and time of the last successful game sync. |
| `PUT /api/account` / `DELETE /api/account` | Link or unlink. Switching players clears the old player's progress before fetching the new player's data. Manual progress survives account changes. |
| `POST /api/sync` | Send an empty JSON object to force a personal progress refresh. Each game reports success or an actionable error. |

Here `{id}` is the UUID returned by the library. Search tokens expire when evicted or when the server restarts. Search again to obtain a fresh token.

## Architecture

Spring Boot serves the dashboard HTML, CSS and JavaScript from its static resources. The browser uses same-origin requests to the existing API. Shareable hash routes open individual game pages and support browser Back. The server handles sorting and Steam refreshes. Persistence depends on the mode described above. The dashboard periodically rereads the current view while visible and idle. This adds no frontend build step or runtime dependency.

- **Game search and metadata.** `SteamCatalog` uses Steam’s public Store search and app-details endpoints. This allows name lookup and edition previews before a player links an account. Store endpoints are separate from Valve’s documented achievement Web API and their response format can change. Cards and detail views receive the same ordered artwork list. Use the header, capsule, Steam game icon when available, and finally the bundled placeholder. A saved manual title gets the placeholder.
- **Linking and sync.** `SteamAccount` parses profile URLs locally, resolves vanity names, and verifies the resulting ID through player summaries. `SteamAchievements` joins the game schema, global percentages and player unlocks using Steam’s achievement API name. An unknown unlock date stays empty. A successful empty schema produces an empty list and 0% completion. An unavailable player result keeps the previous successful snapshot. Steam’s owned-games response helps distinguish hidden game details from an app missing from the player’s visible library. [Steam user API](https://partner.steamgames.com/doc/webapi/ISteamUser) · [Achievement API](https://partner.steamgames.com/doc/webapi/ISteamUserStats) · [Player service](https://partner.steamgames.com/doc/webapi/IPlayerService)
- **Refresh policy.** `ProgressSync` checks Steam games on startup and every 15 minutes in local mode. Linking a player, adding a Steam game and opening its details also check progress. Automatic checks skip a game attempted within 15 minutes. An explicit sync bypasses that interval. Requests serialize per sync service, and results are applied only if the game still exists and its account still matches. A Steam rate limit starts a cooldown.
- **Cache and storage.** `SteamClient` uses Java’s HTTP client, timeouts and a bounded memory cache. Search results last 10 minutes, store details and schemas 24 hours, global rates 6 hours, and owned games 10 minutes. `Library` persists games, metadata, account and progress in `data/library.json` using an atomic file replacement. The first launch imports `../AchievementHub-Terminal/games.txt` if the web data file is absent. It preserves row order and the first entry per App ID, skips malformed rows, and only reads the original file. The JSON file is ignored by Git. The browser prototype continues to keep its own data in browser storage.
- **Dependencies.** Spring Boot MVC supplies routing, scheduling and Jackson. The tests use Python 3’s standard library.

## Project layout

```text
achievementhubweb/
  pom.xml
  index.html, styles.css, app.js       standalone manual prototype
  src/main/java/achievementhub/web/    application, library, Steam services and HTTP controllers
  src/main/resources/                 server configuration, dashboard and fallback artwork
  tests/test_steam.py                 HTTP integration tests
  tests/test_dashboard.py             browser workflow and restart test
  data/library.json                   created locally
```

## Test the backend

From `achievementhubweb/`, build the current sources before running the HTTP tests:

```sh
mvn package
python3 tests/test_steam.py -v
```

The tests launch the packaged server and a simulated Steam service on temporary local ports. They use disposable libraries and a dummy key. Coverage includes ambiguous titles, duplicate rejection, artwork selection, all three profile formats, automatic refresh, manual refresh, account changes, persistence, missing credentials, private profiles, unowned games, games without achievements and rate limits.

For a live smoke test, search for **Portal 2**, preview it, and check the developer and artwork URLs. To verify personal progress, configure your key, link your public profile, add a game you play and compare its returned achievements and unlock dates with Steam. The last successful sync timestamp is available in both the library and detail responses.


## Test the dashboard in a browser

From the web folder, package the application and run the browser workflow with a test-only Python environment. Playwright launches Chromium and uses the same disposable Steam fixture as the API tests.

```sh
mvn package
python3 -m venv /tmp/achievementhub-ui-tests
/tmp/achievementhub-ui-tests/bin/pip install playwright
/tmp/achievementhub-ui-tests/bin/playwright install chromium-headless-shell
/tmp/achievementhub-ui-tests/bin/python tests/test_dashboard.py -v
```

The test exercises manual achievement edits, Steam search and confirmation, account linking, sorting, unlock details, refresh, a rate-limit response, mobile layout, and saved state after a server restart.

## Deploy on Render

Push this folder to its own GitHub repository, including the root `render.yaml`. In
the Render dashboard, choose **New → Blueprint**, connect AchievementHub,
and choose the branch containing that file. Enter your Steam Web API key
when Render prompts for `STEAM_API_KEY`, then deploy. Render lists your
public HTTPS URL on the service page.

The Docker image builds from the Java sources. The Render profile enables
visitor mode and binds to Render's assigned port. Visitor sessions reset when the service restarts. Games added by visitors and manual edits are restored from browser storage.
