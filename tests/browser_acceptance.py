"""Verify the same first-run workflow in both shipped locales using Chromium."""
import json
import os
import shutil

from playwright.sync_api import expect, sync_playwright

from support import ROOT, Client, base_url, company, password, platform, registered, unique


def workflow(browser, locale):
    root = platform()
    a = company(root, "web-a")
    b = company(root, "web-b")
    aid, bid = a["tenant"]["id"], b["tenant"]["id"]
    username, secret = unique("web-owner"), password()
    alternate = "en-US" if locale == "zh-CN" else "zh-CN"
    member_label = "成员管理" if locale == "zh-CN" else "Members"
    context = browser.new_context(locale=locale, viewport={"width": 1440, "height": 960})
    page = context.new_page()
    page.set_default_timeout(12000)
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))

    def switch_lang(lang):
        dialog = page.get_by_role("dialog")
        scope = dialog if dialog.count() and dialog.is_visible() else page
        scope.get_by_test_id("locale").select_option(lang)
        expect(page.locator("html")).to_have_attribute("lang", lang)

    picker = page.get_by_test_id("workspace")
    menu = page.get_by_role("menu")

    def open_workspaces():
        picker.click()
        expect(menu).to_be_in_viewport(ratio=1)
        trigger = picker.bounding_box()
        assert menu.bounding_box()["y"] >= trigger["y"] + trigger["height"]

    def choose_workspace(tenant_id):
        open_workspaces()
        page.get_by_test_id("workspace-option-" + tenant_id).click()
        page.wait_for_url(f"**/t/{tenant_id}/**")
        expect(menu).to_be_hidden()

    try:
        page.goto(base_url() + "/invite/" + a["inviteToken"])
        expect(page.locator("html")).to_have_attribute("lang", locale)
        expect(page.get_by_text(a["tenant"]["name"], exact=True).first).to_be_visible()
        page.get_by_test_id("invite-register").click()
        page.get_by_test_id("username").fill(username)
        page.get_by_test_id("password").fill(secret)
        switch_lang(alternate)
        expect(page.get_by_test_id("username")).to_have_value(username)
        expect(page.get_by_test_id("password")).to_have_value(secret)
        switch_lang(locale)
        page.get_by_test_id("auth-submit").click()
        page.get_by_test_id("invite-accept").click()
        page.wait_for_url(f"**/t/{aid}/**")
        expect(picker).to_be_disabled()

        page.goto(base_url() + "/invite/" + b["inviteToken"])
        page.get_by_test_id("invite-accept").click()
        page.wait_for_url(f"**/t/{bid}/**")
        choose_workspace(aid)
        expect(page.get_by_role("navigation").get_by_role("link", name=member_label, exact=True)).to_be_visible()

        # Preserve persisted locale and the active view through a reload.
        switch_lang(alternate)
        page.reload()
        expect(page.get_by_test_id("locale")).to_have_value(alternate)
        switch_lang(locale)
        expect(page.get_by_role("navigation").get_by_role("link", name=member_label, exact=True)).to_be_visible()

        toggle = page.get_by_test_id("toggle-sidebar")
        toggle.click()
        expect(toggle).to_have_attribute("aria-expanded", "false")
        page.reload()
        expect(toggle).to_have_attribute("aria-expanded", "false")
        open_workspaces()
        page.keyboard.press("Escape")
        expect(menu).to_be_hidden()
        member_link = page.get_by_role("navigation").get_by_role("link", name=member_label, exact=True)
        expect(member_link).to_be_visible()
        page.set_viewport_size({"width": 375, "height": 812})
        opener = page.locator(".crumbs button[aria-controls=workspace-sidebar]:visible")
        expect(member_link).not_to_be_visible()
        opener.click()
        expect(member_link).to_be_visible()
        open_workspaces()
        expect(page.get_by_test_id("workspace-option-" + aid)).to_have_attribute("aria-current", "true")
        page.keyboard.press("Escape")
        expect(menu).to_be_hidden()
        expect(picker).to_be_focused()
        page.keyboard.press("Escape")
        expect(opener).to_be_focused()
        expect(member_link).not_to_be_visible()
        opener.click()
        member_link.click()
        page.wait_for_url(f"**/t/{aid}/members")
        expect(member_link).not_to_be_visible()
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        page.set_viewport_size({"width": 1440, "height": 960})
        toggle.click()
        expect(toggle).to_have_attribute("aria-expanded", "true")
        print(f"PASS  {locale}: persistent desktop sidebar, mobile navigation and keyboard focus")

        # Log in via the normal entry point as a returning, multi-tenant user.
        messages = {lang: json.loads((ROOT / "web/src/locales" / (lang + ".json")).read_text()) for lang in (locale, alternate)}
        context.clear_cookies()
        page.goto(base_url() + "/login")
        page.get_by_test_id("auth-submit").click()
        expect(page.get_by_role("alert")).to_contain_text(messages[locale]["auth"]["missingUsername"])
        page.get_by_test_id("username").fill(username)
        page.get_by_test_id("password").fill(password())
        page.get_by_test_id("auth-submit").click()
        expect(page.get_by_role("alert")).to_contain_text(messages[locale]["errors"]["INVALID_CREDENTIALS"])
        switch_lang(alternate)
        expect(page.get_by_role("alert")).to_contain_text(messages[alternate]["errors"]["INVALID_CREDENTIALS"])
        switch_lang(locale)
        page.get_by_test_id("password").fill(secret)
        page.get_by_test_id("auth-submit").click()
        page.wait_for_url("**/t/**")
        choose_workspace(aid)
        owner = Client()
        owner.login(username, secret)
        owner.switch(aid)
        seed = owner.role(aid, unique("base"), ["icp:member:read"])
        candidate = registered(owner.invite(aid, seed["id"]), "web-member")
        candidate.client.switch(aid)
        candidate.client.denied("GET", f"/tenants/{aid}/audit")

        page.goto(base_url() + f"/t/{aid}/roles")
        expect(page.get_by_role("combobox", name="每页条数" if locale == "zh-CN" else "Rows per page")).to_be_visible()
        page.get_by_test_id("admin-create").click()
        role_name = unique("Web-Audit")
        page.get_by_test_id("admin-field-name").fill(role_name)
        page.locator('input[type=checkbox][value="icp:audit:read"]').check()
        switch_lang(alternate)
        expect(page.get_by_test_id("admin-field-name")).to_have_value(role_name)
        expect(page.locator('input[type=checkbox][value="icp:audit:read"]')).to_be_checked()
        switch_lang(locale)
        page.get_by_test_id("admin-save").click()
        role_row = page.get_by_test_id("admin-row").filter(has_text=role_name)
        expect(role_row).to_be_visible()
        role_id = next(r["id"] for r in owner.call("GET", f"/tenants/{aid}/roles") if r["name"] == role_name)

        page.goto(base_url() + f"/t/{aid}/members")
        row = page.get_by_test_id("admin-row").filter(has_text=candidate.username)
        row.get_by_test_id("admin-edit").click()
        page.locator(f'input[type=checkbox][value="{role_id}"]').check()
        page.get_by_test_id("admin-save").click()
        expect(row).to_contain_text(role_name)
        assert candidate.client.call("GET", f"/tenants/{aid}/audit")
        assert not errors, errors
        print(f"PASS  {locale}: invitation, sign-in, enterprise switch, dynamic menu, locale persistence, role creation and member grant")
    finally:
        context.close()


def main():
    executable = os.getenv("ICP_CHROMIUM") or shutil.which("chromium") or shutil.which("google-chrome")
    with sync_playwright() as p:
        browser = p.chromium.launch(executable_path=executable, headless=True)
        try:
            for locale in ("zh-CN", "en-US"):
                workflow(browser, locale)
        finally:
            browser.close()


if __name__ == "__main__":
    main()
