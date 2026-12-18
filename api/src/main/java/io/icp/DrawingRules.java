package io.icp;

import static io.icp.RuleValues.*;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class DrawingRules implements GameRules {
    private static final int MAX_STROKES = 256;
    private static final int MAX_POINTS = 8192;
    private static final int MAX_MESSAGES = 80;
    private record Word(String zh, String en) {}
    private static final List<Word> WORDS = List.of(
        new Word("鲸鱼","whale"), new Word("灯塔","lighthouse"), new Word("火箭","rocket"),
        new Word("冰淇淋","ice cream"), new Word("吉他","guitar"), new Word("蜗牛","snail"),
        new Word("风筝","kite"), new Word("雨伞","umbrella"), new Word("热气球","hot air balloon"),
        new Word("海星","starfish"), new Word("帽子","hat"), new Word("手套","glove"),
        new Word("小提琴","violin"), new Word("水母","jellyfish"), new Word("相机","camera"),
        new Word("向日葵","sunflower"), new Word("望远镜","telescope"), new Word("蜡烛","candle"),
        new Word("机器人","robot"), new Word("雪人","snowman"), new Word("树屋","treehouse"),
        new Word("松鼠","squirrel"), new Word("企鹅","penguin"), new Word("钢琴","piano"),
        new Word("蘑菇","mushroom"), new Word("轮船","ship"), new Word("自行车","bicycle"),
        new Word("桥","bridge"), new Word("茶壶","teapot"), new Word("书架","bookshelf"),
        new Word("蜂鸟","hummingbird"), new Word("钟表","clock"), new Word("火山","volcano"),
        new Word("直升机","helicopter"), new Word("海马","seahorse"), new Word("铅笔","pencil"),
        new Word("毛毛虫","caterpillar"), new Word("滑板","skateboard"), new Word("章鱼","octopus"),
        new Word("城堡","castle"), new Word("草莓","strawberry"), new Word("瀑布","waterfall")
    );

    public String key() { return "DRAW_GUESS"; }
    public int minPlayers() { return 2; }
    public int maxPlayers() { return 8; }

    public void start(GameRound g) {
        requireMove(g.players().size() >= minPlayers() && g.players().size() <= maxPlayers());
        int cycles = integer(g.settings().getOrDefault("cycles",1),1,3);
        int seconds = integer(g.settings().getOrDefault("durationSeconds",90),60,120);
        requireMove(Set.of(60,90,120).contains(seconds));
        Map<String,Object> d = g.data();
        d.put("totalTurns", cycles * g.players().size());
        d.put("durationSeconds", seconds);
        d.put("turnNumber", 0);
        d.put("history", new ArrayList<>());
        List<Map<String,Object>> scores = new ArrayList<>();
        for (String player : g.players()) scores.add(new LinkedHashMap<>(Map.of("player",player,"score",0,"correct",0)));
        d.put("scores", scores);
        next(g);
    }

    private void next(GameRound g) {
        Map<String,Object> d = g.data();
        if (g.players().stream().filter(id -> !g.departed().contains(id)).count() < 2) {
            finish(g);
            return;
        }
        int number = number(d,"turnNumber") + 1;
        int total = number(d,"totalTurns");
        while (number <= total && g.departed().contains(g.players().get((number-1) % g.players().size()))) number++;
        if (number > total) {
            finish(g);
            return;
        }
        d.put("turnNumber", number);
        d.put("artist", g.players().get((number-1) % g.players().size()));
        d.put("solved", new ArrayList<>());
        d.put("awards", new LinkedHashMap<>());
        d.put("messages", new ArrayList<>());
        d.put("strokes", new ArrayList<>());
        d.put("pointCount", 0);
        d.put("word", null);
        d.put("wordEn", null);
        d.put("reason", null);
        candidates(g);
        g.transition("PICK", 30);
    }

    private void candidates(GameRound g) {
        var d = g.data();
        Set<String> used = new HashSet<>();
        for (var h : rows(d, "history")) used.add((String)h.get("word"));
        if (d.get("candidates") != null) used.addAll(strings(d,"candidates"));
        List<Word> available = new ArrayList<>(WORDS.stream().filter(w -> !used.contains(w.zh)).toList());
        Collections.shuffle(available);
        var choices = available.subList(0,3);
        d.put("candidates", choices.stream().map(Word::zh).toList());
        d.put("candidatesEn", choices.stream().map(Word::en).toList());
    }

    public void act(GameRound g, String actor, String type, Map<String,Object> payload) {
        boolean host = actor.equals(g.host()) && !g.departed().contains(actor);
        boolean artist = actor.equals(g.data().get("artist"));
        requireActor((g.players().contains(actor) && !g.departed().contains(actor)) || (host && "skip".equals(type)));
        if ("skip".equals(type)) {
            requirePhase(Set.of("PICK","DRAW").contains(g.phase()));
            requireActor(artist || host);
            reveal(g,"SKIPPED");
            return;
        }
        if ("PICK".equals(g.phase())) {
            requireActor(artist);
            switch (type) {
                case "refresh" -> candidates(g);
                case "choose" -> {
                    if (payload.containsKey("word")) {
                        String word = text(payload.get("word"),32);
                        requireMove(!normalized(word).isEmpty());
                        draw(g,word,word);
                    } else {
                        int index = integer(payload.get("index"),0,2);
                        draw(g,strings(g.data(),"candidates").get(index),strings(g.data(),"candidatesEn").get(index));
                    }
                }
                default -> requirePhase(false);
            }
            return;
        }
        requirePhase("DRAW".equals(g.phase()));
        if ("guess".equals(type)) {
            requireActor(!artist);
            guess(g, actor, payload.get("text"));
            return;
        }
        requireActor(artist);
        switch (type) {
            case "stroke" -> stroke(g.data(),payload);
            case "undo" -> {
                var strokes = rows(g.data(),"strokes");
                if (!strokes.isEmpty()) {
                    var points = (List<?>)strokes.removeLast().get("points");
                    g.data().put("pointCount",number(g.data(),"pointCount")-points.size());
                }
            }
            case "clear" -> {
                rows(g.data(),"strokes").clear();
                g.data().put("pointCount",0);
            }
            default -> requireMove(false);
        }
    }

    private void draw(GameRound g,String word,String en) {
        var d = g.data();
        d.put("word",word);
        d.put("wordEn",en);
        d.put("drawStart",g.now().toEpochMilli());
        g.transition("DRAW",number(d,"durationSeconds"));
    }

    private static String text(Object raw,int limit) {
        requireMove(raw instanceof String);
        String value = ((String)raw).strip();
        requireMove(!value.isEmpty() && value.codePointCount(0,value.length()) <= limit &&
                value.codePoints().noneMatch(Character::isISOControl));
        return value;
    }

    private static String normalized(String text) {
        return Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\p{M}]+","");
    }

    private void stroke(Map<String,Object> d,Map<String,Object> payload) {
        String color = text(payload.get("color"),7);
        requireMove(color.matches("#[0-9A-Fa-f]{6}"));
        int width = integer(payload.get("width"),1,24);
        requireMove(payload.get("points") instanceof List<?>);
        List<?> raw = (List<?>)payload.get("points");
        requireMove(!raw.isEmpty() && raw.size() <= 256 && rows(d,"strokes").size() < MAX_STROKES
                && number(d,"pointCount") + raw.size() <= MAX_POINTS);
        List<List<Double>> points = new ArrayList<>(raw.size());
        for (Object point : raw) {
            requireMove(point instanceof List<?> && ((List<?>)point).size() == 2);
            var pair = (List<?>)point;
            points.add(List.of(coordinate(pair.get(0)),coordinate(pair.get(1))));
        }
        rows(d,"strokes").add(Map.of("color",color.toLowerCase(Locale.ROOT),"width",width,"points",points));
        d.put("pointCount",number(d,"pointCount")+points.size());
    }

    private double coordinate(Object raw) {
        requireMove(raw instanceof Number);
        double value = ((Number)raw).doubleValue();
        requireMove(value >= 0 && value <= 1);
        return Math.round(value * 10000)/10000.0;
    }

    private void guess(GameRound g, String actor,Object raw) {
        Map<String,Object> d = g.data();
        List<String> solved = strings(d,"solved");
        requirePhase(!solved.contains(actor));
        String text = text(raw,64);
        String value = normalized(text);
        requireMove(!value.isEmpty());
        String zh = normalized((String)d.get("word"));
        String en = normalized((String)d.get("wordEn"));
        boolean correct = value.equals(zh) || value.equals(en);
        // Never rebroadcast guesses containing the secret (including overlong answers).
        String message = value.contains(zh) || value.contains(en) ? "" : text;
        List<Map<String,Object>> messages = rows(d,"messages");
        messages.add(Map.of("player",actor,"text",message,"correct",correct));
        if (messages.size() > MAX_MESSAGES) messages.removeFirst();
        if (correct) {
            solved.add(actor);
            Instant start = Instant.ofEpochMilli(((Number)d.get("drawStart")).longValue());
            long elapsed = Math.max(0, Duration.between(start,g.now()).getSeconds());
            int points = (int)Math.max(20,100-2*elapsed);
            addPoints(g,actor,points,true);
            addPoints(g,(String)d.get("artist"),15,false);
            @SuppressWarnings("unchecked")
            Map<String,Object> awards = (Map<String,Object>)d.get("awards");
            awards.put(actor,points);
            checkGuessers(g);
        }
    }

    private void addPoints(GameRound g,String player,int points,boolean correct) {
        var score = rows(g.data(),"scores").stream().filter(s -> player.equals(s.get("player"))).findFirst().orElseThrow();
        score.put("score",number(score,"score")+points);
        if (correct) score.put("correct",number(score,"correct")+1);
    }

    private void checkGuessers(GameRound g) {
        if (!"DRAW".equals(g.phase())) return;
        var online = g.players().stream().filter(id -> !id.equals(g.data().get("artist")) &&
                !g.departed().contains(id) && g.online().contains(id)).toList();
        if (online.isEmpty()) reveal(g,"NO_GUESSERS");
        else if (strings(g.data(),"solved").containsAll(online)) reveal(g,"ALL_SOLVED");
    }

    private void reveal(GameRound g,String reason) {
        var d = g.data();
        d.put("reason",reason);
        var snapshot = new LinkedHashMap<String,Object>();
        for (String key : List.of("turnNumber","artist","word","wordEn","reason","solved","awards"))
            snapshot.put(key,d.get(key));
        rows(d,"history").add(snapshot);
        g.transition("REVEAL",5);
    }

    private List<Map<String,Object>> standings(GameRound g) {
        return rows(g.data(),"scores").stream().sorted(Comparator
                .<Map<String,Object>>comparingInt(s -> number(s,"score")).reversed()
                .thenComparing(Comparator.comparingInt((Map<String,Object> s) -> number(s,"correct")).reversed()))
                .toList();
    }

    private void finish(GameRound g) {
        g.data().put("report",Map.of("scores",standings(g),"history",rows(g.data(),"history")));
        g.finish();
    }

    public void timeout(GameRound g) {
        switch (g.phase()) {
            case "PICK" -> draw(g,strings(g.data(),"candidates").getFirst(),strings(g.data(),"candidatesEn").getFirst());
            case "DRAW" -> reveal(g,"TIMEOUT");
            case "REVEAL" -> next(g);
            default -> { }
        }
    }

    public void tick(GameRound g) {
        if (!Set.of("PICK","DRAW").contains(g.phase())) return;
        if (!g.online().contains(g.data().get("artist"))) reveal(g,"ARTIST_OFFLINE");
        else checkGuessers(g);
    }

    public void leave(GameRound g,String actor) {
        if (Set.of("PICK","DRAW").contains(g.phase()) && g.players().contains(actor)) {
            if (actor.equals(g.data().get("artist"))) reveal(g,"ARTIST_LEFT");
            else checkGuessers(g);
        }
        if (g.members().isEmpty() && !"FINISHED".equals(g.phase())) finish(g);
    }

    public Map<String,Object> view(GameRound g,String viewer) {
        var d = g.data();
        Map<String,Object> result = new LinkedHashMap<>();
        for (String key : List.of("artist","turnNumber","totalTurns","durationSeconds","solved","strokes","messages","history","reason"))
            result.put(key,d.get(key));
        result.put("scores",standings(g));
        boolean artist = Objects.equals(viewer,d.get("artist"));
        if (artist && "PICK".equals(g.phase())) {
            result.put("candidates",d.get("candidates"));
            result.put("candidatesEn",d.get("candidatesEn"));
        }
        if (artist || "REVEAL".equals(g.phase()) || "FINISHED".equals(g.phase())) {
            result.put("word",d.get("word"));
            result.put("wordEn",d.get("wordEn"));
        }
        return result;
    }
}
