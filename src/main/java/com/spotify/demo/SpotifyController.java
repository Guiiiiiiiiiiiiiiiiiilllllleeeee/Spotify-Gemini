package com.spotify.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.annotation.RegisteredOAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.client.RestTemplate;

import jakarta.servlet.http.HttpSession;
import java.util.*;

@Controller
public class SpotifyController {

    private final RestTemplate rest = new RestTemplate();
    private final ObjectMapper mapper = new ObjectMapper();
    private final GeminiService gemini;

    public SpotifyController(GeminiService gemini) {
        this.gemini = gemini;
    }

    @GetMapping("/")
    public String dashboard(@AuthenticationPrincipal OAuth2User user,
                            @RegisteredOAuth2AuthorizedClient("spotify") OAuth2AuthorizedClient client,
                            Model model,
                            HttpSession session) {

        String token = client.getAccessToken().getTokenValue();

        // ── Perfil: leer directo de la API de Spotify ─────────────
        // Evitamos usar user.getAttribute() porque Spring Security 7
        // puede deserializar los valores como char[] en lugar de String
        String userId = user.getName(); // getName() siempre devuelve String
        JsonNode profile = fetchJson(token, "https://api.spotify.com/v1/me");

        String name = profile.path("display_name").asText("");
        if (name.isBlank()) name = userId;
        model.addAttribute("userName", name);

        String avatar = "";
        JsonNode profileImgs = profile.path("images");
        if (profileImgs.isArray() && !profileImgs.isEmpty()) {
            avatar = profileImgs.get(0).path("url").asText("");
        }
        model.addAttribute("avatarUrl", avatar);

        // ── Top artistas ──────────────────────────────────────────
        JsonNode artistsNode = fetchItems(token,
                "https://api.spotify.com/v1/me/top/artists?time_range=short_term&limit=8");
        model.addAttribute("topArtists", artistsNode);

        // ── Top canciones ─────────────────────────────────────────
        JsonNode tracksNode = fetchItems(token,
                "https://api.spotify.com/v1/me/top/tracks?time_range=short_term&limit=8");
        model.addAttribute("topTracks", tracksNode);

        // ── Reproducidas recientemente ────────────────────────────
        JsonNode recentRaw = fetchRecentTracks(token);
        // Añadir durationFormatted a cada track para evitar operaciones en Thymeleaf
        com.fasterxml.jackson.databind.node.ArrayNode recentNode = mapper.createArrayNode();
        for (JsonNode t : recentRaw) {
            com.fasterxml.jackson.databind.node.ObjectNode track =
                    (com.fasterxml.jackson.databind.node.ObjectNode) mapper.valueToTree(t);
            long ms = t.path("duration_ms").asLong(0);
            String fmt = ms > 0
                    ? (ms / 60000) + ":" + String.format("%02d", (ms % 60000) / 1000)
                    : "";
            track.put("durationFormatted", fmt);
            recentNode.add(track);
        }
        model.addAttribute("recentTracks", recentNode);

        // ── Álbumes únicos de las top canciones ───────────────────
        Map<String, JsonNode> albumMap = new LinkedHashMap<>();
        for (JsonNode t : tracksNode) {
            JsonNode album = t.path("album");
            String id = album.path("id").asText("");
            if (!id.isBlank()) albumMap.putIfAbsent(id, album);
        }
        List<JsonNode> albums = new ArrayList<>(albumMap.values());
        if (albums.size() > 6) albums = albums.subList(0, 6);
        model.addAttribute("topAlbums", albums);

        // ── Géneros ───────────────────────────────────────────────
        Map<String, Long> genreMap = new LinkedHashMap<>();
        for (JsonNode artist : artistsNode) {
            for (JsonNode g : artist.path("genres")) {
                String genre = g.asText();
                genreMap.merge(genre, 1L, Long::sum);
            }
        }
        List<Map<String, Object>> topGenres = genreMap.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(8)
                .map(e -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("name", e.getKey());
                    m.put("count", e.getValue());
                    return m;
                })
                .toList();
        model.addAttribute("topGenres", topGenres);

        // ── Popularidad media de top canciones ────────────────────
        double avgPopularity = 0;
        long totalDurationMs = 0;
        int trackCount = 0;
        List<Map<String, Object>> trackPopularities = new ArrayList<>();
        for (JsonNode t : tracksNode) {
            int pop = t.path("popularity").asInt(0);
            long durMs = t.path("duration_ms").asLong(0);
            avgPopularity += pop;
            totalDurationMs += durMs;
            trackCount++;
            Map<String, Object> tp = new HashMap<>();
            tp.put("name", t.path("name").asText());
            tp.put("popularity", pop);
            trackPopularities.add(tp);
        }
        if (trackCount > 0) avgPopularity = avgPopularity / trackCount;
        long avgDurationSec = trackCount > 0 ? (totalDurationMs / trackCount) / 1000 : 0;
        String avgDurationFmt = avgDurationSec > 0
                ? (avgDurationSec / 60) + ":" + String.format("%02d", avgDurationSec % 60)
                : "—";

        model.addAttribute("avgPopularity", (int) Math.round(avgPopularity));
        model.addAttribute("avgDuration", avgDurationFmt);
        model.addAttribute("trackPopularities", trackPopularities);

        // ── Análisis IA con Gemini ────────────────────────────────
        // Usar sesión para no llamar a Gemini en cada recarga de página
        String sessionKey = "geminiAnalysis_" + userId;
        String aiAnalysis = (String) session.getAttribute(sessionKey);
        if (aiAnalysis == null) {
            aiAnalysis = gemini.analyzeProfile(userId, name, artistsNode, tracksNode, topGenres);
            // Solo cachear en sesión si no es un mensaje de error
            if (!aiAnalysis.contains("⏳") && !aiAnalysis.contains("⚠️")) {
                session.setAttribute(sessionKey, aiAnalysis);
            }
        }
        model.addAttribute("aiAnalysis", aiAnalysis);

        return "dashboard";
    }

    // ── Helpers ───────────────────────────────────────────────────

    private JsonNode fetchJson(String token, String url) {
        try {
            ResponseEntity<String> resp = rest.exchange(
                    url, HttpMethod.GET, bearerEntity(token), String.class);
            return mapper.readTree(resp.getBody());
        } catch (Exception ignored) {}
        return mapper.createObjectNode();
    }

    private JsonNode fetchItems(String token, String url) {
        try {
            ResponseEntity<String> resp = rest.exchange(
                    url, HttpMethod.GET, bearerEntity(token), String.class);
            JsonNode root = mapper.readTree(resp.getBody());
            return root.path("items");
        } catch (Exception ignored) {}
        return mapper.createArrayNode();
    }

    private JsonNode fetchRecentTracks(String token) {
        try {
            ResponseEntity<String> resp = rest.exchange(
                    "https://api.spotify.com/v1/me/player/recently-played?limit=6",
                    HttpMethod.GET, bearerEntity(token), String.class);
            JsonNode root = mapper.readTree(resp.getBody());
            com.fasterxml.jackson.databind.node.ArrayNode result = mapper.createArrayNode();
            for (JsonNode item : root.path("items")) {
                JsonNode track = item.path("track");
                if (track.isObject()) result.add(track);
            }
            return result;
        } catch (Exception ignored) {}
        return mapper.createArrayNode();
    }

    private HttpEntity<Void> bearerEntity(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return new HttpEntity<>(h);
    }
}
