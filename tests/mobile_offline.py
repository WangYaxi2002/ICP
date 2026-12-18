"""Exercise offline-first APK flows against an isolated ICP and a second API session."""

import re
from datetime import date, timedelta

from app_catalog_acceptance import require_test_instance
from ledger_acceptance import WEIGHT, Company, open_account
from mobile_browser import field
from mobile_native import LOCAL, devices
from playwright.sync_api import expect
from support import base_url


def enter_local(device):
    device.set_online(False)
    device.page.goto(LOCAL)
    device.page.get_by_test_id("use-local").tap()
    assert not device.address


def directories(page, account, opening, category):
    page.get_by_test_id("mobile-ledger-tab-directories").tap()
    for kind, name in [("accounts", account), ("categories", category)]:
        page.get_by_test_id("mobile-ledger-directory-" + kind).tap()
        page.get_by_test_id("mobile-ledger-directory-new").tap()
        field(page, "mobile-ledger-name").fill(name)
        if kind == "accounts":
            field(page, "mobile-ledger-amount").fill(opening)
        page.get_by_test_id("mobile-ledger-save").tap()
        expect(page.get_by_text(name, exact=True).first).to_be_visible()


def edit_expense(page, note):
    page.locator(".ml-row").filter(has=page.get_by_text(note, exact=True)).tap()
    page.get_by_test_id("mobile-ledger-entry-edit").tap()


def expense(page, amount, note, previous=None):
    if previous:
        edit_expense(page, previous)
    else:
        page.get_by_test_id("mobile-ledger-new").tap()
    field(page, "mobile-ledger-amount").fill(amount)
    field(page, "mobile-ledger-note").fill(note)
    page.get_by_test_id("mobile-ledger-save").tap()
    expect(page.get_by_text(note, exact=True)).to_be_visible()


def check_in(page, day, kg, note, edit=False):
    page.get_by_test_id("weight-edit-" + day if edit else "weight-new").tap()
    field(page, "weight-value").fill(kg)
    if not edit:
        field(page, "weight-date").fill(day)
    field(page, "weight-note").fill(note)
    page.get_by_test_id("weight-save").tap()
    expect(page.get_by_test_id("weight-entry-" + day)).to_contain_text(note)


def first_launch(ledger, weight):
    enter_local(ledger)
    page = ledger.page
    directories(page, "零用钱", "200", "餐饮")
    page.get_by_test_id("mobile-ledger-tab-entries").tap()
    expense(page, "15.25", "本机早餐")
    page.reload()
    expect(page.get_by_test_id("mobile-ledger-balance")).to_contain_text("184.75")
    page.get_by_test_id("mobile-ledger-tab-entries").tap()
    ledger.export("mobile-ledger-export", "本机早餐")

    enter_local(weight)
    journal = weight.page
    journal.get_by_test_id("weight-tab-history").tap()
    today = journal.evaluate("new Date(Date.now() + 8 * 3600000).toISOString().slice(0, 10)")
    yesterday = (date.fromisoformat(today) - timedelta(days=1)).isoformat()
    check_in(journal, yesterday, "67.25", "本机体重")
    journal.reload()
    expect(journal.locator(".wm-hero-value")).to_contain_text("67.25")
    journal.get_by_test_id("weight-tab-profile").tap()
    weight.export("weight-export", "本机体重")
    for device in (ledger, weight):
        assert device.db.execute("SELECT 1 FROM storage WHERE address=''").fetchone()
    print("PASS  Fresh APKs work without a server, account or network, including restart and CSV")
    return today, yesterday


