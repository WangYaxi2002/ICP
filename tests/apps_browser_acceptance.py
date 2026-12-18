"""Interact with the game lounge and weight tracker at desktop, tablet and phone sizes."""
import argparse
import os
import shutil
from urllib.parse import parse_qs, urlsplit

from playwright.sync_api import expect, sync_playwright

from game_fixtures import EnterprisePlayers, Room
from support import base_url, unique

DEVICES = (
    ("desktop", 1440, 960, False, "en-US"),
    ("tablet", 820, 1180, True, "zh-CN"),
    ("phone", 393, 852, True, "en-US"),
)


def fits(page):
    dimensions = page.evaluate("() => [document.documentElement.scrollWidth, window.innerWidth]")
    assert dimensions[0] <= dimensions[1] + 1, f"Horizontal overflow: {dimensions} on {urlsplit(page.url).path}"


def visit_room(page, team, room):
    page.goto(f"{base_url()}/t/{team.tenant}/games?room={room.id}")
    expect(page.get_by_test_id("game-back")).to_be_visible()


def authenticate(page, identity):
    page.goto(base_url() + "/login")
    page.get_by_test_id("username").fill(identity.username)
    page.get_by_test_id("password").fill(identity.secret)
    page.get_by_test_id("auth-submit").click()
    page.wait_for_url("**/t/**")


def weight(page, identity, locale):
    page.goto(base_url() + "/apps/weight")
    expect(page.get_by_test_id("weight-value")).to_be_visible()
    fits(page)
    alternate = "zh-CN" if locale == "en-US" else "en-US"
    page.get_by_test_id("weight-note").fill("首测 / browser")
    page.get_by_test_id("weight-unit").select_option("jin")
    page.get_by_test_id("weight-value").fill("150.5")
    page.get_by_test_id("locale").select_option(alternate)
    expect(page.get_by_test_id("weight-note")).to_have_value("首测 / browser")
    expect(page.get_by_test_id("weight-value")).to_have_value("150.5")
    page.get_by_test_id("weight-save").click()
    expect(page.get_by_test_id("weight-history")).to_contain_text("首测 / browser")
    page.get_by_test_id("weight-range").get_by_role("button").last.click()
    page.get_by_test_id("weight-settings").click()
    page.get_by_test_id("weight-height").fill("171")
    page.get_by_test_id("weight-goal-type").select_option("maintain")
    page.get_by_test_id("weight-start").fill("75")
    page.get_by_test_id("weight-target").fill("75")
    today = identity.client.call("GET", "/weight")["today"]
    page.get_by_test_id("weight-deadline").fill(today)
    page.get_by_test_id("weight-save-settings").click()
    expect(page.get_by_role("dialog")).to_have_count(0)
    snapshot = identity.client.call("GET", "/weight")
    assert snapshot["stats"]["latestKg"] == 75.25 and snapshot["goalStats"]["reached"]
    with page.expect_download() as downloading:
        page.get_by_test_id("weight-export").click()
    assert downloading.value.suggested_filename.endswith(".csv")
    page.get_by_test_id("locale").select_option(locale)
    fits(page)


