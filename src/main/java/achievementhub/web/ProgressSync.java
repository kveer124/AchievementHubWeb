package achievementhub.web;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProgressSync {
    record Update(UUID id, String message, boolean success) {}
    private final VisitorLibraries libraries;
    private final SteamAchievements steam;

    ProgressSync(VisitorLibraries libraries, SteamAchievements steam) { this.libraries = libraries; this.steam = steam; }

    @Scheduled(fixedDelayString = "${achievementhub.sync-delay:PT15M}")
    void scheduled() throws IOException {
        if (!libraries.enabled()) all(false);
    }

    List<Update> all(boolean force) throws IOException {
        List<Update> updates = new ArrayList<>();
        String account = libraries.current().snapshot().steamId();
        if (account == null) return updates;
        for (boolean recent : List.of(false, true)) {
            try {
                libraries.current().importSteamGames(account, steam.discover(account, recent, force));
            } catch (ResponseStatusException unavailable) {
                updates.add(new Update(null, unavailable.getReason(), false));
            }
        }
        for (var game : libraries.current().games()) {
            if (!account.equals(libraries.current().snapshot().steamId())) break;
            var update = one(game.id(), force);
            if (update != null) updates.add(update);
        }
        return updates;
    }

    synchronized Update one(UUID id, boolean force) throws IOException {
        var state = libraries.current().snapshot();
        if (state.steamId() == null) return null;
        var game = state.games().stream().filter(g -> g.id().equals(id)).findFirst().orElse(null);
        if (game == null || game.appId() == null) return null;
        if (!force && game.attemptedAt() != null && game.attemptedAt().isAfter(Instant.now().minus(Duration.ofMinutes(15))))
            return null;
        try {
            var result = steam.player(game.appId(), state.steamId());
            if (!libraries.current().synced(id, state.steamId(), result, null)) return null;
            return new Update(id, result.progress().isEmpty() ? "No achievements" : "Synced", true);
        } catch (ResponseStatusException unavailable) {
            String message = unavailable.getReason();
            if (!libraries.current().synced(id, state.steamId(), null, message)) return null;
            return new Update(id, message, false);
        }
    }
}