def import_data(ledger, weight, team):
    user = team.owner
    for device in (ledger, weight):
        device.set_online(True)
        page = device.page
        page.get_by_test_id("connect-cloud").tap()
        device.connect()
        device.sign_in(user.username, user.secret)
        expect(page.get_by_test_id("import-local")).to_be_visible()
        if device is weight:
            page.get_by_test_id("skip-import").tap()
            expect(page.get_by_test_id("import-local")).to_be_hidden()
            device.wait_for_sync()
            assert user.client.call("GET", "/weight")["entries"] == []
            page.get_by_test_id("sync-details").tap()
            page.get_by_test_id("open-import").tap()
        page.get_by_test_id("import-local").tap()
        if device is ledger:
            expect(page.get_by_test_id("mobile-ledger-balance")).to_contain_text("184.75")
        else:
            expect(page.locator(".wm-hero-value")).to_contain_text("67.25")
        device.wait_for_sync()
        assert not device.db.execute(
            "SELECT 1 FROM storage WHERE instr(value, ?)", (user.secret,)
        ).fetchone()
    assert [e["note"] for e in user.client.call("GET", "/weight")["entries"]] == ["本机体重"]
    rows = user.client.call("GET", team.ledger + "/entries")
    assert rows["total"] == 1 and rows["items"][0]["note"] == "本机早餐"
    print("PASS  Skipping device import leaves the cloud untouched until import is requested")


def auto_sync(page, before, after):
    page.get_by_test_id("sync-details").tap()
    toggle = page.get_by_test_id("auto-sync")
    expect(toggle).to_have_attribute("role", "switch")
    expect(toggle).to_have_attribute("aria-checked", str(before).lower())
    if before != after:
        toggle.tap()
        expect(toggle).to_have_attribute("aria-checked", str(after).lower())
    page.get_by_test_id("close-sync").tap()
    expect(toggle).to_be_hidden()


def disconnected_edits(ledger, weight, today, yesterday):
    auto_sync(weight.page, before=True, after=False)
    ledger.set_online(False)
    weight.set_online(False)
    page, journal = ledger.page, weight.page
    page.get_by_test_id("mobile-ledger-tab-entries").tap()
    expense(page, "10.75", "离线午餐")
    directories(page, "公交卡", "50", "交通")
    journal.get_by_test_id("weight-tab-history").tap()
    check_in(journal, today, "66.75", "离线体重")

    for device in (ledger, weight):
        device.page.reload()
        expect(device.page.get_by_test_id("sync-status")).to_have_attribute(
            "data-pending", re.compile(r"^[1-9]\d*$")
        )
    auto_sync(journal, before=False, after=False)
    page.get_by_test_id("mobile-ledger-tab-entries").tap()
    expense(page, "12.75", "修订午餐", "离线午餐")
    edit_expense(page, "本机早餐")
    page.get_by_test_id("mobile-ledger-remove").tap()
    page.get_by_test_id("mobile-ledger-confirm-remove").tap()
    expect(page.get_by_text("本机早餐", exact=True)).to_have_count(0)
    page.get_by_test_id("mobile-ledger-tab-overview").tap()
    expect(page.get_by_test_id("mobile-ledger-balance")).to_contain_text("237.25")
    journal.get_by_test_id("weight-tab-history").tap()
    check_in(journal, today, "65.75", "修订体重", edit=True)
    journal.get_by_test_id("weight-delete-" + yesterday).tap()
    journal.get_by_test_id("weight-confirm").tap()
    expect(journal.get_by_test_id("weight-entry-" + yesterday)).to_have_count(0)
    journal.get_by_test_id("weight-tab-trend").tap()
    expect(journal.locator(".wm-quickstats")).to_contain_text("65.75")


