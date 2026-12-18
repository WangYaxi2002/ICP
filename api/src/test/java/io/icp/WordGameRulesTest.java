package io.icp;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

class WordGameRulesTest {
    private static final Instant ZERO = Instant.parse("2026-01-01T00:00:00Z");
    private static final List<String> MEMBERS = List.of("a", "b", "c", "d", "host", "ref", "fan");
    private final MindSyncRules mind = new MindSyncRules();
    private final WordChainRules sentence = new WordChainRules();

    private GameRound room(GameRules game, List<String> players) {
        var lastSeen = new HashMap<String, Instant>();
        MEMBERS.forEach(p -> lastSeen.put(p, ZERO));
        var g =
                new GameRound(
                        players,
                        MEMBERS,
                        lastSeen,
                        Set.of(),
                        "host",
                        "ref",
                        Map.of(),
                        new LinkedHashMap<>(),
                        ZERO,
                        "LOBBY",
                        "LOBBY",
                        0,
                        null);
        game.start(g);
        return g;
    }

    private GameRound resume(GameRound g, Instant now, Set<String> online, Set<String> departed) {
        var lastSeen = new HashMap<String, Instant>();
        for (String p : MEMBERS) lastSeen.put(p, online.contains(p) ? now : now.minusSeconds(60));
        return new GameRound(
                g.players(),
                MEMBERS,
                lastSeen,
                departed,
                g.host(),
                g.referee(),
                g.settings(),
                g.data(),
                now,
                g.phase(),
                g.status(),
                g.phaseSeq(),
                g.deadline());
    }

    private void word(GameRound g, String player, String word) {
        mind.act(g, player, "SUBMIT_WORD", Map.of("word", word));
    }

    private void clue(GameRound g, String player, String letter) {
        sentence.act(g, player, "SUBMIT_CHAR", Map.of("character", letter));
    }

    private void submit(GameRound g, String player, String text) {
        sentence.act(g, player, "SUBMIT_SENTENCE", Map.of("sentence", text));
    }

    @Test
    void hiddenSubmissionsPreviousRoundAndExactWin() {
        var g = room(mind, List.of("a", "b"));
        word(g, "a", "海");
        assertEquals("海", mind.view(g, "a").get("myWord"));
        assertNull(mind.view(g, "b").get("myWord"));
        assertEquals(List.of(), mind.view(g, "fan").get("entries"));
        assertThrows(ApiException.class, () -> word(g, "ref", "海"));
        word(g, "b", "河流");
        assertEquals("WORD_REVEAL", g.phase());
        assertEquals(2, ((List<?>) mind.view(g, "fan").get("entries")).size());
        mind.act(g, "a", "NEXT_ROUND", Map.of());
        assertEquals(2, ((List<?>) mind.view(g, "a").get("previous")).size());
        assertEquals(List.of(), mind.view(g, "a").get("entries"));
        word(g, "a", "水");
        word(g, "b", "水");
        assertEquals("FINISHED", g.phase());
        assertEquals("水", g.reports.getFirst().get("finalWord"));
        assertEquals(2, g.reports.getFirst().get("round"));
        assertEquals("EXACT", g.reports.getFirst().get("result"));
        assertFalse(g.reports.getFirst().containsKey("scores"));
    }

    @Test
    void votesUseStrictMajorityOfOnlineSeatedPlayers() {
        var g = room(mind, List.of("a", "b", "c", "d"));
        for (String player : g.players()) word(g, player, player);
        mind.act(g, "a", "AGREE", Map.of());
        mind.act(g, "a", "AGREE", Map.of());
        mind.act(g, "b", "AGREE", Map.of());
        assertEquals("WORD_REVEAL", g.phase());
        assertThrows(ApiException.class, () -> mind.act(g, "ref", "AGREE", Map.of()));
        var offline = resume(g, ZERO.plusSeconds(40), Set.of("b", "c", "d", "ref"), Set.of());
        assertEquals(List.of("b"), mind.view(offline, "ref").get("votes"));
        mind.tick(offline);
        assertEquals("WORD_REVEAL", offline.phase());
        mind.act(offline, "c", "AGREE", Map.of());
        assertEquals("FINISHED", offline.phase());
        assertEquals("VOTED", offline.reports.getFirst().get("result"));
    }

    @Test
    void singleRemainingAnswerCannotWinOrLeak() {
        var g = room(mind, List.of("a", "b"));
        word(g, "a", "undisclosed");
        var afterLeave = resume(g, ZERO, Set.of("a", "ref"), Set.of("b"));
        mind.leave(afterLeave, "b");
        assertEquals("FINISHED", afterLeave.phase());
        assertEquals("ENDED", afterLeave.reports.getFirst().get("result"));
        assertFalse(afterLeave.reports.toString().contains("undisclosed"));
    }

