"""Exercise game heartbeats and late responses in the built Vue app. Build web/ first."""

import shutil
import threading
from collections import Counter
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

TENANT = "00000000-0000-4000-8000-000000000001"
SECOND_TENANT = "00000000-0000-4000-8000-000000000002"
WORD = "00000000-0000-4000-8000-000000000003"
DRAW = "00000000-0000-4000-8000-000000000004"
KINDS = {
    "MIND_SYNC": "Mind Sync",
    "WORD_CHAIN": "Word Chain",
    "GOMOKU": "Gomoku",
    "DRAW_GUESS": "Draw & Guess",
}
DIST = Path(__file__).resolve().parents[1] / "web/dist"


class StaticApp(SimpleHTTPRequestHandler):
    def do_GET(self):
        if not Path(self.translate_path(self.path)).is_file():
            self.path = "/index.html"
        super().do_GET()

    def log_message(self, *args):
        pass


def item(code, name, order=0):
    return {"code": code, "nameZh": name, "nameEn": name, "enabled": True, "sortOrder": order}


class GameApi:
    def __init__(self):
        self.hits = Counter()
        self.tenant = TENANT
        self.actions = []
        self.create = None
        self.disabled = False
        self.waiting = False
        self.guest_online = True

    def me(self):
        teams = [
            {"tenantId": t, "tenantName": name, "roleIds": [], "roleNames": []}
            for t, name in [(TENANT, "Original team"), (SECOND_TENANT, "Other team")]
        ]
        return {
            "id": "artist",
            "username": "Artist",
            "platformAdmin": False,
            "mustChangePassword": False,
            "activeTenantId": self.tenant,
            "memberships": teams,
        }

    def room(self, rid):
        drawing = rid == DRAW
        phase = "DRAW" if drawing else "WORD_ENTRY"
        seq = self.hits[rid]
        state = (
            {
                "artist": "artist",
                "turnNumber": 1,
                "totalTurns": 2,
                "strokes": [],
                "scores": [],
                "messages": [],
                "history": [],
                "solved": [],
            }
            if drawing
            else {"phase": phase, "round": 1, "allowed": ["SUBMIT_WORD"], "players": ["artist", "guest"]}
        )
        return {
            "id": rid,
            "game": "DRAW_GUESS" if drawing else "MIND_SYNC",
            "name": "Studio" if drawing else "Word room",
            "hostId": "artist",
            "status": "WAITING" if self.waiting else "RUNNING",
            "phase": phase,
            "phaseSeq": 1,
            "version": 1,
            "state": state,
            "deadlineAt": None,
            "settings": {},
            "minPlayers": 2,
            "maxPlayers": 6,
            "myRole": "PLAYER",
            "members": [
                {"id": "artist", "name": "Artist", "role": "PLAYER", "online": True},
                {"id": "guest", "name": f"Guest {seq}", "role": "PLAYER", "online": self.guest_online},
            ],
        }

    def handle(self, route):
        path = urlsplit(route.request.url).path
        part = path.rsplit("/", 1)[-1]
        self.hits[part] += 1
        if part == "me":
            body = self.me()
        elif part == "access":
            body = {
                "tenant": {"id": self.tenant, "name": "Team"},
                "roles": [],
                "permissions": ["games:room:play"],
                "menus": [
                    {
                        "id": "games",
                        "parentId": None,
                        "route": "games",
                        "nameZh": "游戏",
                        "nameEn": "Games",
                        "sortOrder": 0,
                        "permissionCode": "games:room:play",
                        "enabled": True,
                    }
                ],
            }
        elif part == "catalog":
            games = [
                item(k, n, i)
                for i, (k, n) in enumerate(KINDS.items())
                if not (self.disabled and k == "MIND_SYNC")
            ]
            body = [dict(**item("games", "Games"), games=games)]
        elif part == "csrf":
            body = {"token": "test", "headerName": "X-Test-CSRF"}
        elif part == "switch-tenant":
            self.tenant = route.request.post_data_json["tenantId"]
            body = self.me()
        elif part == "reports":
            body = []
        elif part == "rooms" and route.request.method == "POST":
            self.create = route
            return
        elif part == "rooms":
            body = [self.room(WORD), self.room(DRAW)]
        elif part == "actions":
            self.actions.append(route.request.post_data_json)
            body = self.room(DRAW)
        elif part in (WORD, DRAW, "preview"):
            room_id = path.split("/")[-2] if part == "preview" else part
            if room_id == WORD and self.disabled:
                route.fulfill(status=403, json={"code": "GAME_DISABLED"})
                return
            body = self.room(room_id)
        else:
            body = []
        route.fulfill(json=body)


def next_snapshot(page, api, room):
    current = api.hits[room]
    page.clock.fast_forward(3500)
    expect(page.locator(".game-players-list")).to_contain_text(f"Guest {current + 1}")


