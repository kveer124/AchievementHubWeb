package achievementhub.web;

import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.*;
import tools.jackson.databind.JsonNode;

@Service
class SteamCatalog {
    record Match(UUID choice, String title, String thumbnail) {}
    record Candidate(int appId, Match match) {}
    private final Map<UUID,Candidate> choices = new LinkedHashMap<>();
    private final SteamClient steam;

    SteamCatalog(SteamClient steam) { this.steam = steam; }

    List<Match> search(String input) {
        String query = input.strip();
        if (query.isEmpty() || query.length() > 150) throw SteamClient.problem(400, "Enter a game name of 1 to 150 characters.");
        JsonNode items = steam.store("/api/storesearch/", Map.of("term",query.toLowerCase(Locale.ROOT),"l","english","cc","US"),
                Duration.ofMinutes(10)).path("items");
        if (!items.isArray()) throw SteamClient.problem(502, "Steam returned an incomplete search result.");
        List<Match> matches = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        synchronized (choices) {
            for (JsonNode item : items) {
                int id = item.path("id").asInt(0);
                String title = item.path("name").asString("");
                if (!item.path("type").asString("").equals("app") || id <= 0 || title.isBlank() || !seen.add(id)) continue;
                Match match = new Match(UUID.randomUUID(), title, item.path("tiny_image").asString(""));
                if (choices.size() >= 1024) choices.remove(choices.keySet().iterator().next());
                choices.put(match.choice(), new Candidate(id, match));
                matches.add(match);
            }
        }
        return matches;
    }

    GameMetadata metadata(int id, String thumbnail) {
        var entry = steam.store("/api/appdetails", Map.of("appids", String.valueOf(id), "cc", "US", "l", "english"),
                Duration.ofHours(24)).path(String.valueOf(id));
        if (!entry.path("success").asBoolean(false)) return GameMetadata.fallback(id, thumbnail);
        var data = entry.path("data");
        List<String> developers = new ArrayList<>();
        data.path("developers").forEach(name -> developers.add(name.asString()));
        return new GameMetadata(data.path("type").asString("app"), data.path("fullgame").path("name").asString(null),
                String.join(", ", developers), data.path("release_date").path("date").asString(null),
                data.path("header_image").asString(null), data.path("capsule_image").asString(thumbnail),
                null, java.time.Instant.now());
    }

    Candidate choice(UUID token) {
        synchronized (choices) {
            Candidate candidate = choices.get(token);
            if (candidate == null) throw SteamClient.problem(404, "Search again to choose this game.");
            return candidate;
        }
    }
}
