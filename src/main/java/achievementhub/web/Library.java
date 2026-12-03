package achievementhub.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class Library {
    record Achievement(String name, boolean unlocked, Instant unlockedAt, SteamAchievements.Definition definition) {}

    // Null progress means the game has never loaded. An empty list means Steam
    // returned a successful response with zero achievements.
    record ManualSettings(boolean epic, Integer completed, Integer total) {
        ManualSettings {
            if ((completed == null) != (total == null) ||
                    (total != null && (completed < 0 || total < completed)))
                throw SteamClient.problem(400, "Enter whole achievement counts with completed between zero and total.");
        }
    }

    record Game(UUID id, Integer appId, String title, List<Achievement> progress, GameMetadata metadata,
                Instant lastSync, Instant attemptedAt, String syncError, ManualSettings settings) {
        Game(UUID id, Integer appId, String title, List<Achievement> progress, GameMetadata metadata) {
            this(id, appId, title, progress, metadata, null, null, null, null);
        }
        GameMetadata art() { return metadata == null ? GameMetadata.fallback(appId, null) : metadata; }
        Double completion() {
            if (settings != null && settings.total() != null)
                return settings.total() == 0 ? 0.0 : 100.0 * settings.completed() / settings.total();
            if (progress == null) return null;
            if (progress.isEmpty()) return 0.0;
            long unlocked = progress.stream().filter(Achievement::unlocked).count();
            return (double) unlocked / progress.size() * 100;
        }
    }

    record State(List<Game> games, String steamId, Instant lastSync, Set<UUID> imported) {
        State {
            imported = imported == null ? Set.of() : Set.copyOf(imported);
        }
    }

    private final Path dataFile;
    private final JsonMapper json = JsonMapper.builder().build();
    private State state;
    private boolean browserRestored;

    @org.springframework.beans.factory.annotation.Autowired
    Library(@Value("${achievementhub.data-file}") String dataFile,
            @Value("${achievementhub.legacy-file}") String legacyPath,
            @Value("${achievementhub.visitor-mode:false}") boolean visitorMode) throws IOException {
        this.dataFile = visitorMode ? null : Path.of(dataFile).toAbsolutePath();
        if (visitorMode) {
            state = new State(List.of(), null, null, Set.of());
            return;
        }
        Path legacyFile = Path.of(legacyPath);
        if (Files.exists(this.dataFile)) {
            state = json.readValue(this.dataFile.toFile(), State.class);
        } else if (Files.exists(legacyFile)) {
            save(new State(importGames(legacyFile), null, null, Set.of()));
        } else {
            state = new State(List.of(), null, null, Set.of());
        }
    }

    Library() {
        dataFile = null;
        state = new State(List.of(), null, null, Set.of());
    }

    private static List<Game> importGames(Path legacyFile) throws IOException {
        List<Game> games = new ArrayList<>();
        Set<Integer> appIds = new HashSet<>();
        for (String line : Files.readAllLines(legacyFile)) {
            String[] fields = line.split("\\|", 2);
            if (fields.length != 2 || fields[1].isBlank()) continue;

            int appId;
            try {
                appId = Integer.parseInt(fields[0]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (appIds.add(appId)) {
                games.add(new Game(UUID.randomUUID(), appId, fields[1], null, null));
            }
        }
        return List.copyOf(games);
    }

    synchronized boolean needsBrowserRestore() {
        return !browserRestored;
    }

    synchronized List<BrowserLibrary.SavedGame> browserGames() {
        if (!browserRestored) throw SteamClient.problem(409, "The browser library needs to be restored. Reload the page.");
        return state.games().stream().filter(game -> !state.imported().contains(game.id()))
                .map(game -> new BrowserLibrary.SavedGame(game.id(), game.appId(), game.title(), game.settings(),
                        game.appId() != null || game.progress() == null ? null : game.progress().stream()
                                .map(row -> new BrowserLibrary.Checkmark(row.name(), row.unlocked())).toList()))
                .toList();
    }

    synchronized void restoreBrowserGames(List<BrowserLibrary.SavedGame> entries) throws IOException {
        if (browserRestored) return;
        var games = new ArrayList<>(state.games());
        var ids = new HashSet<UUID>();
        var appIds = new HashSet<Integer>();
        for (var game : games) {
            ids.add(game.id());
            if (game.appId() != null) appIds.add(game.appId());
        }
        for (var entry : entries) {
            if (!ids.add(entry.id()) || (entry.appId() != null && !appIds.add(entry.appId()))) continue;
            var progress = entry.checklist() == null || entry.appId() != null ? null : entry.checklist().stream()
                    .map(row -> new Achievement(row.name(), row.unlocked(), null, null)).toList();
            games.add(new Game(entry.id(), entry.appId(), entry.title(), progress, null, null, null, null,
                    entry.appId() == null ? entry.settings() : null));
        }
        save(new State(List.copyOf(games), state.steamId(), state.lastSync(), state.imported()));
        browserRestored = true;
    }

    synchronized State snapshot() { return state; }

    synchronized void link(String steamId) throws IOException {
        if (java.util.Objects.equals(state.steamId(), steamId)) return;
        var games = state.games().stream().filter(game -> !state.imported().contains(game.id()))
                .map(game -> game.appId() == null ? game :
                new Game(game.id(), game.appId(), game.title(), null, game.metadata())).toList();
        save(new State(games, steamId, null, Set.of()));
    }

    synchronized List<Game> games() {
        return state.games();
    }

    synchronized int importSteamGames(String account, List<SteamAchievements.SteamGame> candidates) throws IOException {
        return importSteamGames(account, candidates, false);
    }

    synchronized int importSteamGames(String account, List<SteamAchievements.SteamGame> candidates,
                                     boolean keepInBrowser) throws IOException {
        if (!account.equals(state.steamId())) throw SteamClient.problem(409, "Your linked Steam account changed. Retry the import.");
        Set<Integer> existing = new HashSet<>();
        state.games().forEach(game -> existing.add(game.appId()));
        List<Game> games = new ArrayList<>(state.games());
        Set<UUID> imported = new HashSet<>(state.imported());
        for (var candidate : candidates) {
            if (!existing.add(candidate.appId())) {
                if (keepInBrowser) games.stream().filter(game -> Integer.valueOf(candidate.appId()).equals(game.appId()))
                        .findFirst().ifPresent(game -> imported.remove(game.id()));
                continue;
            }
            UUID id = UUID.randomUUID();
            games.add(new Game(id, candidate.appId(), candidate.title(), null, null));
            if (!keepInBrowser) imported.add(id);
        }
        int added = games.size() - state.games().size();
        if (added > 0 || !imported.equals(state.imported())) save(new State(List.copyOf(games), account, state.lastSync(), imported));
        return added;
    }

    synchronized Game add(Integer appId, String title, GameMetadata metadata) throws IOException {
        return add(appId, title, metadata, null);
    }

    synchronized Game add(Integer appId, String title, GameMetadata metadata, ManualSettings settings) throws IOException {
        if (appId != null && state.games().stream().anyMatch(game -> appId.equals(game.appId())))
            throw SteamClient.problem(409, "This game is already in your library.");
        Game game = new Game(UUID.randomUUID(), appId, title, null, metadata, null, null, null, settings);
        List<Game> games = new ArrayList<>(state.games());
        games.add(game);
        save(new State(List.copyOf(games), state.steamId(), state.lastSync(), state.imported()));
        return game;
    }

    synchronized Game find(UUID id) {
        return state.games().stream().filter(game -> game.id().equals(id)).findFirst()
                .orElseThrow(() -> SteamClient.problem(404, "Game is not in the library."));
    }

    synchronized Game metadata(UUID id, GameMetadata metadata) throws IOException {
        Game old = find(id);
        if (metadata.icon() == null && old.art().icon() != null)
            metadata = new GameMetadata(metadata.type(), metadata.parent(), metadata.developer(), metadata.released(),
                    metadata.header(), metadata.capsule(), old.art().icon(), metadata.fetchedAt());
        Game next = new Game(id, old.appId(), old.title(), old.progress(), metadata, old.lastSync(), old.attemptedAt(), old.syncError(), old.settings());
        replace(next);
        return next;
    }

    synchronized boolean synced(UUID id, String account, SteamAchievements.Result result, String error) throws IOException {
        if (!java.util.Objects.equals(account, state.steamId())) return false;
        Game old = state.games().stream().filter(g -> g.id().equals(id)).findFirst().orElse(null);
        if (old == null) return false;
        var art = old.art();
        if (result != null && result.icon() != null)
            art = new GameMetadata(art.type(), art.parent(), art.developer(), art.released(), art.header(),
                    art.capsule(), result.icon(), art.fetchedAt());
        Instant now = Instant.now();
        var next = new Game(id, old.appId(), old.title(), result == null ? old.progress() : result.progress(), art,
                result == null ? old.lastSync() : now, now, error, old.settings());
        List<Game> games = state.games().stream().map(game -> game.id().equals(id) ? next : game).toList();
        save(new State(games, account, result == null ? state.lastSync() : now, state.imported()));
        return true;
    }

    synchronized Game manualProgress(UUID id, List<Achievement> achievements) throws IOException {
        Game old = find(id);
        if (old.appId() != null) throw SteamClient.problem(409, "This game's progress comes from Steam.");
        Game next = new Game(id, null, old.title(), List.copyOf(achievements), old.metadata(), null, null, null, old.settings());
        replace(next);
        return next;
    }

    synchronized Game manualSettings(UUID id, ManualSettings settings) throws IOException {
        Game old = find(id);
        if (old.appId() != null) throw SteamClient.problem(409, "This game's progress comes from Steam.");
        Game next = new Game(id, null, old.title(), old.progress(), old.metadata(), null, null, null, settings);
        replace(next);
        return next;
    }

    private void replace(Game next) throws IOException {
        List<Game> games = state.games().stream().map(game -> game.id().equals(next.id()) ? next : game).toList();
        save(new State(games, state.steamId(), state.lastSync(), state.imported()));
    }

    synchronized boolean remove(UUID id) throws IOException {
        List<Game> remaining = state.games().stream().filter(game -> !game.id().equals(id)).toList();
        if (remaining.size() == state.games().size()) return false;
        Set<UUID> imported = new HashSet<>(state.imported());
        imported.remove(id);
        save(new State(remaining, state.steamId(), state.lastSync(), imported));
        return true;
    }

    private void save(State next) throws IOException {
        if (dataFile == null) {
            state = next;
            return;
        }
        Path directory = dataFile.getParent();
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "library-", ".tmp");
        try {
            json.writeValue(temporary.toFile(), next);
            Files.move(temporary, dataFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            state = next;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