def run(browser, origin):
    page = browser.new_page(locale="en-US", has_touch=True, viewport={"width": 393, "height": 852})
    api = GameApi()
    page.route("**/api/v1/**", api.handle)
    url = origin + "/t/" + TENANT + "/games"
    page.goto(url)
    for width in (393, 820, 1440):
        page.set_viewport_size({"width": width, "height": 900})
        expect(page.locator(".game-choice")).to_have_count(4)
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
    page.set_viewport_size({"width": 393, "height": 852})
    page.clock.install()
    api.waiting = True
    api.guest_online = False
    page.goto(f"{url}?room={WORD}")
    expect(page.get_by_test_id("game-start")).to_be_disabled()
    expect(page.locator(".game-rule-summary")).to_contain_text("Guest")
    api.guest_online = True
    next_snapshot(page, api, WORD)
    expect(page.get_by_test_id("game-start")).to_be_enabled()
    page.get_by_test_id("game-leave-open").click()
    expect(page.get_by_role("dialog")).to_be_visible()
    api.waiting = False
    next_snapshot(page, api, WORD)
    expect(page.get_by_role("dialog")).to_have_count(0)
    field = page.get_by_test_id("game-word")
    field.fill("unsent draft")
    with page.expect_response("**/reports"):
        page.locator(".game-report button[aria-expanded]").click()
    metadata = api.hits["catalog"], api.hits["reports"]
    for _ in range(2):
        next_snapshot(page, api, WORD)
    expect(field).to_have_value("unsent draft")
    assert (api.hits["catalog"], api.hits["reports"]) == metadata

    page.evaluate("""Object.defineProperty(document, 'hidden', {value:true,configurable:true});
                     document.dispatchEvent(new Event('visibilitychange'))""")
    before = api.hits[WORD]
    page.clock.fast_forward(14000)
    assert api.hits[WORD] == before
    page.evaluate("""delete document.hidden; document.dispatchEvent(new Event('visibilitychange'))""")
    expect(page.locator(".game-players-list")).to_contain_text(f"Guest {before + 1}")
    api.disabled = True
    page.clock.fast_forward(3500)
    expect(field).to_have_count(0)
    expect(page.get_by_role("alert")).to_be_visible()
    api.disabled = False

    page.goto(f"{url}?room={DRAW}")
    canvas = page.locator("svg.drawable")
    canvas.scroll_into_view_if_needed()
    bounds = canvas.bounding_box()
    touch = page.context.new_cdp_session(page)
    x, y = bounds["x"] + 10, bounds["y"] + 10
    touch.send("Input.dispatchTouchEvent", {"type": "touchStart", "touchPoints": [{"x": x, "y": y}]})
    next_snapshot(page, api, DRAW)
    touch.send(
        "Input.dispatchTouchEvent", {"type": "touchMove", "touchPoints": [{"x": x + 55, "y": y + 40}]}
    )
    # The next stroke may already be complete while the first is still being saved.
    delayed = []
    page.route("**/actions", lambda route: delayed.append(route), times=1)
    with page.expect_request("**/actions"):
        touch.send("Input.dispatchTouchEvent", {"type": "touchEnd", "touchPoints": []})
    touch.send("Input.dispatchTouchEvent", {"type": "touchStart", "touchPoints": [{"x": x + 30, "y": y}]})
    touch.send("Input.dispatchTouchEvent", {"type": "touchEnd", "touchPoints": []})
    assert not api.actions
    with page.expect_request("**/actions"):
        api.handle(delayed[0])
    expect(page.get_by_test_id("game-back")).to_be_enabled()
    stroke, second = api.actions
    assert second["type"] == "stroke"
    assert second["payload"]["points"][0][0] > stroke["payload"]["points"][0][0]
    assert stroke["type"] == "stroke" and len(stroke["payload"]["points"]) >= 2
    assert all(0 <= coord <= 1 for point in stroke["payload"]["points"] for coord in point)

    page.set_viewport_size({"width": 1440, "height": 900})
    page.get_by_test_id("game-back").click()
    with page.expect_request(lambda r: r.url.endswith("/rooms") and r.method == "POST"):
        page.get_by_test_id("game-create").click()
    page.get_by_test_id("workspace").click()
    page.get_by_test_id("workspace-option-" + SECOND_TENANT).click()
    page.wait_for_url("**/t/" + SECOND_TENANT + "/overview")
    with page.expect_response(lambda r: r.url.endswith("/rooms") and r.request.method == "POST"):
        api.create.fulfill(json=api.room(WORD))
    page.evaluate("() => new Promise(r => setTimeout(r, 30))")
    assert page.url.endswith("/t/" + SECOND_TENANT + "/overview"), page.url
    page.close()


if __name__ == "__main__":
    assert (DIST / "index.html").is_file(), "Run npm run build in web/ first"
    server = ThreadingHTTPServer(("127.0.0.1", 0), partial(StaticApp, directory=str(DIST)))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        with sync_playwright() as app:
            browser = app.chromium.launch(executable_path=shutil.which("chromium"))
            run(browser, f"http://127.0.0.1:{server.server_port}")
            browser.close()
    finally:
        server.shutdown()
        server.server_close()
    print(
        "PASS responsive lobby, offline seats, stable drafts, scoped polling, revocation, queued touch strokes, and late tenant responses"
    )
