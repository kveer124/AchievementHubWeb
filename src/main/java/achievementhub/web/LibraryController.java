package achievementhub.web;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/games")
class LibraryController {
    record GameView(UUID id, String title, Double completion, GameMetadata metadata, java.time.Instant lastSync, String syncError, boolean manual, Library.ManualSettings settings) {
        GameView(Library.Game game) {
            this(game.id(), game.title(), game.completion(), game.art(), game.lastSync(), game.syncError(), game.appId() == null, game.settings());
        }
    }

    record GameDetail(UUID id, String title, Double completion, List<Library.Achievement> achievements, GameMetadata metadata, java.time.Instant lastSync, String syncError, boolean manual, Library.ManualSettings settings) {
        GameDetail(Library.Game game) {
            this(game.id(), game.title(), game.completion(), game.progress(), game.art(), game.lastSync(), game.syncError(), game.appId() == null, game.settings());
        }
    }

    private final VisitorLibraries libraries;

    private final SteamCatalog catalog;

    private final ProgressSync sync;
    LibraryController(VisitorLibraries libraries, SteamCatalog catalog, ProgressSync sync) {
        this.catalog = catalog;
        this.sync = sync;
        this.libraries = libraries;
    }

    @GetMapping
    List<GameView> list(@RequestParam(defaultValue = "insertion") String sort) {
        var games = libraries.current().games().stream().map(GameView::new);
        return switch (sort) {
            case "insertion" -> games.toList();
            case "highest" -> games.sorted(Comparator.comparing(GameView::completion,
                    Comparator.nullsLast(Comparator.reverseOrder()))).toList();
            case "lowest" -> games.sorted(Comparator.comparing(GameView::completion,
                    Comparator.nullsLast(Comparator.naturalOrder()))).toList();
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown library sort");
        };
    }

    @GetMapping("/{id}")
    GameDetail detail(@PathVariable UUID id) throws IOException {
        var library = libraries.current();
        try {
            refreshArtwork(library, library.find(id));
        } catch (ResponseStatusException unavailable) {
            // Keep the saved artwork when Steam is unavailable.
        }
        sync.one(id, false);
        return new GameDetail(library.find(id));
    }

    @GetMapping("/{id}/artwork")
    GameMetadata artwork(@PathVariable UUID id) throws IOException {
        var library = libraries.current();
        return refreshArtwork(library, library.find(id));
    }

    private GameMetadata refreshArtwork(Library library, Library.Game game) throws IOException {
        var art = game.art();
        if (game.appId() == null || (art.fetchedAt() != null &&
                art.fetchedAt().isAfter(java.time.Instant.now().minus(java.time.Duration.ofDays(1))))) {
            return art;
        }
        var metadata = catalog.metadata(game.appId(), art.capsule());
        return metadata.fetchedAt() == null ? art : library.metadata(game.id(), metadata).art();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID id) throws IOException {
        if (!libraries.current().remove(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Game is not in the library");
        }
    }
}
