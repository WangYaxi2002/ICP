"""Verify the platform application catalog against an isolated ICP instance."""
from contextlib import contextmanager
import os
from urllib.parse import urlsplit

from game_fixtures import EnterprisePlayers
from support import Client, base_url, platform, registered, unique

ADMIN = "/platform/apps"
CATALOG = "/apps/catalog"
CONFIG = ("nameZh", "nameEn", "enabled", "sortOrder")
GAME_KINDS = {"MIND_SYNC", "WORD_CHAIN", "GOMOKU", "DRAW_GUESS"}


def require_test_instance():
    if not os.environ.get("ICP_TEST_URL") or urlsplit(base_url()).port == 3000:
        raise SystemExit("Set ICP_TEST_URL to the isolated acceptance server; this suite changes its global catalog.")


def project(entry):
    return {key: entry[key] for key in CONFIG}


def snapshot(client):
    records = {}
    for app in client.call("GET", ADMIN):
        path = ADMIN + "/" + app["code"]
        records[path] = project(app)
        for game in app["games"]:
            records[path + "/games/" + game["code"]] = project(game)
    return records


@contextmanager
def restored_catalog(root):
    original = snapshot(root)
    try:
        # Start each case with the seeded applications available. Preserve all other configuration.
        for path, config in original.items():
            if not config["enabled"]:
                root.call("PUT", path, {**config, "enabled": True})
        yield original
    finally:
        changed = snapshot(root)
        for path, config in original.items():
            if changed.get(path) != config:
                root.call("PUT", path, config)
        assert snapshot(root) == original, "Application settings were not fully restored"


def assert_blocked(client, method, path, code, body=None):
    status, value = client.raw(method, path, body)
    assert status == 403 and value.get("code") == code, (method, path, status, value)


def applications(client):
    return {app["code"]: app for app in client.call("GET", CATALOG)}


