"""Verify platform editing and resulting launchers in a separate real user session."""
import os
import shutil

from playwright.sync_api import expect, sync_playwright

from app_catalog_acceptance import ADMIN, require_test_instance, restored_catalog, snapshot
from game_fixtures import EnterprisePlayers
from support import base_url, platform, setting


def login(page, username, password, destination):
    page.goto(base_url() + "/login")
    page.get_by_test_id("username").fill(username)
    page.get_by_test_id("password").fill(password)
    page.get_by_test_id("auth-submit").click()
    page.wait_for_url(destination)


def editor(page, code):
    page.get_by_test_id("app-admin-row-" + code).get_by_test_id("app-admin-edit").click()
    dialog = page.get_by_role("dialog")
    expect(dialog).to_be_visible()
    return dialog


def save(dialog):
    dialog.get_by_test_id("app-admin-save").click()
    expect(dialog).to_have_count(0)


def run(browser):
    root = platform()
    team = EnterprisePlayers.create()
    member = team.recruit("catalog-browser")
    with restored_catalog(root):
        admin_context = browser.new_context(locale="en-US", viewport={"width": 1440, "height": 960})
        user_context = browser.new_context(locale="en-US", viewport={"width": 1440, "height": 960})
        try:
            admin = admin_context.new_page()
            viewer = user_context.new_page()
            errors = []
            for page in (admin, viewer):
                page.set_default_timeout(12000)
                page.on("pageerror", lambda e: errors.append(str(e)))
            login(admin, setting("ICP_ADMIN_USERNAME", "admin"), setting("ICP_ADMIN_PASSWORD"), "**/p/overview")
            admin.goto(base_url() + "/p/apps")
            expect(admin.get_by_test_id("app-admin-edit")).to_have_count(7)
            expect(admin.get_by_test_id("app-admin-row-ledger")).to_be_visible()
            admin.get_by_test_id("app-admin-game-toggle").click()
            expect(admin.get_by_test_id("app-admin-row-GOMOKU")).to_be_hidden()
            admin.get_by_test_id("app-admin-game-toggle").click()
            form = editor(admin, "weight")
            form.get_by_test_id("app-admin-name-en").fill("")
            form.get_by_test_id("app-admin-save").click()
            expect(form.get_by_role("alert")).to_be_visible()
            form.get_by_test_id("app-admin-name-en").fill("QA Weight Journal")
            form.get_by_test_id("app-admin-name-zh").fill("验收体重手册")
            form.get_by_test_id("app-admin-order").fill("-100")
            form.get_by_test_id("locale").select_option("zh-CN")
            expect(form.get_by_test_id("app-admin-name-en")).to_have_value("QA Weight Journal")
            save(form)
            expect(admin.get_by_test_id("app-admin-row-weight")).to_contain_text("验收体重手册")
            game = editor(admin, "GOMOKU")
            game.get_by_test_id("app-admin-name-en").fill("QA Five Stones")
            game.get_by_test_id("app-admin-name-zh").fill("验收五子棋")
            game.get_by_test_id("app-admin-order").fill("-1000")
            save(game)

            login(viewer, member.username, member.secret, "**/t/**")
            viewer.goto(base_url() + "/p/apps")
            viewer.wait_for_url("**/t/**")
            expect(viewer.get_by_test_id("overview-app-games")).to_be_visible()
            expect(viewer.get_by_test_id("app-admin-edit")).to_have_count(0)
            # The enterprise offers both apps, but this role only grants games.
            nav = viewer.get_by_role("navigation")
            expect(nav.locator('a[href$="/games"]')).to_be_visible()
            expect(nav.locator('a[href="/apps/weight"]')).to_have_count(0)
            expect(viewer.get_by_test_id("overview-app-weight")).to_have_count(0)
            viewer.goto(base_url() + "/apps/weight")
            expect(viewer.get_by_role("heading", level=1)).to_have_text("App unavailable")
            expect(viewer.get_by_test_id("weight-value")).to_have_count(0)

            team.set_player_permissions(["games:room:play", "weight:journal:use"])
            viewer.reload()
            expect(viewer.get_by_role("heading", level=1)).to_have_text("QA Weight Journal")
            expect(viewer.get_by_test_id("weight-value")).to_be_visible()
            viewer.get_by_test_id("locale").select_option("zh-CN")
            expect(viewer.get_by_role("heading", level=1)).to_have_text("验收体重手册")
            expect(nav.get_by_role("link", name="验收体重手册", exact=True)).to_be_visible()
            lobby = f"{base_url()}/t/{team.tenant}/games"
            viewer.goto(lobby)
            first = viewer.locator('[data-testid^="game-type-"]').first
            expect(first).to_have_attribute("data-testid", "game-type-GOMOKU")
            expect(first).to_contain_text("验收五子棋")

            board = team.room("GOMOKU")
            board.join(member)
            board.start(team.owner)
            viewer.goto(lobby + "?room=" + board.id)
            expect(viewer.locator("button[data-cell]")).to_have_count(225)
            form = editor(admin, "GOMOKU")
            form.get_by_test_id("app-admin-enabled").select_option("false")
            save(form)
            # The already-open room refreshes on its normal heartbeat.
            expect(viewer.get_by_role("alert")).to_be_visible(timeout=15000)
            expect(viewer.locator("button[data-cell]")).to_have_count(0)
            viewer.goto(lobby)
            expect(viewer.get_by_test_id("game-type-MIND_SYNC")).to_be_visible()
            expect(viewer.get_by_test_id("game-type-GOMOKU")).to_have_count(0)
            form = editor(admin, "weight")
            form.get_by_test_id("app-admin-enabled").select_option("false")
            save(form)
            viewer.goto(base_url() + "/apps/weight")
            expect(viewer.get_by_role("heading", level=1)).to_have_text("子应用暂不可用")
            expect(viewer.get_by_test_id("weight-value")).to_have_count(0)
            expect(nav.get_by_role("link", name="验收体重手册", exact=True)).to_have_count(0)
            form = editor(admin, "games")
            form.get_by_test_id("app-admin-enabled").select_option("false")
            save(form)
            expect(admin.get_by_test_id("app-admin-row-MIND_SYNC")).to_contain_text("父应用已停用")
            viewer.goto(lobby)
            expect(viewer.get_by_role("heading", level=1)).to_have_text("子应用暂不可用")
            expect(viewer.get_by_test_id("game-create")).to_have_count(0)
            form = editor(admin, "games")
            form.get_by_test_id("app-admin-enabled").select_option("true")
            save(form)
            viewer.reload()
            expect(viewer.get_by_test_id("game-create")).to_be_visible()
            expect(viewer.get_by_test_id("game-type-GOMOKU")).to_have_count(0)
            assert not snapshot(root)[ADMIN + "/weight"]["enabled"]
            assert not errors, errors
        finally:
            admin_context.close()
            user_context.close()
    print("PASS  Real browser platform catalog editing, localized names and ordering, member routes, live room removal and disabled app deep link")


def main():
    require_test_instance()
    executable = os.getenv("ICP_CHROMIUM") or shutil.which("chromium") or shutil.which("google-chrome")
    with sync_playwright() as driver:
        browser = driver.chromium.launch(executable_path=executable)
        try:
            run(browser)
        finally:
            browser.close()


if __name__ == "__main__":
    main()