def reconnect(ledger, weight, team, today):
    client = team.owner.client
    assert client.call("GET", team.ledger + "/stats")["expense"] == 15.25
    assert len(client.call("GET", team.ledger + "/accounts")) == 1
    assert client.call("GET", "/weight")["stats"]["latestKg"] == 67.25
    weight.set_online(True)
    ledger.set_online(True)
    ledger.wait_for_sync()
    expect(weight.page.get_by_test_id("sync-status")).to_have_attribute(
        "data-pending", re.compile(r"^[1-9]\d*$")
    )
    assert client.call("GET", "/weight")["stats"]["latestKg"] == 67.25
    weight.page.get_by_test_id("sync-now").tap()
    weight.wait_for_sync()
    accounts = {a["name"]: a for a in client.call("GET", team.ledger + "/accounts")}
    assert {k: v["balance"] for k, v in accounts.items()} == {"零用钱": 187.25, "公交卡": 50}
    categories = client.call("GET", team.ledger + "/categories")
    assert {c["name"] for c in categories} == {"餐饮", "交通"}
    rows = client.call("GET", team.ledger + "/entries")
    assert rows["total"] == 1
    entry = rows["items"][0]
    assert (entry["amount"], entry["note"]) == (12.75, "修订午餐")
    assert entry["accountId"] == accounts["零用钱"]["id"]
    history = client.call("GET", "/weight")["entries"]
    assert [(e["kg"], e["note"], e["date"]) for e in history] == [(65.75, "修订体重", today)]
    print("PASS  Pending edits survive a reload. Only the ledger syncs automatically on reconnect")

    weight.page.get_by_test_id("weight-tab-history").tap()
    check_in(weight.page, today, "65.5", "手动模式打卡", edit=True)
    assert client.call("GET", "/weight")["stats"]["latestKg"] == 65.75
    auto_sync(weight.page, before=False, after=True)
    weight.wait_for_sync()
    assert client.call("GET", "/weight")["stats"]["latestKg"] == 65.5
    print("PASS  Manual sync uploads queued edits and turning automatic sync back on resumes uploads")

    path = team.ledger + "/entries/" + entry["id"]
    body = {key: entry[key] for key in ("accountId", "type", "date", "amount")}
    remote = client.call(
        "PUT", path, {**body, "note": "网页午餐", "expectedUpdatedAt": entry["updatedAt"]}
    )
    client.call("PUT", "/weight/entries/" + today, {"unit": "kg", "weight": 65, "note": "网页体重"})
    ledger.page.get_by_test_id("mobile-ledger-tab-entries").tap()
    for device, text in [(ledger, "网页午餐"), (weight, "网页体重")]:
        device.page.get_by_test_id("sync-now").tap()
        expect(device.page.get_by_text(text, exact=True)).to_be_visible(timeout=20000)
        device.wait_for_sync()
    assert client.call("GET", team.ledger + "/entries")["total"] == 1
    return path, {**body, "expectedUpdatedAt": remote["updatedAt"]}


def resolve_conflict(ledger, client, path, body):
    page = ledger.page
    ledger.set_online(False)
    expense(page, "15", "手机修改", "网页午餐")
    expense(page, "4.25", "另记车费")
    status = page.get_by_test_id("sync-status")
    expect(status).to_have_attribute("data-pending", "2")
    client.call("PUT", path, {**body, "note": "网页修改"})
    ledger.set_online(True)
    expect(status).to_have_attribute("data-state", "conflict", timeout=20000)
    expect(status).to_have_attribute("data-pending", re.compile(r"^[1-9]\d*$"))
    assert client.call("GET", path)["note"] == "网页修改"
    page.get_by_test_id("sync-details").tap()
    expect(page.get_by_role("dialog")).to_contain_text("手机修改")
    expect(page.get_by_role("dialog")).to_contain_text("网页修改")
    page.get_by_test_id("use-cloud").tap()
    page.get_by_test_id("confirm-cloud").tap()
    ledger.wait_for_sync()
    expect(page.get_by_text("网页修改", exact=True)).to_be_visible()
    expect(page.get_by_text("另记车费", exact=True)).to_be_visible()
    rows = client.call("GET", path.rsplit("/", 1)[0])
    assert rows["total"] == 2
    assert {e["note"]: e["amount"] for e in rows["items"]} == {"网页修改": 12.75, "另记车费": 4.25}
    print("PASS  Web edits reach both devices. Resolving a conflict preserves unrelated edits")


