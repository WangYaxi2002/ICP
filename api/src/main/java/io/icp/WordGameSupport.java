package io.icp;

import org.springframework.http.HttpStatus;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Small shared operations on the JSON-compatible state stored by the room transaction. */
final class WordGameSupport {
    private WordGameSupport() {}

    static Map<String, Object> view(GameRound g) {
        var result = new LinkedHashMap<String, Object>();
        result.put("phase", g.phase());
        result.put("round", round(g));
        return result;
    }

    static int round(GameRound g) {
        return ((Number) g.data().getOrDefault("round", 0)).intValue();
    }

    static void next(GameRound g) {
        g.data().put("round", round(g) + 1);
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> texts(GameRound g, String key) {
        return (Map<String, String>) g.data().get(key);
    }

    @SuppressWarnings("unchecked")
    static List<String> ids(GameRound g, String key) {
        return (List<String>) g.data().get(key);
    }

    static List<String> activePlayers(GameRound g) {
        return g.players().stream().filter(p -> !g.departed().contains(p)).toList();
    }

    static boolean present(GameRound g, String actor) {
        return actor != null && g.members().contains(actor);
    }

    static boolean moderator(GameRound g, String actor) {
        return present(g, actor)
                && (Objects.equals(actor, g.host()) || Objects.equals(actor, g.referee()));
    }

    static String input(Map<String, Object> payload, String field, int limit) {
        if (!(payload.get(field) instanceof String value)) throw invalid();
        String result = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
        if (result.isBlank()
                || result.codePointCount(0, result.length()) > limit
                || result.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        return result;
    }

    static List<Map<String, String>> reveal(
            Map<String, String> texts, List<String> order, String field) {
        var list = new ArrayList<Map<String, String>>();
        for (String id : order) {
            if (texts.containsKey(id)) list.add(Map.of("playerId", id, field, texts.get(id)));
        }
        return list;
    }

    static void submitOnce(Map<String, String> entries, String actor, String text) {
        String previous = entries.putIfAbsent(actor, text);
        if (previous != null && !previous.equals(text)) throw conflict();
    }

    static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    static ApiException forbidden() {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN");
    }

    static ApiException conflict() {
        return new ApiException(HttpStatus.CONFLICT, "CONFLICT");
    }
}
