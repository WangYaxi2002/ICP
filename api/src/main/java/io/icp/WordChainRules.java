package io.icp;

import static io.icp.WordGameSupport.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class WordChainRules implements GameRules {
    private static final String CLUES = "CLUE_ENTRY";
    private static final String WRITING = "WRITING";
    private static final String REVEAL = "SENTENCE_REVEAL";
    private static final int WRITING_SECONDS = 180;

    @Override
    public String key() {
        return "WORD_CHAIN";
    }

    @Override
    public int minPlayers() {
        return 2;
    }

    @Override
    public int maxPlayers() {
        return 2;
    }

    @Override
    public void start(GameRound g) {
        var scores = new LinkedHashMap<String, Integer>();
        g.players().forEach(p -> scores.put(p, 0));
        g.data().put("scores", scores);
        begin(g);
    }

    private void begin(GameRound g) {
        next(g);
        g.data().put("characters", new LinkedHashMap<String, String>());
        g.data().put("sentences", new LinkedHashMap<String, String>());
        g.data().put("participants", new ArrayList<>(g.players()));
        g.data().put("likes", new LinkedHashMap<String, List<String>>());
        g.data().remove("spotlight");
        g.data().remove("writingEndsAt");
        g.data().put("cluesPublic", false);
        g.data().put("sentencesPublic", false);
        g.transition(CLUES, 0);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> scores(GameRound g) {
        return (Map<String, Integer>) g.data().get("scores");
    }

    @SuppressWarnings("unchecked")
    private Map<String, List<String>> likes(GameRound g) {
        return (Map<String, List<String>>) g.data().get("likes");
    }

    private boolean canReveal(GameRound g, String actor) {
        return present(g, actor) && (activePlayers(g).contains(actor) || moderator(g, actor));
    }

    private boolean enrollable(GameRound g) {
        return CLUES.equals(g.phase()) || WRITING.equals(g.phase());
    }

    private boolean expired(GameRound g) {
        // WRITING clears its room deadline only after timing out without a sentence.
        return g.deadline() == null || !g.now().isBefore(g.deadline());
    }

    @Override
    public void act(GameRound g, String actor, String type, Map<String, Object> payload) {
        if (!present(g, actor)) throw forbidden();
        if ("FINISH_GAME".equals(type)) {
            if (!actor.equals(g.host())) throw forbidden();
            if (!"FINISHED".equals(g.phase())) {
                if (WRITING.equals(g.phase()) && !texts(g, "sentences").isEmpty())
                    revealSentences(g);
                finish(g);
            }
            return;
        }
        switch (type) {
            case "SUBMIT_CHAR" -> submitCharacter(g, actor, payload);
            case "JOIN_WRITING" -> {
                if (!enrollable(g)) throw conflict();
                if (WRITING.equals(g.phase()) && expired(g) && !texts(g, "sentences").isEmpty()) {
                    revealSentences(g);
                    return;
                }
                var participants = ids(g, "participants");
                if (!participants.contains(actor)) participants.add(actor);
            }
            case "SUBMIT_SENTENCE" -> submitSentence(g, actor, payload);
            case "REVEAL" -> {
                if (!canReveal(g, actor)) throw forbidden();
                if (!WRITING.equals(g.phase()) || texts(g, "sentences").isEmpty()) throw conflict();
                revealSentences(g);
            }
            case "LIKE" -> {
                String author = otherEntry(g, actor, payload);
                var voters = likes(g).computeIfAbsent(author, ignored -> new ArrayList<>());
                if (!voters.contains(actor)) {
                    voters.add(actor);
                    scores(g).merge(author, 1, Integer::sum);
                }
            }
            case "SPOTLIGHT" -> {
                if (!actor.equals(g.referee())) throw forbidden();
                String author = otherEntry(g, actor, payload);
                String previous = (String) g.data().put("spotlight", author);
                if (previous != null) scores(g).merge(previous, -3, Integer::sum);
                scores(g).merge(author, 3, Integer::sum);
            }
            case "NEXT_ROUND" -> {
                if (!canReveal(g, actor)) throw forbidden();
                if (!REVEAL.equals(g.phase()) || activePlayers(g).size() != 2) throw conflict();
                g.report(roundReport(g));
                begin(g);
            }
            default -> throw invalid();
        }
    }

    private void submitCharacter(GameRound g, String actor, Map<String, Object> payload) {
        if (!activePlayers(g).contains(actor)) throw forbidden();
        if (!CLUES.equals(g.phase())) throw conflict();
        String character = input(payload, "character", 1);
        if (!Character.isLetter(character.codePointAt(0))) throw invalid();
        var characters = texts(g, "characters");
        submitOnce(characters, actor, character);
        if (characters.keySet().containsAll(g.players())) {
            g.data().put("cluesPublic", true);
            g.transition(WRITING, WRITING_SECONDS);
        }
    }

    private void submitSentence(GameRound g, String actor, Map<String, Object> payload) {
        if (!WRITING.equals(g.phase())) throw conflict();
        var participants = ids(g, "participants");
        if (!participants.contains(actor)) throw forbidden();
        var sentences = texts(g, "sentences");
        if (expired(g) && !sentences.isEmpty()) {
            // The deadline is authoritative even when a scheduler is briefly delayed.
            revealSentences(g);
            return;
        }
        String sentence = input(payload, "sentence", 500);
        String first = texts(g, "characters").get(g.players().getFirst());
        String last = texts(g, "characters").get(g.players().getLast());
        if (!fits(sentence, first, last))
            throw new ApiException(HttpStatus.BAD_REQUEST, "SENTENCE_ENDPOINTS");
        boolean fresh = !sentences.containsKey(actor);
        submitOnce(sentences, actor, sentence);
        if (fresh) scores(g).merge(actor, 1, Integer::sum);
        if (expired(g) || sentences.keySet().containsAll(participants)) revealSentences(g);
    }

    static boolean fits(String sentence, String first, String last) {
        int[] boundaries =
                sentence.codePoints()
                        .filter(c -> !Character.isWhitespace(c) && !punctuation(c))
                        .toArray();
        if (boundaries.length < 2) return false;
        int a = first.codePointAt(0), b = last.codePointAt(0);
        int start = boundaries[0], end = boundaries[boundaries.length - 1];
        return (start == a && end == b) || (start == b && end == a);
    }

    private static boolean punctuation(int c) {
        return switch (Character.getType(c)) {
            case Character.CONNECTOR_PUNCTUATION,
                    Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION ->
                    true;
            default -> false;
        };
    }

    private String otherEntry(GameRound g, String actor, Map<String, Object> payload) {
        if (!REVEAL.equals(g.phase())) throw conflict();
        String author = input(payload, "authorId", 100);
        if (author.equals(actor)) throw forbidden();
        if (!texts(g, "sentences").containsKey(author)) throw invalid();
        return author;
    }

    private void revealSentences(GameRound g) {
        g.data().put("sentencesPublic", true);
        g.transition(REVEAL, 0);
    }

    private List<Map<String, String>> clues(GameRound g) {
        return Boolean.TRUE.equals(g.data().get("cluesPublic"))
                ? reveal(texts(g, "characters"), g.players(), "character")
                : List.of();
    }

    private List<Map<String, Object>> entries(GameRound g, String viewer) {
        if (!Boolean.TRUE.equals(g.data().get("sentencesPublic"))) return List.of();
        var records = new ArrayList<Map<String, Object>>();
        var sentences = texts(g, "sentences");
        for (String id : ids(g, "participants")) {
            if (!sentences.containsKey(id)) continue;
            var voters = likes(g).getOrDefault(id, List.of());
            var entry = new LinkedHashMap<String, Object>();
            entry.put("authorId", id);
            entry.put("sentence", sentences.get(id));
            entry.put("likes", voters.size());
            if (viewer != null) entry.put("likedByMe", voters.contains(viewer));
            entry.put("spotlight", id.equals(g.data().get("spotlight")));
            records.add(entry);
        }
        return records;
    }

    private Map<String, Object> roundReport(GameRound g) {
        var report = new LinkedHashMap<String, Object>();
        report.put("game", key());
        report.put("round", round(g));
        report.put("clues", clues(g));
        report.put("entries", entries(g, null));
        report.put("scores", new LinkedHashMap<>(scores(g)));
        return report;
    }

    private void finish(GameRound g) {
        var report = roundReport(g);
        report.put("result", "ENDED");
        g.data().put("report", report);
        g.finish();
    }

    @Override
    public void tick(GameRound g) {
        if (WRITING.equals(g.phase()) && expired(g) && !texts(g, "sentences").isEmpty())
            revealSentences(g);
    }

    @Override
    public void timeout(GameRound g) {
        if (!WRITING.equals(g.phase()) || !expired(g)) return;
        if (!texts(g, "sentences").isEmpty()) revealSentences(g);
        else if (g.deadline() != null) g.transition(WRITING, 0);
    }

    @Override
    public void leave(GameRound g, String actor) {
        if ("FINISHED".equals(g.phase())) return;
        if (g.members().isEmpty()) {
            if (WRITING.equals(g.phase()) && !texts(g, "sentences").isEmpty()) revealSentences(g);
            finish(g);
            return;
        }
        if (CLUES.equals(g.phase())
                && g.players().contains(actor)
                && !texts(g, "characters").containsKey(actor)) {
            finish(g);
            return;
        }
        if (!enrollable(g)) return;
        var sentences = texts(g, "sentences");
        var participants = ids(g, "participants");
        if (!sentences.containsKey(actor)) participants.remove(actor);
        if (WRITING.equals(g.phase())) {
            if (participants.isEmpty()) finish(g);
            else if (!sentences.isEmpty() && sentences.keySet().containsAll(participants))
                revealSentences(g);
        }
    }

    @Override
    public Map<String, Object> view(GameRound g, String viewer) {
        var result = WordGameSupport.view(g);
        var characters = texts(g, "characters");
        var sentences = texts(g, "sentences");
        var participants = ids(g, "participants");
        result.put("writers", g.players());
        result.put("participants", List.copyOf(participants));
        result.put("clueSubmitted", List.copyOf(characters.keySet()));
        result.put("sentenceSubmitted", List.copyOf(sentences.keySet()));
        result.put("myCharacter", viewer == null ? null : characters.get(viewer));
        result.put("mySentence", viewer == null ? null : sentences.get(viewer));
        result.put("clues", clues(g));
        result.put("entries", entries(g, viewer));
        result.put("scores", new LinkedHashMap<>(scores(g)));
        result.put("spotlight", g.data().get("spotlight"));
        var allowed = new ArrayList<String>();
        if (present(g, viewer) && !"FINISHED".equals(g.phase())) {
            if (enrollable(g) && !participants.contains(viewer)) allowed.add("JOIN_WRITING");
            if (CLUES.equals(g.phase())
                    && activePlayers(g).contains(viewer)
                    && !characters.containsKey(viewer)) allowed.add("SUBMIT_CHAR");
            if (WRITING.equals(g.phase())) {
                if (participants.contains(viewer) && !sentences.containsKey(viewer))
                    allowed.add("SUBMIT_SENTENCE");
                if (!sentences.isEmpty() && canReveal(g, viewer)) allowed.add("REVEAL");
            }
            if (REVEAL.equals(g.phase())) {
                boolean hasOther = sentences.keySet().stream().anyMatch(id -> !id.equals(viewer));
                if (hasOther) {
                    allowed.add("LIKE");
                    if (viewer.equals(g.referee())) allowed.add("SPOTLIGHT");
                }
                if (canReveal(g, viewer) && activePlayers(g).size() == 2) allowed.add("NEXT_ROUND");
            }
            if (viewer.equals(g.host())) allowed.add("FINISH_GAME");
        }
        result.put("allowed", allowed);
        return result;
    }
}