    @Test
    void sentenceVisibilityEnrollmentScoringAndRounds() {
        var g = room(sentence, List.of("a", "b"));
        sentence.act(g, "ref", "JOIN_WRITING", Map.of());
        sentence.act(g, "fan", "JOIN_WRITING", Map.of());
        clue(g, "a", "风");
        assertEquals(List.of(), sentence.view(g, "ref").get("clues"));
        assertNull(sentence.view(g, "b").get("myCharacter"));
        assertThrows(ApiException.class, () -> clue(g, "ref", "光"));
        clue(g, "b", "雨");
        assertEquals(ZERO.plusSeconds(180), g.deadline());
        assertThrows(ApiException.class, () -> submit(g, "host", "风中有雨"));
        assertThrows(ApiException.class, () -> submit(g, "a", "这场风雨"));
        submit(g, "a", "“风中有雨。”");
        submit(g, "a", "“风中有雨。”");
        submit(g, "b", "雨中有风！");
        submit(g, "fan", "风和雨");
        assertEquals("WRITING", g.phase());
        assertEquals(List.of(), sentence.view(g, "ref").get("entries"));
        assertNull(sentence.view(g, "ref").get("mySentence"));
        assertThrows(ApiException.class, () -> sentence.act(g, "fan", "REVEAL", Map.of()));
        submit(g, "ref", "风起云涌终成雨");
        assertEquals("SENTENCE_REVEAL", g.phase());
        assertThrows(
                ApiException.class, () -> sentence.act(g, "a", "LIKE", Map.of("authorId", "a")));
        assertThrows(
                ApiException.class,
                () -> sentence.act(g, "ref", "SPOTLIGHT", Map.of("authorId", "ref")));
        assertThrows(
                ApiException.class,
                () -> sentence.act(g, "host", "SPOTLIGHT", Map.of("authorId", "b")));
        sentence.act(g, "host", "LIKE", Map.of("authorId", "a"));
        sentence.act(g, "host", "LIKE", Map.of("authorId", "a"));
        sentence.act(g, "ref", "SPOTLIGHT", Map.of("authorId", "b"));
        sentence.act(g, "ref", "SPOTLIGHT", Map.of("authorId", "a"));
        var expected = Map.of("a", 5, "b", 1, "fan", 1, "ref", 1);
        assertEquals(expected, sentence.view(g, "fan").get("scores"));
        sentence.act(g, "a", "NEXT_ROUND", Map.of());
        assertEquals("CLUE_ENTRY", g.phase());
        assertEquals(2, sentence.view(g, "a").get("round"));
        assertEquals(expected, sentence.view(g, "a").get("scores"));
        assertEquals(expected, g.reports.getFirst().get("scores"));
    }

    @Test
    void restoredRoomDeadlineIsAuthoritative() {
        var g = room(sentence, List.of("a", "b"));
        clue(g, "a", "山");
        clue(g, "b", "海");
        submit(g, "a", "山间云海");
        // A previous server version also persisted this redundant timestamp.
        g.data().put("writingEndsAt", ZERO.plusSeconds(180).toString());
        var restored = new GameRound(g.players(), g.members(), g.lastSeen(), g.departed(),
                g.host(), g.referee(), g.settings(), g.data(), ZERO.plusSeconds(30),
                g.phase(), g.status(), g.phaseSeq(), ZERO.plusSeconds(29));
        sentence.timeout(restored);
        assertEquals("SENTENCE_REVEAL", restored.phase());
        assertNull(restored.deadline());
    }

    @Test
    void timeoutAndEarlyRevealRequireAtLeastOneSentence() {
        var g = room(sentence, List.of("a", "b"));
        clue(g, "a", "山");
        clue(g, "b", "海");
        assertThrows(ApiException.class, () -> sentence.act(g, "ref", "REVEAL", Map.of()));
        var late = resume(g, ZERO.plusSeconds(180), Set.of("a", "b", "ref", "host"), Set.of());
        sentence.timeout(late);
        assertEquals("WRITING", late.phase());
        assertNull(late.deadline());
        submit(late, "b", "海边有山");
        assertEquals("SENTENCE_REVEAL", late.phase());

        var second = room(sentence, List.of("a", "b"));
        clue(second, "a", "黑");
        clue(second, "b", "白");
        submit(second, "a", "黑与白");
        var justBefore = resume(second, ZERO.plusSeconds(179), Set.of("ref"), Set.of());
        sentence.tick(justBefore);
        assertEquals("WRITING", justBefore.phase());
        var due = resume(second, ZERO.plusSeconds(180), Set.of("ref"), Set.of());
        sentence.timeout(due);
        assertEquals("SENTENCE_REVEAL", due.phase());
        sentence.act(justBefore, "ref", "REVEAL", Map.of());
        assertEquals("SENTENCE_REVEAL", justBefore.phase());
    }
}
