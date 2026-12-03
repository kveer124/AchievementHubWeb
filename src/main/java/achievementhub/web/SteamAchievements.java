package achievementhub.web;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@Service
class SteamAchievements {
    private final SteamClient steam;
    SteamAchievements(SteamClient steam) { this.steam = steam; }

    record Definition(String key, String name, String description, String icon, String lockedIcon, Double globalPercent) {}
    record Result(List<Library.Achievement> progress, String icon) {}

    List<Definition> definitions(int appId) {
        String id = Integer.toString(appId);
        var game = steam.api("/ISteamUserStats/GetSchemaForGame/v2/", Map.of("appid",id,"l","english"),
                Duration.ofDays(1), true).path("game");
        if (!game.isObject() || !game.has("gameName")) throw SteamClient.problem(502, "Steam has no achievement schema available for this game.");
        var rows = game.path("availableGameStats").path("achievements");
        if (rows.isMissingNode() || (rows.isArray() && rows.isEmpty())) return List.of();
        if (!rows.isArray()) throw incomplete();
        var global = steam.api("/ISteamUserStats/GetGlobalAchievementPercentagesForApp/v2/",
                Map.of("gameid",id), Duration.ofHours(6), false).path("achievementpercentages").path("achievements");
        Map<String,Double> rates = new HashMap<>();
        for (var row : global) {
            double percent = row.path("percent").asDouble(-1);
            if (percent >= 0 && percent <= 100) rates.put(row.path("name").asString(""), percent);
        }
        List<Definition> list = new ArrayList<>();
        for (var row : rows) {
            String key = row.path("name").asString("");
            if (key.isBlank()) throw incomplete();
            list.add(new Definition(key, row.path("displayName").asString(key), row.path("description").asString(null),
                    row.path("icon").asString(null), row.path("icongray").asString(null), rates.get(key)));
        }
        return list;
    }

    Result player(int appId, String account) {
        var definitions = definitions(appId);
        if (definitions.isEmpty()) return new Result(List.of(), null);
        String id = Integer.toString(appId);
        JsonNode stats;
        try {
            stats = steam.api("/ISteamUserStats/GetPlayerAchievements/v1/", Map.of("appid", id, "steamid", account, "l", "english"),
                    Duration.ZERO, true).path("playerstats");
        } catch (ResponseStatusException e) {
            if (e.getStatusCode().value() != 400 && e.getStatusCode().value() != 403) throw e;
            throw diagnose(account, appId);
        }
        if (!stats.path("success").asBoolean(false)) throw diagnose(account, appId);
        var personal = stats.path("achievements");
        if (!personal.isArray()) throw incomplete();
        Map<String,JsonNode> byKey = new HashMap<>();
        personal.forEach(row -> byKey.put(row.path("apiname").asString(""), row));
        List<Library.Achievement> progress = new ArrayList<>();
        for (var definition : definitions) {
            var row = byKey.get(definition.key());
            if (row == null || !row.has("achieved")) throw incomplete();
            int achieved = row.path("achieved").asInt(-1);
            if (achieved != 0 && achieved != 1) throw incomplete();
            long seconds = row.path("unlocktime").asLong(0);
            Instant date = achieved == 1 && seconds > 0 ? Instant.ofEpochSecond(seconds) : null;
            progress.add(new Library.Achievement(definition.name(), achieved == 1, date, definition));
        }
        String icon = null;
        try {
            for (var entry : owned(account).path("games")) {
                if (entry.path("appid").asInt(0) == appId) {
                    String hash = entry.path("img_icon_url").asString("");
                    if (hash.matches("[a-fA-F0-9]{40}"))
                        icon = "https://media.steampowered.com/steamcommunity/public/images/apps/" + appId + "/" + hash + ".jpg";
                    break;
                }
            }
        } catch (ResponseStatusException ignored) {
            // An optional icon lookup cannot invalidate an otherwise complete progress response.
        }
        return new Result(List.copyOf(progress), icon);
    }

    record SteamGame(int appId, String title) {}

    List<SteamGame> discover(String account, boolean recent, boolean force) {
        Duration ttl = force ? Duration.ZERO : Duration.ofMinutes(10);
        JsonNode response = recent
                ? steam.api("/IPlayerService/GetRecentlyPlayedGames/v1/", Map.of("steamid", account), ttl, true).path("response")
                : owned(account, ttl);
        if (!recent && !response.has("game_count"))
            throw SteamClient.problem(403, "Set Game details to Public in Steam to import your library.");
        var games = new ArrayList<SteamGame>();
        for (var entry : response.path("games")) {
            int id = entry.path("appid").asInt(0);
            String title = entry.path("name").asString("");
            if (id > 0 && !title.isBlank()) games.add(new SteamGame(id, title));
        }
        return games;
    }

    private JsonNode owned(String account) {
        return owned(account, Duration.ofMinutes(10));
    }

    private JsonNode owned(String account, Duration ttl) {
        return steam.api("/IPlayerService/GetOwnedGames/v1/", Map.of("steamid", account,
                "include_appinfo", "1", "include_played_free_games", "1"), ttl, true).path("response");
    }

    private ResponseStatusException diagnose(String account, int appId) {
        var owned = owned(account, Duration.ZERO);
        if (!owned.has("game_count"))
            return SteamClient.problem(403, "Set Game details to Public in your Steam privacy settings, then sync again.");
        for (var game : owned.path("games")) {
            if (game.path("appid").asInt(0) == appId)
                return SteamClient.problem(422, "Steam has no accessible player stats yet. Launch the game and check that Game details is Public.");
        }
        return SteamClient.problem(422, "Steam does not list this game in the linked account's visible owned games.");
    }

    private static ResponseStatusException incomplete() {
        return SteamClient.problem(502, "Steam returned incomplete achievement data. Previous progress was kept.");
    }
}
