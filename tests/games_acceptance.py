"""Exercise real multiplayer game sessions from distinct authenticated accounts."""
from concurrent.futures import ThreadPoolExecutor
import json
from threading import Barrier

from game_fixtures import EnterprisePlayers
from support import Client, Identity


def concealed(response, *values):
    serialized = json.dumps(response, ensure_ascii=False)
    for secret in values:
        assert secret not in serialized, "A private entry appeared in another participant's view"


def mind_sync(team, p2, spectator):
    host = team.owner
    room = team.room("MIND_SYNC")
    p2.client.denied("GET", room.path)
    room.join(p2)
    room.join(spectator, "SPECTATOR")
    start = room.start(host)
    assert start["phase"] == "WORD_ENTRY"
    host_view = room.act(host, "SUBMIT_WORD", {"word": "千帆"})
    assert host_view["state"]["myWord"] == "千帆"
    for user in (p2, spectator):
        partial = room.get(user)
        assert partial["state"]["entries"] == []
        concealed(partial, "千帆")
    room.reject(spectator, "SUBMIT_WORD", {"word": "旁观"})
    reveal = room.act(p2, "SUBMIT_WORD", {"word": "云舟"})
    assert reveal["phase"] == "WORD_REVEAL"
    assert {item["word"] for item in reveal["state"]["entries"]} == {"千帆", "云舟"}
    # Exactly half of the online players is insufficient. A spectator has no vote.
    assert room.act(host, "AGREE")["status"] == "RUNNING"
    room.reject(spectator, "AGREE")
    voted = room.act(p2, "AGREE")
    assert voted["status"] == "FINISHED" and voted["state"]["result"] == "VOTED"

    archive_path = team.rooms_path.removesuffix("/rooms") + "/reports"
    room_reports = host.client.call("GET", room.path + "/reports")
    assert len(room_reports) == 1 and room_reports[0]["data"]["result"] == "VOTED"
    for joined in (host, p2, spectator):
        joined.client.call("POST", room.path + "/leave")
    assert room.id not in {r["id"] for r in host.client.call("GET", team.rooms_path)}
    assert room.id in {r["roomId"] for r in host.client.call("GET", archive_path)}
    stranger = team.recruit("archive-guest")
    assert room.id not in {r["roomId"] for r in stranger.client.call("GET", archive_path)}
    stranger.client.denied("GET", room.path + "/reports")
    exact = team.room("MIND_SYNC")
    exact.join(p2)
    seq = exact.start(host)["phaseSeq"]
    exact.act(host, "SUBMIT_WORD", {"word": "白露"}, seq)
    second = exact.act(p2, "SUBMIT_WORD", {"word": "晨光"}, seq)
    following = exact.act(host, "NEXT_ROUND", phase_seq=second["phaseSeq"])
    assert following["state"]["round"] == 2
    assert {w["word"] for w in following["state"]["previous"]} == {"白露", "晨光"}
    p2.client.denied("POST", exact.path + "/actions", {
        "type": "SUBMIT_WORD", "payload": {"word": "迟到"}, "phaseSeq": seq,
    }, (409,))
    exact.act(p2, "SUBMIT_WORD", {"word": "同心"})
    settled = exact.act(host, "SUBMIT_WORD", {"word": "同心"})
    assert settled["state"]["result"] == "EXACT" and settled["state"]["finalWord"] == "同心"
    print("PASS  Mind Sync: private entries, spectator permissions, majority, association, stale round, exact match")


def word_chain(team, p2, referee, watcher):
    host = team.owner
    room = team.room("WORD_CHAIN")
    room.join(p2)
    room.join(referee, "REFEREE")
    room.join(watcher, "SPECTATOR")
    room.start(host)
    room.act(watcher, "JOIN_WRITING")
    room.act(host, "SUBMIT_CHAR", {"character": "春"})
    interim = room.get(p2)
    assert not interim["state"]["clues"]
    concealed(interim, "春")
    writing = room.act(p2, "SUBMIT_CHAR", {"character": "雨"})
    assert writing["phase"] == "WRITING"
    assert {c["character"] for c in writing["state"]["clues"]} == {"春", "雨"}
    room.reject(watcher, "SUBMIT_SENTENCE", {"sentence": "风吹草动"})
    room.act(host, "SUBMIT_SENTENCE", {"sentence": "春风带雨"})
    concealed(room.get(referee), "春风带雨")
    room.act(p2, "SUBMIT_SENTENCE", {"sentence": "雨润新春"})
    revealed = room.act(watcher, "SUBMIT_SENTENCE", {"sentence": "春山夜雨"})
    assert revealed["phase"] == "SENTENCE_REVEAL"
    assert {e["sentence"] for e in revealed["state"]["entries"]} == {"春风带雨", "雨润新春", "春山夜雨"}
    room.reject(host, "LIKE", {"authorId": host.id})
    room.reject(watcher, "SPOTLIGHT", {"authorId": host.id})
    room.act(p2, "LIKE", {"authorId": host.id})
    scored = room.act(referee, "SPOTLIGHT", {"authorId": host.id})
    assert scored["state"]["scores"][host.id] == 5
    next_round = room.act(host, "NEXT_ROUND")
    assert next_round["state"]["scores"][host.id] == 5 and next_round["phase"] == "CLUE_ENTRY"
    assert room.act(host, "FINISH_GAME")["status"] == "FINISHED"
    print("PASS  Word Chain: concealed clues/sentences, enrollment, normalized boundaries, referee and round totals")