def main():
    require_test_instance()
    root = platform()
    admin_data = root.call("GET", ADMIN)
    by_code = {a["code"]: a for a in admin_data}
    assert set(by_code) == {"games", "weight", "ledger"}
    assert by_code["ledger"]["games"] == []
    assert {g["code"] for g in by_code["games"]["games"]} == GAME_KINDS
    assert by_code["weight"]["games"] == []
    team = EnterprisePlayers.create()
    member = team.recruit("catalog-member")
    limited = EnterprisePlayers.create(game_access=False)
    limited.owner.client.denied("GET", limited.rooms_path)
    user, host = member.client, team.owner.client
    weight_path = ADMIN + "/weight"
    games_path = ADMIN + "/games"
    mind_path = games_path + "/games/MIND_SYNC"
    with restored_catalog(root) as original:
        for actor in (host, user):
            actor.denied("GET", ADMIN, statuses=(403,))
            actor.denied("PUT", weight_path, original[weight_path], (403,))
            actor.denied("PUT", mind_path, original[mind_path], (403,))
        Client().denied("GET", CATALOG, statuses=(401,))
        for invalid in ({"nameEn": "   "}, {"enabled": "true"}, {"sortOrder": 1.5}):
            root.denied("PUT", weight_path, {**original[weight_path], **invalid}, (400,))
        root.denied("PUT", games_path + "/games/UNKNOWN_GAME", original[mind_path], (404,))
        root.call("PUT", weight_path, {**original[weight_path], "enabled": True, "sortOrder": 1,
                                       "nameZh": "个人健康测试", "nameEn": "QA Personal Health"})
        root.call("PUT", games_path, {**original[games_path], "enabled": True, "sortOrder": 50,
                                      "nameZh": "游戏目录测试", "nameEn": "QA Game Directory"})
        for index, key in enumerate(("GOMOKU", "MIND_SYNC", "DRAW_GUESS", "WORD_CHAIN")):
            path = f"{games_path}/games/{key}"
            root.call("PUT", path, {**original[path], "enabled": True, "sortOrder": index + 1,
                                     "nameZh": f"游戏 {index+1}", "nameEn": f"Game {index+1}"})
        # The tenant offers both apps. The invited member inherits only games.
        access_path = f"/tenants/{team.tenant}/access"
        assert user.call("GET", access_path)["permissions"] == ["games:room:play"]
        unscoped = Client()
        unscoped.login(member.username, member.secret)
        for session in (user, unscoped):
            assert set(applications(session)) == {"games"}
            assert_blocked(session, "GET", "/weight", "FORBIDDEN")
        team.set_player_permissions(["games:room:play", "weight:journal:use"])
        catalog = user.call("GET", CATALOG)
        assert [a["code"] for a in catalog] == ["weight", "games"]
        assert [(a["nameZh"], a["nameEn"]) for a in catalog] == [
            ("个人健康测试", "QA Personal Health"), ("游戏目录测试", "QA Game Directory")]
        child = catalog[1]["games"]
        assert [g["code"] for g in child] == ["GOMOKU", "MIND_SYNC", "DRAW_GUESS", "WORD_CHAIN"]
        assert [(g["nameZh"], g["nameEn"]) for g in child] == [(f"游戏 {n}", f"Game {n}") for n in range(1, 5)]
        print("PASS  Platform-only editing, three platform applications, four game entries, bilingual names and independent ordering")

        # Keep a completed room report as well as an unrelated live room for filtering checks.
        mind = team.room("MIND_SYNC")
        board = team.room("GOMOKU")
        mind.join(member)
        mind.start(team.owner)
        mind.act(team.owner, "SUBMIT_WORD", {"word": "星河"})
        assert mind.act(member, "SUBMIT_WORD", {"word": "星河"})["status"] == "FINISHED"
        reports_path = team.rooms_path.removesuffix("/rooms") + "/reports"
        report_ids = [r["id"] for r in user.call("GET", reports_path) if r["roomId"] == mind.id]
        assert report_ids
        prior = snapshot(root)
        root.call("PUT", mind_path, {**prior[mind_path], "enabled": False})
        assert {g["code"] for g in applications(user)["games"]["games"]} == GAME_KINDS - {"MIND_SYNC"}
        assert [r["id"] for r in user.call("GET", team.rooms_path)] == [board.id]
        assert user.call("GET", team.rooms_path + "?game=MIND_SYNC") == []
        assert not any(r["roomId"] == mind.id for r in user.call("GET", reports_path))
        for suffix in ("", "/preview", "/reports"):
            assert_blocked(user, "GET", mind.path + suffix, "GAME_DISABLED")
        assert_blocked(user, "POST", mind.path + "/actions", "GAME_DISABLED", {"type": "AGREE", "payload": {}})
        assert_blocked(user, "POST", team.rooms_path, "GAME_DISABLED", {"game": "MIND_SYNC", "name": "Rejected"})
        assert host.call("GET", board.path)["id"] == board.id
        assert not snapshot(root)[mind_path]["enabled"]

        remaining = GAME_KINDS - {"MIND_SYNC"}
        for kind in remaining:
            path = games_path + "/games/" + kind
            root.call("PUT", path, {**prior[path], "enabled": False})
        assert applications(user)["games"]["games"] == []
        assert not user.call("GET", team.rooms_path)
        for kind in remaining:
            path = games_path + "/games/" + kind
            root.call("PUT", path, prior[path])
        root.call("PUT", games_path, {**prior[games_path], "enabled": False})
        assert set(applications(user)) == {"weight"}
        for path in (team.rooms_path, board.path, board.path + "/preview", board.path + "/reports", reports_path):
            assert_blocked(host, "GET", path, "APP_DISABLED")
        assert_blocked(host, "POST", team.rooms_path, "APP_DISABLED", {"game": "GOMOKU", "name": "Rejected"})
        root.call("PUT", games_path, prior[games_path])
        assert "MIND_SYNC" not in {g["code"] for g in applications(host)["games"]["games"]}
        root.call("PUT", mind_path, prior[mind_path])
        assert {r["id"] for r in host.call("GET", team.rooms_path)} == {mind.id, board.id}
        assert [r["id"] for r in user.call("GET", reports_path) if r["roomId"] == mind.id] == report_ids
        limited.owner.client.denied("GET", limited.rooms_path)
        print("PASS  Per-game and parent switches cover lobby, direct rooms, writes and historical reports; tenant RBAC still applies")

        date = user.call("GET", "/weight")["today"]
        note = unique("retained")
        entry = user.call("PUT", "/weight/entries/" + date, {"weight": 73.25, "unit": "kg", "note": note})
        user.call("PUT", "/weight/profile", {"heightCm": 177, "goal": None})
        operations = [
            ("GET", "/weight", None), ("GET", "/weight/export.csv", None),
            ("PUT", "/weight/profile", {"heightCm": 160, "goal": None}),
            ("PUT", "/weight/entries/" + date, {"weight": 81, "unit": "kg"}),
            ("DELETE", "/weight/entries/" + date, None), ("DELETE", "/weight/entries", {"confirm": True}),
        ]
        team.set_player_permissions(["games:room:play"])
        assert set(applications(user)) == {"games"}
        for method, path, body in operations:
            assert_blocked(user, method, path, "FORBIDDEN", body)
        team.set_player_permissions(["games:room:play", "weight:journal:use"])
        assert user.call("GET", "/weight")["entries"] == [entry]
        root.call("PUT", weight_path, {**prior[weight_path], "enabled": False})
        assert set(applications(user)) == {"games"}
        for method, path, body in operations:
            assert_blocked(user, method, path, "APP_DISABLED", body)
        root.call("PUT", weight_path, prior[weight_path])
        after = user.call("GET", "/weight")
        assert after["entries"] == [entry] and after["profile"]["heightCm"] == 177
        assert not limited.owner.client.call("GET", "/weight")["entries"]
        print("PASS  Weight read, export, mutation and deletion guards; history and profile survive reactivation")
        tenant_code = unique("ledger-catalog")
        made = root.call("POST", "/platform/tenants", {
            "name": tenant_code, "code": tenant_code,
            "permissionCodes": ["ledger:book:read", "ledger:book:write"],
        })
        tenant = made["tenant"]["id"]
        bookkeeper = registered(made["inviteToken"], "bookkeeper").client
        bookkeeper.switch(tenant)
        book = "/tenants/" + tenant + "/ledger"
        wallet = bookkeeper.call("POST", book + "/accounts", {"name": "Wallet", "openingBalance": 100})
        ledger_path = ADMIN + "/ledger"
        root.call("PUT", ledger_path, {**prior[ledger_path], "enabled": False})
        assert "ledger" not in applications(bookkeeper)
        for suffix in ("/accounts", "/entries", "/stats", "/export.csv"):
            assert_blocked(bookkeeper, "GET", book + suffix, "APP_DISABLED")
        assert_blocked(bookkeeper, "POST", book + "/accounts", "APP_DISABLED", {"name": "Closed"})
        root.call("PUT", ledger_path, prior[ledger_path])
        assert "ledger" in applications(bookkeeper)
        assert bookkeeper.call("GET", book + "/accounts") == [wallet]
        print("PASS  Ledger switch covers reports, export and writes; balances survive reactivation")
    print("PASS  Restored original application settings")


if __name__ == "__main__":
    main()
