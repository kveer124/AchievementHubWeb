package achievementhub.web;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class CatalogController {
    private final VisitorLibraries libraries;
    private final SteamCatalog catalog;
    private final ProgressSync sync;
    CatalogController(VisitorLibraries libraries, SteamCatalog catalog, ProgressSync sync) {
        this.libraries = libraries;
        this.sync = sync;
        this.catalog = catalog;
    }

    @GetMapping("/search")
    List<SteamCatalog.Match> search(@RequestParam String q) { return catalog.search(q); }

    @GetMapping("/search/{choice}")
    GameMetadata preview(@PathVariable UUID choice) {
        var selected = catalog.choice(choice);
        return catalog.metadata(selected.appId(), selected.match().thumbnail());
    }

    record ProfileImport(int added) {}

    @PostMapping("/games/import-profile")
    ProfileImport importProfile(@RequestBody List<SteamAchievements.SteamGame> games) throws IOException {
        String account = libraries.current().snapshot().steamId();
        if (account == null) throw SteamClient.problem(409, "Link your Steam account before importing games.");
        if (games.isEmpty() || games.size() > 5000 || games.stream().anyMatch(game -> game == null ||
                game.appId() <= 0 || game.title() == null || game.title().isBlank() || game.title().length() > 300))
            throw SteamClient.problem(400, "The saved page did not contain a valid Steam game list.");
        return new ProfileImport(libraries.current().importSteamGames(account, games, libraries.enabled()));
    }

    record Addition(String title, UUID choice, Library.ManualSettings settings) {}
    @PostMapping("/games")
    LibraryController.GameView add(@RequestBody Addition input) throws IOException {
        Library.Game game;
        if (input.choice() != null) {
            var selected = catalog.choice(input.choice());
            GameMetadata metadata;
            try { metadata = preview(input.choice()); }
            catch (org.springframework.web.server.ResponseStatusException unavailable) {
                metadata = GameMetadata.fallback(selected.appId(), selected.match().thumbnail());
            }
            game = libraries.current().add(selected.appId(), selected.match().title(), metadata);
        } else {
            if (input.title() == null || input.title().isBlank() || input.title().length() > 150)
                throw SteamClient.problem(400, "Enter a game title.");
            game = libraries.current().add(null, input.title().strip(), null, input.settings());
        }
        sync.one(game.id(), false);
        return new LibraryController.GameView(libraries.current().find(game.id()));
    }
}
