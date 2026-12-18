package io.icp;

import static io.icp.RuleValues.*;
import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class BoardAndDrawingRulesTest {
    private static final Instant START = Instant.parse("2026-12-01T12:00:00Z");
    private final GomokuRules chess = new GomokuRules();
    private final DrawingRules drawing = new DrawingRules();

    private GameRound room(List<String> players, Map<String,Object> settings) {
        return new GameRound(players,players,seen(players,START),Set.of(),players.getFirst(),null,
                settings,new LinkedHashMap<>(),START,"WAITING","WAITING",0,null);
    }

    private Map<String,Instant> seen(List<String> players,Instant time) {
        var seen = new HashMap<String,Instant>();
        for (String player : players) seen.put(player,time);
        return seen;
    }

    private GameRound at(GameRound g, int seconds, Map<String,Instant> presence, Set<String> departed) {
        List<String> present = g.players().stream().filter(p -> !departed.contains(p)).toList();
        return new GameRound(g.players(),present,presence,departed,g.host(),null,g.settings(),g.data(),
                START.plusSeconds(seconds),g.phase(),g.status(),g.phaseSeq(),g.deadline());
    }

    private void place(GameRound g, String player,int x,int y) {
        chess.act(g,player,"place",Map.of("x",x,"y",y));
    }

    @Test void gomokuBlocksWrongTurnsAndWinsThenSwapsOnlyByMutualAgreement() {
        var g = room(List.of("a","b"),Map.of());
        chess.start(g);
        assertThrows(ApiException.class,() -> place(g,"b",0,0));
        assertThrows(ApiException.class,() -> place(g,"a",15,4));
        place(g,"a",0,0);
        assertThrows(ApiException.class,() -> place(g,"b",0,0));
        place(g,"b",5,10);
        place(g,"a",1,1); place(g,"b",6,10);
        place(g,"a",2,2); place(g,"b",7,10);
        place(g,"a",3,3); place(g,"b",8,10);
        place(g,"a",4,4);
        assertEquals("a",g.data().get("winner"));
        assertEquals("FIVE",g.data().get("reason"));
        assertEquals(5,rows(g.data(),"winningLine").size());
        assertEquals(9,rows(g.reports.getFirst(),"moves").size());
        chess.act(g,"a","rematch",Map.of());
        chess.act(g,"a","rematch",Map.of());
        assertEquals("FINISHED",g.phase());
        chess.act(g,"b","rematch",Map.of());
        assertEquals("PLAY",g.phase());
        assertEquals("b",g.data().get("black"));
        assertTrue(rows(g.data(),"moves").isEmpty());
        assertEquals(1,rows(g.data(),"history").size());
        assertEquals(9,rows(rows(g.data(),"history").getFirst(),"moves").size());
        chess.act(g,"a","draw",Map.of());
        place(g,"b",0,0);
        assertTrue(strings(g.data(),"drawVotes").isEmpty());
        chess.act(g,"b","draw",Map.of());
        chess.act(g,"a","draw",Map.of());
        assertNull(g.data().get("winner"));
        assertEquals("AGREED_DRAW",g.data().get("reason"));
    }

    @Test void overlineWinsAndBoardEdgesDoNotWrap() {
        var g=room(List.of("a","b"),Map.of());
        chess.start(g);
        for (int x : List.of(0,1,2,4,5)) {
            place(g,"a",x,0);
            place(g,"b",x*2,12);
        }
        place(g,"a",3,0);
        assertEquals(6,rows(g.data(),"winningLine").size());
    }

    @Test void fullBoardWithNoFiveDrawsAfter225LegalMoves() {
        var g=room(List.of("a","b"),Map.of());
        chess.start(g);
        List<int[]> first = new ArrayList<>(), second = new ArrayList<>();
        // In each of the four scoring directions this pattern has runs of at most two.
        for (int x=0;x<15;x++) for (int y=0;y<15;y++) {
            ((x+2*y)%4 < 2 ? first : second).add(new int[]{x,y});
        }
        var black = first.size()>second.size()?first:second;
        var white = first.size()>second.size()?second:first;
        for (int i=0;i<white.size();i++) {
            place(g,"a",black.get(i)[0],black.get(i)[1]);
            place(g,"b",white.get(i)[0],white.get(i)[1]);
        }
        place(g,"a",black.getLast()[0],black.getLast()[1]);
        assertEquals("BOARD_FULL",g.data().get("reason"));
        assertNull(g.data().get("winner"));
        assertEquals(225,rows(g.data(),"moves").size());
    }

    @Test void spectatorCannotActAndExitOrResignationFinishesOnce() {
        var g=room(List.of("a","b"),Map.of());
        chess.start(g);
        assertThrows(ApiException.class,() -> chess.act(g,"observer","resign",Map.of()));
        chess.act(g,"b","resign",Map.of());
        assertEquals("a",g.data().get("winner"));
        assertEquals("RESIGNED",g.data().get("reason"));
        chess.leave(g,"a");
        assertEquals(1,g.reports.size());
        chess.act(g,"a","rematch",Map.of());
        chess.act(g,"b","rematch",Map.of());
        chess.leave(g,"a");
        assertEquals("LEFT",g.data().get("reason"));
        assertEquals("b",g.data().get("winner"));
    }

    @Test void reconnectGraceLastsExactlyTwoMinutes() {
        var g=room(List.of("a","b"),Map.of());
        chess.start(g);
        var seen=Map.of("a",START,"b",START.plusSeconds(115));
        var before=at(g,119,seen,Set.of());
        chess.tick(before);
        assertEquals("PLAY",before.phase());
        var expired=at(g,120,seen,Set.of());
        chess.tick(expired);
        assertEquals("DISCONNECTED",expired.data().get("reason"));
        assertEquals("b",expired.data().get("winner"));
    }

    @Test void guessesHideAnswersAndApplyPerSecondScoresAndTieBreak() {
        var g=room(List.of("a","b","c"),Map.of("durationSeconds",60));
        drawing.start(g);
        assertEquals(3,strings(drawing.view(g,"a"),"candidates").size());
        assertFalse(drawing.view(g,"b").containsKey("candidates"));
        var first=Set.copyOf(strings(drawing.view(g,"a"),"candidates"));
        drawing.act(g,"a","refresh",Map.of());
        assertTrue(Collections.disjoint(first,strings(drawing.view(g,"a"),"candidates")));
        assertThrows(ApiException.class,() -> drawing.act(g,"b","choose",Map.of("index",0)));
        drawing.act(g,"a","choose",Map.of("word","Sea Star"));
        assertFalse(drawing.view(g,"spectator").containsKey("word"));
        drawing.act(g,"b","guess",Map.of("text","Maybe Sea Star?"));
        assertEquals("",rows(drawing.view(g,"c"),"messages").getFirst().get("text"));
        var early=at(g,3,seen(g.players(),START.plusSeconds(3)),Set.of());
        drawing.act(early,"b","guess",Map.of("text","Ｓｅａ　Ｓｔａｒ"));
        assertFalse(drawing.view(early,"c").containsKey("word"));
        assertThrows(ApiException.class,() -> drawing.act(early,"b","guess",Map.of("text","Sea Star")));
        var late=at(early,50,seen(g.players(),START.plusSeconds(50)),Set.of());
        drawing.act(late,"c","guess",Map.of("text","sea-star"));
        assertEquals("REVEAL",late.phase());
        assertEquals("ALL_SOLVED",late.data().get("reason"));
        assertEquals("Sea Star",drawing.view(late,"spectator").get("word"));
        var scores=rows(drawing.view(late,"b"),"scores");
        assertEquals(List.of("b","a","c"),scores.stream().map(s->s.get("player")).toList());
        assertEquals(List.of(94,30,20),scores.stream().map(s->s.get("score")).toList());
        var scoreA=rows(late.data(),"scores").getFirst();
        scoreA.put("score",94);
        assertEquals("b",rows(drawing.view(late,"a"),"scores").getFirst().get("player"));
    }

    @Test void artistOnlyCanvasAndLimits() {
        var g=room(List.of("a","b"),Map.of());
        drawing.start(g);
        drawing.timeout(g);
        String answer=(String)drawing.view(g,"a").get("wordEn");
        var stroke=Map.<String,Object>of("points",List.of(List.of(0d,1d),List.of(0.4d,0.8d)),"width",8,"color","#22FF00");
        assertThrows(ApiException.class,() -> drawing.act(g,"b","stroke",stroke));
        drawing.act(g,"a","stroke",stroke);
        assertEquals("#22ff00",rows(drawing.view(g,"b"),"strokes").getFirst().get("color"));
        assertThrows(ApiException.class,() -> drawing.act(g,"a","stroke",Map.of("points",List.of(List.of(3,0)),"color","#ffffff","width",8)));
        assertThrows(ApiException.class,() -> drawing.act(g,"a","stroke",Map.of("points",Collections.nCopies(257,List.of(0,0)),"color","#ffffff","width",8)));
        drawing.act(g,"a","undo",Map.of());
        assertTrue(rows(g.data(),"strokes").isEmpty());
        drawing.act(g,"a","stroke",stroke);
        drawing.act(g,"a","clear",Map.of());
        assertEquals(0,g.data().get("pointCount"));
        drawing.act(g,"b","guess",Map.of("text",answer));
        assertEquals("ALL_SOLVED",g.data().get("reason"));
    }

    @Test void rotateTimeoutAndHostSkipThenPublishStandings() {
        var g=room(List.of("a","b"),Map.of("cycles",2,"durationSeconds",120));
        drawing.start(g);
        assertEquals(4,g.data().get("totalTurns"));
        drawing.timeout(g);
        assertEquals(START.plusSeconds(120),g.deadline());
        drawing.timeout(g);
        assertEquals("TIMEOUT",g.data().get("reason"));
        drawing.timeout(g);
        assertEquals("b",g.data().get("artist"));
        drawing.act(g,"a","skip",Map.of());
        drawing.timeout(g);
        assertEquals("a",g.data().get("artist"));
        drawing.act(g,"a","skip",Map.of());
        drawing.timeout(g);
        drawing.act(g,"b","skip",Map.of());
        drawing.timeout(g);
        assertEquals("FINISHED",g.phase());
        assertEquals(4,rows(g.reports.getFirst(),"history").size());
    }

    @Test void artistOfflineContestantExitAndSpectatorPrivacy() {
        var g=room(List.of("a","b","c"),Map.of());
        drawing.start(g);
        drawing.act(g,"a","choose",Map.of("word","secret"));
        var before=at(g,29,Map.of("a",START,"b",START.plusSeconds(29),"c",START.plusSeconds(29)),Set.of());
        drawing.tick(before);
        assertEquals("DRAW",before.phase());
        var after=at(g,30,Map.of("a",START,"b",START.plusSeconds(30),"c",START.plusSeconds(30)),Set.of());
        drawing.tick(after);
        assertEquals("ARTIST_OFFLINE",after.data().get("reason"));
        drawing.timeout(after);
        assertEquals("b",after.data().get("artist"));
        assertFalse(drawing.view(after,"a").containsKey("word"));
        drawing.act(after,"b","choose",Map.of("word","dog"));
        var departed=at(after,30,seen(g.players(),START.plusSeconds(30)),Set.of("c"));
        drawing.leave(departed,"c");
        drawing.act(departed,"a","guess",Map.of("text","dog"));
        assertEquals("ALL_SOLVED",departed.data().get("reason"));
    }
}