def games(page, team, other, touch):
    owner = team.owner
    path = f"{base_url()}/t/{team.tenant}/games"
    page.goto(path)
    for key in ("MIND_SYNC", "WORD_CHAIN", "GOMOKU", "DRAW_GUESS"):
        expect(page.get_by_test_id("game-type-" + key)).to_be_visible()
    fits(page)
    page.get_by_test_id("game-type-MIND_SYNC").click()
    page.get_by_test_id("game-name").fill(unique("Browser"))
    page.get_by_test_id("game-create").click()
    page.wait_for_url("**/games?room=*")
    room_id = parse_qs(urlsplit(page.url).query)["room"][0]
    mind = Room(team.rooms_path + "/" + room_id, room_id)
    mind.join(other)
    page.get_by_test_id("game-start").click()
    page.get_by_test_id("game-word").fill("同舟")
    page.get_by_test_id("game-submit").click()
    expect(page.get_by_test_id("game-word")).to_have_count(0)
    assert mind.get(other)["state"]["entries"] == []
    mind.act(other, "SUBMIT_WORD", {"word": "同舟"})
    expect(page.get_by_test_id("game-panel")).to_contain_text("同舟", timeout=10000)
    fits(page)

    sentence = team.room("WORD_CHAIN")
    sentence.join(other)
    sentence.start(owner)
    visit_room(page, team, sentence)
    page.get_by_test_id("game-word").fill("春")
    page.get_by_test_id("game-submit").click()
    expect(page.get_by_test_id("game-word")).to_have_count(0)
    sentence.act(other, "SUBMIT_CHAR", {"character": "雨"})
    page.get_by_test_id("game-line").fill("春风化雨")
    page.get_by_test_id("game-submit").click()
    expect(page.get_by_test_id("game-line")).to_have_count(0)
    assert not sentence.get(other)["state"]["entries"]
    sentence.act(other, "SUBMIT_SENTENCE", {"sentence": "雨润新春"})
    expect(page.get_by_test_id("game-panel")).to_contain_text("雨润新春", timeout=10000)
    fits(page)

    chess = team.room("GOMOKU")
    chess.join(other)
    chess.start(owner)
    visit_room(page, team, chess)
    expect(page.locator("button[data-cell]")).to_have_count(225)
    cell = page.locator('button[data-cell="112"]')
    cell.tap() if touch else cell.click()
    expect(cell.locator(".go-stone")).to_have_count(1)
    assert len(chess.get(other)["state"]["moves"]) == 1
    fits(page)

    draw = team.room("DRAW_GUESS")
    draw.join(other)
    draw.start(owner)
    visit_room(page, team, draw)
    expect(page.locator(".prompt-options button")).to_have_count(3)
    page.locator(".prompt-options button").first.click()
    canvas = page.locator("svg.drawable")
    expect(canvas).to_be_visible()
    canvas.scroll_into_view_if_needed()
    bounds = canvas.bounding_box()
    x, y = bounds["x"] + bounds["width"] * .3, bounds["y"] + bounds["height"] * .4
    if touch:
        cdp = page.context.new_cdp_session(page)
        try:
            for event, positions in [
                ("touchStart", [(x, y)]), ("touchMove", [(x + 25, y + 18)]), ("touchEnd", []),
            ]:
                cdp.send("Input.dispatchTouchEvent", {"type": event, "touchPoints": [{"x": a, "y": b} for a, b in positions]})
        finally:
            cdp.detach()
    else:
        page.mouse.move(x, y)
        page.mouse.down()
        page.mouse.move(x + 25, y + 18, steps=4)
        page.mouse.up()
    expect(canvas.locator("g polyline")).to_have_count(1)
    published = draw.get(other)
    assert len(published["state"]["strokes"]) == 1 and not published["state"].get("word")
    selected = draw.get(owner)["state"]["word"]
    draw.act(other, "guess", {"text": selected})
    expect(page.locator(".prompt-strip")).to_be_visible()
    fits(page)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", choices=[d[0] for d in DEVICES], help="Run a single viewport")
    requested = parser.parse_args().device
    executable = os.getenv("ICP_CHROMIUM") or shutil.which("chromium") or shutil.which("google-chrome")
    with sync_playwright() as p:
        browser = p.chromium.launch(executable_path=executable)
        try:
            for device, width, height, touch, locale in DEVICES:
                if requested and device != requested:
                    continue
                team = EnterprisePlayers.create()
                other = team.recruit()
                context = browser.new_context(locale=locale, viewport={"width": width, "height": height},
                                              is_mobile=device == "phone", has_touch=touch)
                try:
                    page = context.new_page()
                    page.set_default_timeout(15000)
                    errors = []
                    page.on("pageerror", lambda e: errors.append(str(e)))
                    authenticate(page, team.owner)
                    weight(page, team.owner, locale)
                    games(page, team, other, touch)
                    assert not errors, errors
                    print(f"PASS  {device} {width}×{height}: language switch, weight form/goal/export, game room, words, board and drawing")
                finally:
                    context.close()
        finally:
            browser.close()


if __name__ == "__main__":
    main()