def lost_response(ledger, team):
    page = ledger.page
    ledger.lose_response = ("POST", team.ledger + "/entries")
    expense(page, "2.5", "回包丢失")
    status = page.get_by_test_id("sync-status")
    expect(status).to_have_attribute("data-state", "offline", timeout=15000)
    expect(status).to_have_attribute("data-pending", "1")
    assert ledger.lose_response is None
    page.reload()
    ledger.wait_for_sync()
    items = team.owner.client.call("GET", team.ledger + "/entries")["items"]
    assert [e["note"] for e in items].count("回包丢失") == 1
    print("PASS  Retrying a committed POST after losing its response creates no duplicate")


def keep_local(weight, client, today):
    page = weight.page
    weight.set_online(False)
    check_in(page, today, "65.25", "手机体重", edit=True)
    path = "/weight/entries/" + today
    client.call("PUT", path, {"unit": "kg", "weight": 63, "note": "电脑修改一"})
    weight.set_online(True)
    status = page.get_by_test_id("sync-status")
    expect(status).to_have_attribute("data-state", "conflict", timeout=15000)
    page.get_by_test_id("sync-details").tap()
    expect(page.get_by_role("dialog")).to_contain_text("电脑修改一")
    client.call("PUT", path, {"unit": "kg", "weight": 64, "note": "电脑修改二"})
    page.get_by_test_id("keep-local").tap()
    expect(status).to_have_attribute("data-state", "conflict", timeout=15000)
    page.get_by_test_id("sync-details").tap()
    expect(page.get_by_role("dialog")).to_contain_text("电脑修改二")
    assert client.call("GET", "/weight")["entries"][0]["kg"] == 64
    page.get_by_test_id("keep-local").tap()
    weight.wait_for_sync()
    assert client.call("GET", "/weight")["entries"][0]["kg"] == 65.25
    print("PASS  Keeping the local version asks again if the web changed during resolution")


def account_isolation(weight, team, today):
    other = open_account(team, [WEIGHT])
    other.client.call(
        "PUT", "/weight/entries/" + today, {"unit": "kg", "weight": 80, "note": "乙的体重"}
    )
    page = weight.page
    weight.set_online(False)
    page.get_by_test_id("account-menu").tap()
    page.get_by_test_id("signout").tap()
    expect(page.get_by_test_id("auth-submit")).to_be_visible()
    page.reload()
    expect(page.get_by_test_id("auth-submit")).to_be_visible()
    weight.set_online(True)
    assert weight.call(base_url(), "/me")[0] == 401
    weight.sign_in(other.username, other.secret)
    weight.wait_for_sync()
    expect(page.locator(".wm-hero-value")).to_contain_text("80")
    if page.get_by_test_id("skip-import").is_visible():
        page.get_by_test_id("skip-import").tap()
    weight.set_online(False)
    page.reload()
    page.get_by_test_id("weight-tab-history").tap()
    expect(page.get_by_test_id("weight-entry-" + today)).to_contain_text("乙的体重")
    expect(page.get_by_text("网页体重", exact=True)).to_have_count(0)
    assert team.owner.client.call("GET", "/weight")["entries"][0]["note"] == "手机体重"
    print("PASS  On a shared phone, an offline restart restores only the current account's journal")


    auto_sync(page, before=True, after=False)
    team.owner.client.call(
        "PUT", team.base + "/members/" + other.id, {"roleIds": [], "appPermissionCodes": []}
    )
    weight.set_online(True)
    expect(page.get_by_test_id("access-denied")).to_be_visible(timeout=15000)
    weight.set_online(False)
    page.reload()
    expect(page.get_by_test_id("auth-submit")).to_be_visible()
    print("PASS  Permission revocation is enforced even when automatic sync is off")


def main():
    require_test_instance()
    with devices() as (ledger, weight):
        today, yesterday = first_launch(ledger, weight)
        team = Company.create()
        import_data(ledger, weight, team)
        disconnected_edits(ledger, weight, today, yesterday)
        path, body = reconnect(ledger, weight, team, today)
        resolve_conflict(ledger, team.owner.client, path, body)
        lost_response(ledger, team)
        keep_local(weight, team.owner.client, today)
        account_isolation(weight, team, today)


if __name__ == "__main__":
    main()
