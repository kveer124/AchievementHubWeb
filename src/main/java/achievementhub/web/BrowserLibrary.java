package achievementhub.web;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/browser-library")
class BrowserLibrary {
    record Checkmark(String name, boolean unlocked) {}
    record SavedGame(UUID id, Integer appId, String title, Library.ManualSettings settings, List<Checkmark> checklist) {}

    private final VisitorLibraries libraries;

    BrowserLibrary(VisitorLibraries libraries) {
        this.libraries = libraries;
    }

    @GetMapping
    List<SavedGame> snapshot() {
        return visitorLibrary().browserGames();
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@RequestBody List<SavedGame> games) throws IOException {
        var library = visitorLibrary();
        if (games.size() > 5000 || games.stream().anyMatch(BrowserLibrary::invalid)) {
            throw SteamClient.problem(400, "Could not restore the browser's saved games.");
        }
        library.restoreBrowserGames(games);
    }

    private Library visitorLibrary() {
        if (!libraries.enabled()) throw SteamClient.problem(404, "Browser saving is available in visitor mode.");
        return libraries.current();
    }

    private static boolean invalid(SavedGame game) {
        return game == null || game.id() == null || invalidTitle(game.title(), 300)
                || (game.appId() != null && game.appId() <= 0)
                || (game.checklist() != null && (game.checklist().size() > 5000 ||
                    game.checklist().stream().anyMatch(row -> row == null || invalidTitle(row.name(), 300))));
    }

    private static boolean invalidTitle(String title, int limit) {
        return title == null || title.isBlank() || title.length() > limit;
    }
}
