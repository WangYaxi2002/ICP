package io.icp;

import static io.icp.WordGameSupport.*;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class MindSyncRules implements GameRules {
    private static final String ENTRY = "WORD_ENTRY";
    private static final String REVEAL = "WORD_REVEAL";

    @Override
    public String key() {
        return "MIND_SYNC";
    }

    @Override
    public int minPlayers() {
        return 2;
    }

    @Override
    public int maxPlayers() {
        return 6;
    }

    @Override
    public void start(GameRound g) {
        g.data().put("previous", List.of());
        begin(g);
    }

    private void begin(GameRound g) {
        next(g);
        g.data().put("words", new LinkedHashMap<String, String>());
        g.data().put("votes", new ArrayList<String>());
        g.data().remove("result");
        g.data().remove("finalWord");
        g.data().put("revealed", false);
        g.transition(ENTRY, 0);
    }

    @Override
    public void act(GameRound g, String actor, String type, Map<String, Object> payload) {
        if (!present(g, actor)) throw forbidden();
        if ("FINISH_GAME".equals(type)) {
            if (!actor.equals(g.host())) throw forbidden();
            if (!"FINISHED".equals(g.phase())) finish(g, "ENDED");
            return;
        }
        if (!activePlayers(g).contains(actor)) throw forbidden();
        switch (type) {
            case "SUBMIT_WORD" -> {
                if (!ENTRY.equals(g.phase())) throw conflict();
                submitOnce(texts(g, "words"), actor, input(payload, "word", 48));
                checkSubmissions(g);
            }
            case "AGREE" -> {
                if (!REVEAL.equals(g.phase())) throw conflict();
                if (!g.online().contains(actor)) throw forbidden();
                var votes = ids(g, "votes");
                if (!votes.contains(actor)) votes.add(actor);
                checkVotes(g);
            }
            case "NEXT_ROUND" -> {
                if (!REVEAL.equals(g.phase())) throw conflict();
                if (checkVotes(g)) return;
                if (activePlayers(g).size() < 2) {
                    finish(g, "ENDED");
                    return;
                }
                g.data().put("previous", entries(g));
                begin(g);
            }
            default -> throw invalid();
        }
    }

    private void checkSubmissions(GameRound g) {
        var words = texts(g, "words");
        var active = activePlayers(g);
        if (words.size() < 2 && active.size() < 2) {
            finish(g, "ENDED");
            return;
        }
        if (words.size() < 2 || !words.keySet().containsAll(active)) return;
        g.data().put("revealed", true);
        if (words.values().stream().distinct().count() == 1) finish(g, "EXACT");
        else g.transition(REVEAL, 0);
    }

    private List<String> online(GameRound g) {
        return activePlayers(g).stream().filter(g.online()::contains).toList();
    }

    private boolean checkVotes(GameRound g) {
        var online = online(g);
        long votes = ids(g, "votes").stream().filter(online::contains).count();
        if (votes * 2 <= online.size()) return false;
        finish(g, "VOTED");
        return true;
    }

    private List<Map<String, String>> entries(GameRound g) {
        return Boolean.TRUE.equals(g.data().get("revealed"))
                ? reveal(texts(g, "words"), g.players(), "word")
                : List.of();
    }

    private void finish(GameRound g, String reason) {
        var words = entries(g);
        g.data().put("result", reason);
        var report = new LinkedHashMap<String, Object>();
        report.put("game", key());
        report.put("round", round(g));
        report.put("result", reason);
        report.put("words", words);
        if (!"ENDED".equals(reason) && !words.isEmpty()) {
            String finalWord = words.getFirst().get("word");
            g.data().put("finalWord", finalWord);
            report.put("finalWord", finalWord);
        }
        g.data().put("report", report);
        g.finish();
    }

    @Override
    public void tick(GameRound g) {
        if (REVEAL.equals(g.phase())) checkVotes(g);
    }

    @Override
    public void timeout(GameRound g) {
        tick(g);
    }

    @Override
    public void leave(GameRound g, String actor) {
        if ("FINISHED".equals(g.phase())) return;
        if (g.members().isEmpty()) {
            finish(g, "ENDED");
            return;
        }
        if (ENTRY.equals(g.phase())) checkSubmissions(g);
        else if (REVEAL.equals(g.phase()) && !checkVotes(g) && activePlayers(g).size() < 2)
            finish(g, "ENDED");
    }

    @Override
    public Map<String, Object> view(GameRound g, String viewer) {
        var result = WordGameSupport.view(g);
        var online = online(g);
        var words = texts(g, "words");
        result.put("players", g.players());
        result.put("submitted", List.copyOf(words.keySet()));
        result.put("myWord", viewer == null ? null : words.get(viewer));
        result.put("entries", entries(g));
        result.put("previous", g.data().get("previous"));
        result.put("votes", ids(g, "votes").stream().filter(online::contains).toList());
        result.put("onlinePlayers", online);
        result.put("votesNeeded", online.size() / 2 + 1);
        result.put("finalWord", g.data().get("finalWord"));
        result.put("result", g.data().get("result"));
        var allowed = new ArrayList<String>();
        if (present(g, viewer) && activePlayers(g).contains(viewer)) {
            if (ENTRY.equals(g.phase()) && !words.containsKey(viewer)) allowed.add("SUBMIT_WORD");
            if (REVEAL.equals(g.phase())) {
                if (online.contains(viewer) && !ids(g, "votes").contains(viewer))
                    allowed.add("AGREE");
                allowed.add("NEXT_ROUND");
            }
        }
        if (Objects.equals(viewer, g.host()) && present(g, viewer) && !"FINISHED".equals(g.phase()))
            allowed.add("FINISH_GAME");
        result.put("allowed", allowed);
        return result;
    }
}
