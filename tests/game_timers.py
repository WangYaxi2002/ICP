"""Use new QA rooms in a disposable Compose project to exercise server-side clocks."""
import os
import subprocess
from datetime import datetime, timezone

from game_fixtures import EnterprisePlayers
from support import ROOT


def fixture_sql(team, room, sql, **params):
    args = [
        "docker", "compose", "-p", os.environ["COMPOSE_PROJECT_NAME"], "exec", "-T", "postgres",
        "psql", "-Xq", "-U", "postgres", "-d", "icp", "-v", "ON_ERROR_STOP=1",
        "-v", f"tenant={team.tenant}", "-v", f"room={room.id}",
    ]
    for key, value in params.items():
        args.extend(["-v", f"{key}={value}"])
    subprocess.run(args, cwd=ROOT, check=True, text=True, input=sql)


def expire(team, room):
    fixture_sql(team, room, """UPDATE game_room SET deadline_at=clock_timestamp()-interval '1 second',
        next_check_at=clock_timestamp() WHERE tenant_id=:'tenant'::uuid AND id=:'room'::uuid;""")


def remaining(timestamp):
    return (datetime.fromisoformat(timestamp.replace("Z", "+00:00")) - datetime.now(timezone.utc)).total_seconds()


def main():
    team = EnterprisePlayers.create()
    host, player = team.owner, team.recruit()
    word = team.room("WORD_CHAIN")
    word.join(player)
    word.start(host)
    word.act(host, "SUBMIT_CHAR", {"character": "红"})
    writing = word.act(player, "SUBMIT_CHAR", {"character": "花"})
    assert 170 < remaining(writing["deadlineAt"]) <= 181
    word.act(host, "SUBMIT_SENTENCE", {"sentence": "红色的花"})
    expire(team, word)
    shown = word.get(host)
    assert shown["phase"] == "SENTENCE_REVEAL" and len(shown["state"]["entries"]) == 1

    board = team.room("GOMOKU")
    board.join(player)
    board.start(host)
    fixture_sql(team, board, """UPDATE game_room_member SET last_seen_at=clock_timestamp()-interval '121 seconds'
        WHERE tenant_id=:'tenant'::uuid AND room_id=:'room'::uuid AND account_id=:'player'::uuid;""", player=player.id)
    ended = board.get(host)
    assert ended["state"]["reason"] == "DISCONNECTED" and ended["state"]["winner"] == host.id
    history = host.client.call("GET", board.path + "/reports")
    assert history[0]["data"]["reason"] == "DISCONNECTED"

    draw = team.room("DRAW_GUESS", {"cycles": 1, "durationSeconds": 60})
    draw.join(player)
    draw.start(host)
    paint = draw.act(host, "choose", {"word": "风铃"})
    assert 50 < remaining(paint["deadlineAt"]) <= 61
    # Adjust elapsed drawing time only in this fixture to exercise the score floor.
    fixture_sql(team, draw, """UPDATE game_room SET state=jsonb_set(state,'{drawStart}',
        to_jsonb((extract(epoch FROM clock_timestamp())*1000)::bigint - 51000))
        WHERE tenant_id=:'tenant'::uuid AND id=:'room'::uuid;""")
    solved = draw.act(player, "guess", {"text": "风铃"})
    scores = {r["player"]: r["score"] for r in solved["state"]["scores"]}
    assert scores[player.id] == 20 and scores[host.id] == 15
    expire(team, draw)
    rotated = draw.get(player)
    assert rotated["phase"] == "PICK" and rotated["state"]["artist"] == player.id
    draw.act(player, "choose", {"index": 0})
    expire(team, draw)
    assert draw.get(host)["phase"] == "REVEAL"
    expire(team, draw)
    assert draw.get(host)["status"] == "FINISHED"
    print("PASS  180-second writing reveal, 120-second disconnect, drawing score floor, timed rotation and final report")


if __name__ == "__main__":
    main()
