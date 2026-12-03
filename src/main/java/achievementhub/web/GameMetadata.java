package achievementhub.web;

import java.util.ArrayList;
import java.util.List;
import java.time.Instant;

record GameMetadata(String type, String parent, String developer, String released,
                    String header, String capsule, String icon, Instant fetchedAt) {
    static GameMetadata fallback(Integer appId, String thumbnail) {
        String header = appId == null ? null : "https://cdn.akamai.steamstatic.com/steam/apps/" + appId + "/header.jpg";
        return new GameMetadata(appId == null ? "manual" : "app", null, null, null,
                header, thumbnail, null, null);
    }

    public List<String> getArtwork() {
        List<String> urls = new ArrayList<>();
        for (String url : new String[]{header, capsule, icon})
            if (url != null && !url.isBlank() && !urls.contains(url)) urls.add(url);
        urls.add("/game-placeholder.png");
        return urls;
    }
}