def gomoku(team, p2, watcher):
    owner = team.owner
    room = team.room("GOMOKU")
    room.join(p2)
    room.join(watcher, "SPECTATOR")
    state = room.start(owner)["state"]
    identities = {owner.id: owner, p2.id: p2}
    black, white = identities[state["black"]], identities[state["white"]]
    room.reject(white, "place", {"x": 0, "y": 0})
    room.reject(watcher, "place", {"x": 0, "y": 0})
    second = Client()
    second.login(black.username, black.secret)
    second.switch(team.tenant)
    duplicate = Identity(second, black.username, black.secret, black.id)
    gate = Barrier(2)

    def place(player):
        gate.wait(timeout=8)
        return player.client.raw("POST", room.path + "/actions", {"type": "place", "payload": {"x": 0, "y": 0}})[0]

    with ThreadPoolExecutor(2) as pool:
        statuses = list(pool.map(place, [black, duplicate]))
    assert sum(200 <= s < 300 for s in statuses) == 1 and all(s < 500 for s in statuses), statuses
    assert len(room.get(watcher)["state"]["moves"]) == 1
    room.reject(white, "place", {"x": 0, "y": 0})
    for x in range(1, 5):
        room.act(white, "place", {"x": x - 1, "y": 1})
        final = room.act(black, "place", {"x": x, "y": 0})
    state = final["state"]
    assert state["winner"] == black.id and state["reason"] == "FIVE"
    assert len(state["moves"]) == 9 and len(state["winningLine"]) >= 5
    assert len(state["history"][-1]["moves"]) == 9
    first_vote = room.act(black, "rematch")
    assert first_vote["state"]["black"] == black.id
    rematch = room.act(white, "rematch")
    assert rematch["state"]["black"] == white.id and rematch["state"]["moves"] == []
    assert len(rematch["state"]["history"][-1]["moves"]) == 9
    assert room.act(white, "draw")["status"] == "RUNNING"
    tie = room.act(black, "draw")
    assert tie["state"]["reason"] == "AGREED_DRAW"
    print("PASS  Gomoku: concurrency, turn/seat enforcement, five-in-a-row, replay, consensual color swap and draw")


def drawing(team, p2, p3, observer):
    host = team.owner
    room = team.room("DRAW_GUESS", {"cycles": 1, "durationSeconds": 60})
    for person in (p2, p3):
        room.join(person)
    room.join(observer, "SPECTATOR")
    game = room.start(host)
    people = {person.id: person for person in (host, p2, p3)}
    artist = people[game["state"]["artist"]]
    guessers = [p for p in people.values() if p.id != artist.id]
    private = room.get(artist)["state"]
    assert len(private["candidates"]) == 3
    concealed(room.get(observer), *private["candidates"])
    room.act(artist, "refresh")
    room.act(artist, "choose", {"word": "彩虹珊瑚"})
    for person in (*guessers, observer):
        concealed(room.get(person), "彩虹珊瑚")
    stroke = {"points": [[0.15, 0.28], [0.35, 0.47]], "color": "#2563EB", "width": 4}
    room.reject(guessers[0], "stroke", stroke)
    room.act(artist, "stroke", stroke)
    assert len(room.get(guessers[0])["state"]["strokes"]) == 1
    room.act(artist, "undo")
    assert not room.get(guessers[1])["state"]["strokes"]
    room.act(artist, "stroke", stroke)
    room.act(artist, "clear")
    assert not room.get(observer)["state"]["strokes"]
    room.reject(observer, "guess", {"text": "彩虹珊瑚"})
    room.act(guessers[0], "guess", {"text": "蓝鲸"})
    room.act(guessers[0], "guess", {"text": "彩虹珊瑚"})
    interim = room.get(guessers[1])
    concealed(interim, "彩虹珊瑚")
    account_scores = {s["player"]: s["score"] for s in interim["state"]["scores"]}
    assert 20 <= account_scores[guessers[0].id] <= 100 and account_scores[artist.id] == 15
    done = room.act(guessers[1], "guess", {"text": "彩虹珊瑚"})
    assert done["phase"] == "REVEAL" and done["state"]["word"] == "彩虹珊瑚"
    assert len(done["state"]["history"]) >= 1
    print("PASS  Draw & Guess: private candidates/answer, shared canvas, artist-only actions, hidden solved guesses and scoring")


def boundaries(team, outsider):
    room = team.room("MIND_SYNC")
    other = EnterprisePlayers.create()
    outside = other.owner.client
    room_list = outside.call("GET", other.rooms_path)
    assert all(r["id"] != room.id for r in room_list)
    outside.denied("GET", other.rooms_path + "/" + room.id)
    outside.denied("GET", room.path)
    lobby = outsider.client.call("GET", team.rooms_path + "?game=MIND_SYNC")
    public = next(r for r in lobby if r["id"] == room.id)
    assert not public["state"]
    preview = outsider.client.call("GET", room.path + "/preview")
    assert preview["id"] == room.id and not preview["state"]
    outside.denied("GET", other.rooms_path + "/" + room.id + "/preview")
    empty = team.owner.client.role(team.tenant, "No game access", [])
    user = team.recruit("revoked-player")
    team.owner.client.call("PUT", f"/tenants/{team.tenant}/members/{user.id}", {"enabled": True, "roleIds": [empty["id"]]})
    user.client.denied("GET", team.rooms_path)
    print("PASS  Isolated tenant lobbies, private room membership and revoked game access")


def main():
    team = EnterprisePlayers.create()
    two, three, four = [team.recruit() for _ in range(3)]
    boundaries(team, four)
    mind_sync(team, two, four)
    word_chain(team, two, three, four)
    gomoku(team, two, four)
    drawing(team, two, three, four)


if __name__ == "__main__":
    main()
