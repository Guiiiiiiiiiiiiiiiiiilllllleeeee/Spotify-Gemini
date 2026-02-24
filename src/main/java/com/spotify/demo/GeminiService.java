package com.spotify.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import jakarta.annotation.PostConstruct;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class GeminiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiService.class);

    // gemini-2.5-flash: modelo más reciente disponible para nuevos usuarios
    private static final String GEMINI_URL =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=";

    // Caché: userId -> {result, timestamp}
    private record CacheEntry(String result, Instant createdAt) {}
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private static final long CACHE_MINUTES = 30;

    // Lock por usuario para evitar llamadas duplicadas concurrentes
    private final Map<String, ReentrantLock> userLocks = new ConcurrentHashMap<>();

    @Value("${gemini.apikey}")
    private String apiKey;

    private final RestTemplate rest = new RestTemplate();
    private final ObjectMapper om = new ObjectMapper();

    @PostConstruct
    public void init() {
        log.info(">>> Gemini API key cargada: {}", apiKey);
        cache.clear(); // Limpiar caché al arrancar para evitar respuestas antiguas
    }

    public String analyzeProfile(String userId,
                                  String userName,
                                  JsonNode topArtists,
                                  JsonNode topTracks,
                                  List<Map<String, Object>> topGenres) {

        // Comprobar caché antes de adquirir el lock
        CacheEntry cached = cache.get(userId);
        if (cached != null &&
            Instant.now().isBefore(cached.createdAt().plusSeconds(CACHE_MINUTES * 60))) {
            log.info("Respuesta Gemini desde caché para usuario: {}", userId);
            return cached.result();
        }

        // Lock por usuario: si hay otra petición en vuelo para el mismo userId, esperamos
        ReentrantLock lock = userLocks.computeIfAbsent(userId, k -> new ReentrantLock());
        lock.lock();
        try {
            // Volver a comprobar caché tras adquirir el lock (puede que otra petición ya la rellenó)
            cached = cache.get(userId);
            if (cached != null &&
                Instant.now().isBefore(cached.createdAt().plusSeconds(CACHE_MINUTES * 60))) {
                log.info("Respuesta Gemini desde caché (post-lock) para usuario: {}", userId);
                return cached.result();
            }

            return callGeminiApi(userId, userName, topArtists, topTracks, topGenres);
        } finally {
            lock.unlock();
        }
    }

    private String callGeminiApi(String userId,
                                  String userName,
                                  JsonNode topArtists,
                                  JsonNode topTracks,
                                  List<Map<String, Object>> topGenres) {

        String prompt = buildPrompt(userName, topArtists, topTracks, topGenres);

        Map<String, Object> body = Map.of(
            "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
            "generationConfig", Map.of(
                "maxOutputTokens", 1500,
                "temperature", 0.8
            )
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        try {
            log.info("Llamando a Gemini API para usuario: {}", userId);
            ResponseEntity<String> response = rest.exchange(
                    GEMINI_URL + apiKey,
                    HttpMethod.POST,
                    new HttpEntity<>(body, headers),
                    String.class
            );
            log.info("Respuesta Gemini status: {}", response.getStatusCode());
            JsonNode root = om.readTree(response.getBody());
            String result = extractTextFromNode(root);
            // Solo cachear respuestas exitosas
            if (!result.contains("⏳") && !result.contains("⚠️")) {
                cache.put(userId, new CacheEntry(result, Instant.now()));
            }
            return result;
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            log.error("Error HTTP de Gemini: {} - {}", e.getStatusCode(), e.getResponseBodyAsString());
            // Limpiar caché para que el próximo intento vuelva a llamar
            cache.remove(userId);
            if (e.getStatusCode().value() == 429) {
                return "<em>⏳ Límite de la API de IA alcanzado. Recarga la página en unos minutos.</em>";
            }
            return "<em>⚠️ Error de la API de IA (" + e.getStatusCode().value() + ").</em>";
        } catch (Exception e) {
            log.error("Excepción al llamar a Gemini: {}", e.getMessage(), e);
            cache.remove(userId);
            String msg = e.getMessage();
            if (msg != null && msg.contains("429")) {
                return "<em>⏳ Límite de la API de IA alcanzado. Recarga la página en unos minutos.</em>";
            }
            return "<em>⚠️ No se pudo obtener el análisis de IA.</em>";
        }
    }

    private String extractTextFromNode(JsonNode root) {
        if (root == null) return "<em>Sin respuesta de IA.</em>";
        try {
            JsonNode candidate = root.path("candidates").get(0);

            // Loguear finish_reason para detectar truncado
            String finishReason = candidate.path("finishReason").asText("UNKNOWN");
            log.info("Gemini finishReason: {}", finishReason);
            if ("MAX_TOKENS".equals(finishReason)) {
                log.warn("Respuesta de Gemini truncada por MAX_TOKENS");
            }

            // Concatenar TODOS los parts (Gemini 2.5 puede devolver varios)
            JsonNode parts = candidate.path("content").path("parts");
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : parts) {
                String t = part.path("text").asText("");
                if (!t.isBlank()) sb.append(t);
            }
            String text = sb.toString().trim();
            if (text.isBlank()) return "<em>Respuesta vacía de IA.</em>";
            return markdownToHtml(text);
        } catch (Exception e) {
            log.error("Error extrayendo texto de Gemini: {}", e.getMessage());
            return "<em>Error al procesar la respuesta de IA.</em>";
        }
    }

    private String buildPrompt(String userName,
                                JsonNode artists,
                                JsonNode tracks,
                                List<Map<String, Object>> genres) {
        StringBuilder sb = new StringBuilder();
        sb.append("Analiza el perfil musical de ").append(userName).append(" (último mes en Spotify).\n");

        sb.append("Artistas: ");
        int i = 0;
        for (JsonNode a : artists) {
            if (i++ > 0) sb.append(", ");
            sb.append(a.path("name").asText());
            JsonNode g = a.path("genres");
            if (g.isArray() && !g.isEmpty()) sb.append("(").append(g.get(0).asText()).append(")");
            if (i >= 6) break;
        }

        sb.append("\nCanciones top: ");
        i = 0;
        for (JsonNode t : tracks) {
            if (i++ > 0) sb.append(", ");
            sb.append(t.path("name").asText());
            JsonNode ar = t.path("artists");
            if (ar.isArray() && !ar.isEmpty()) sb.append("(").append(ar.get(0).path("name").asText()).append(")");
            if (i >= 5) break;
        }

        sb.append("\nGéneros: ");
        for (int j = 0; j < Math.min(genres.size(), 5); j++) {
            if (j > 0) sb.append(", ");
            sb.append(genres.get(j).get("name"));
        }

        sb.append("\n\nIMPORTANTE: Responde DIRECTAMENTE con el análisis, sin frases introductorias como '¡Claro!' o 'Aquí va'. ");
        sb.append("Usa español informal con emojis. Estructura exacta:\n");
        sb.append("\n🎭 **Personalidad musical:** (2 frases describiendo su estilo)");
        sb.append("\n⚡ **Mood dominante:** (1 frase)");
        sb.append("\n🔍 **Curiosidad:** (1 dato curioso sobre sus gustos)");
        sb.append("\n🎵 **Te recomendamos:** Artista1, Artista2, Artista3 (no deben estar en su lista)");

        return sb.toString();
    }

    private String markdownToHtml(String text) {
        if (text == null) return "";
        return text
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replaceAll("\\*\\*(.+?)\\*\\*", "<strong>$1</strong>")
                .replaceAll("\\*(.+?)\\*", "<em>$1</em>")
                .replaceAll("#{1,3} (.+)", "<strong>$1</strong>")
                .replace("\n", "<br/>");
    }
}
