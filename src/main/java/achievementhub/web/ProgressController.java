package achievementhub.web;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class ProgressController {
    record ManualEntry(String name, boolean unlocked) {}
    private final VisitorLibraries libraries;
    private final ProgressSync sync;
    private final SteamAchievements achievements;

    ProgressController(VisitorLibraries libraries, ProgressSync sync, SteamAchievements achievements) {
        this.libraries = libraries;
        this.sync = sync;
        this.achievements = achievements;
    }

    @PostMapping(value="/sync", consumes="application/json")
    List<ProgressSync.Update> refresh() throws IOException {
        if (libraries.current().snapshot().steamId() == null) throw SteamClient.problem(409, "Link a Steam account to sync progress.");
        return sync.all(true);
    }

    @GetMapping("/games/{id}/catalog")
    List<SteamAchievements.Definition> catalog(@PathVariable UUID id) {
        var game = libraries.current().find(id);
        return game.appId() == null ? List.of() : achievements.definitions(game.appId());
    }

    @PutMapping("/games/{id}/manual-settings")
    LibraryController.GameDetail manualSettings(@PathVariable UUID id, @RequestBody Library.ManualSettings settings)
            throws IOException {
        return new LibraryController.GameDetail(libraries.current().manualSettings(id, settings));
    }

    @PutMapping("/games/{id}/achievements")
    LibraryController.GameDetail manual(@PathVariable UUID id, @RequestBody List<ManualEntry> entries) throws IOException {
        var progress = entries.stream().map(entry -> {
            if (entry == null || entry.name() == null || entry.name().isBlank())
                throw SteamClient.problem(400, "Enter an achievement name.");
            return new Library.Achievement(entry.name().strip(), entry.unlocked(), null, null);
        }).toList();
        return new LibraryController.GameDetail(libraries.current().manualProgress(id, progress));
    }
}
