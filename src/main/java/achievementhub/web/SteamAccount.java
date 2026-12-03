package achievementhub.web;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.io.IOException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/account")
class SteamAccount {
    record Link(String profile) {}
    record Account(String steamId, Instant lastSync, String importWarning, boolean visitorMode, boolean restoreBrowserLibrary) {}
    private final VisitorLibraries libraries;
    private final SteamClient steam;
    private final ProgressSync sync;
    SteamAccount(VisitorLibraries libraries, SteamClient steam, ProgressSync sync) {
        this.libraries = libraries;
        this.steam = steam;
        this.sync = sync;
    }

    @GetMapping
    Account account() {
        var library = libraries.current();
        var state = library.snapshot();
        return new Account(state.steamId(), state.lastSync(), null, libraries.enabled(),
                libraries.enabled() && library.needsBrowserRestore());
    }

    @PutMapping
    Account link(@RequestBody Link link) throws IOException {
        String id = resolve(link.profile());
        var players = steam.api("/ISteamUser/GetPlayerSummaries/v2/", Map.of("steamids", id),
                Duration.ofMinutes(2), true).path("response").path("players");
        if (!id.equals(players.path(0).path("steamid").asString("")))
            throw SteamClient.problem(404, "Steam could not find that profile.");
        libraries.current().link(id);
        String warning = sync.all(false).stream()
                .filter(update -> update.id() == null && !update.success())
                .map(ProgressSync.Update::message).distinct()
                .collect(java.util.stream.Collectors.joining(" "));
        Account linked = account();
        return new Account(linked.steamId(), linked.lastSync(), warning.isEmpty() ? null : warning, libraries.enabled(), linked.restoreBrowserLibrary());
    }

    @DeleteMapping
    Account unlink() throws IOException {
        libraries.current().link(null);
        return account();
    }

    private String resolve(String input) {
        if (input == null) throw invalid();
        String name = input.strip();
        boolean vanity = false;
        if (name.startsWith("steamcommunity.com/") || name.startsWith("www.steamcommunity.com/"))
            name = "https://" + name;
        if (name.contains("://")) {
            URI uri;
            try { uri = URI.create(name); } catch (IllegalArgumentException e) { throw invalid(); }
            String host = uri.getHost();
            if (!("steamcommunity.com".equalsIgnoreCase(host) || "www.steamcommunity.com".equalsIgnoreCase(host))
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getUserInfo() != null || uri.getPort() != -1) throw invalid();
            String[] parts = uri.getPath().split("/");
            if (parts.length != 3) throw invalid();
            vanity = parts[1].equals("id");
            if (!vanity && !(parts[1].equals("profiles") && validId(parts[2]))) throw invalid();
            name = parts[2];
        }
        if (!vanity && name.matches("[0-9]{17}")) {
            if (!validId(name)) throw invalid();
            return name;
        }
        if (!name.matches("[A-Za-z0-9_-]{1,64}")) throw invalid();
        var response = steam.api("/ISteamUser/ResolveVanityURL/v1/", Map.of("vanityurl", name),
                Duration.ofHours(1), true).path("response");
        String resolved = response.path("steamid").asString("");
        if (response.path("success").asInt(0) != 1 || !validId(resolved))
            throw SteamClient.problem(404, "Steam could not resolve that vanity name.");
        return resolved;
    }

    private static boolean validId(String id) {
        if (!id.matches("[0-9]{17}")) return false;
        long numeric = Long.parseLong(id);
        return numeric > 76561197960265728L && numeric <= 76561202255233023L;
    }

    private static RuntimeException invalid() {
        return SteamClient.problem(400, "Enter a Steam profile URL, vanity name, or SteamID64.");
    }
}
