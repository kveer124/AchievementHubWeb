package achievementhub.web;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class SteamClient {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final String store;
    private final String api;
    private final String key;
    private final Map<String, Entry> cache = new LinkedHashMap<>();
    private final Map<String, Instant> retryAfter = new LinkedHashMap<>();
    private record Entry(JsonNode value, Instant expires) {}

    SteamClient(@Value("${achievementhub.store:https://store.steampowered.com}") String store,
                @Value("${achievementhub.api:https://api.steampowered.com}") String api,
                @Value("${STEAM_API_KEY:}") String key) {
        this.store = store;
        this.api = api;
        this.key = key;
    }

    JsonNode store(String path, Map<String,String> params, Duration ttl) {
        return get(store, path, params, ttl, false);
    }

    JsonNode api(String path, Map<String,String> params, Duration ttl, boolean authenticated) {
        if (authenticated && key.isBlank()) throw problem(503, "Set STEAM_API_KEY on the local server to use this feature.");
        return get(api, path, params, ttl, authenticated);
    }

    static ResponseStatusException problem(int status, String message) {
        return new ResponseStatusException(HttpStatus.valueOf(status), message);
    }

    private JsonNode get(String base, String path, Map<String,String> params, Duration ttl, boolean authenticated) {
        String query = params.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        String url = base + path + "?" + query;
        synchronized (cache) {
            Entry hit = cache.get(url);
            if (!ttl.isZero() && hit != null && hit.expires().isAfter(Instant.now())) return hit.value();
            if (retryAfter.getOrDefault(base, Instant.EPOCH).isAfter(Instant.now()))
                throw problem(429, "Steam is rate limiting requests. Try syncing again later.");
        }
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET();
        if (authenticated) request.header("x-webapi-key", key);
        try {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 429) {
                long seconds = 60;
                try { seconds = Long.parseLong(response.headers().firstValue("Retry-After").orElse("60")); }
                catch (NumberFormatException ignored) {}
                synchronized (cache) { retryAfter.put(base, Instant.now().plusSeconds(Math.clamp(seconds, 1, 86400))); }
                throw problem(429, "Steam is rate limiting requests. Try syncing again later.");
            }
            if (status == 401) throw problem(401, "Steam rejected the API key. Check STEAM_API_KEY on the local server.");
            if (status == 403) throw problem(403, "Steam denied access. Check the server key and set Game details to Public in Steam privacy settings.");
            if (status == 400) throw problem(400, "Steam could not retrieve data for this player or game.");
            if (status != 200) throw problem(502, "Steam is unavailable. Try again later.");
            JsonNode result = mapper.readTree(response.body());
            if (result == null || !result.isObject()) throw problem(502, "Steam returned an incomplete response.");
            if (!ttl.isZero()) synchronized (cache) {
                if (cache.size() >= 512) cache.remove(cache.keySet().iterator().next());
                cache.put(url, new Entry(result, Instant.now().plus(ttl)));
            }
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw problem(503, "Steam request interrupted.");
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw problem(502, "Could not read Steam's response. Try again later.");
        }
    }
}
