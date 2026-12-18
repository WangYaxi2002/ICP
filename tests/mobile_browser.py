"""Exercise the independent Ling Ledger and Weight Tracker uni-app H5 builds.

Run against the isolated Compose instance and both H5 apps' same-origin proxies:
    ICP_TEST_URL=http://127.0.0.1:3191 python3 tests/mobile_browser.py
Override the H5 origins with ICP_MOBILE_LEDGER_URL and ICP_MOBILE_WEIGHT_URL.
"""

import os
import re
import shutil
from datetime import date, timedelta

from app_catalog_acceptance import require_test_instance
from apps_browser_acceptance import fits
from ledger_acceptance import READ, WEIGHT, WRITE, Company, open_account
from playwright.sync_api import expect, sync_playwright
from support import password, unique

LEDGER = os.getenv("ICP_MOBILE_LEDGER_URL", "http://127.0.0.1:5181")
WEIGHT_APP = os.getenv("ICP_MOBILE_WEIGHT_URL", "http://127.0.0.1:5182")
CHINESE = re.compile(r"[\u4e00-\u9fff]")


def field(page, test_id):
    marker = f'[data-testid="{test_id}"]'
    return page.locator(f"{marker}:is(input,textarea), {marker} :is(input,textarea)")


def sign_in(page, origin, user, tenant, home_id, chinese):
    page.goto(origin)
    submit = page.get_by_test_id("auth-submit")
    expect(submit).to_be_visible()
    fits(page)
    old_label = submit.inner_text().strip()
    field(page, "username").fill(unique("mobile-absent"))
    field(page, "password").fill(password())
    with page.expect_response(
        lambda r: r.url.endswith("/auth/login") and r.request.method == "POST"
    ) as rejected:
        submit.tap()
    assert (
        rejected.value.status == 401
        and rejected.value.json()["code"] == "INVALID_CREDENTIALS"
    )
    error = page.get_by_test_id("login-error")
    expect(error).to_be_visible()
    old_error = error.inner_text().strip()
    assert old_error and "INVALID_CREDENTIALS" not in old_error
    locale = page.get_by_test_id("locale")
    locale.tap()
    expect(submit).not_to_have_text(old_label)
    expect(error).not_to_have_text(old_error)
    if bool(CHINESE.search(submit.inner_text())) != chinese:
        locale.tap()
    assert bool(CHINESE.search(submit.inner_text())) == chinese
    assert bool(CHINESE.search(error.inner_text())) == chinese
    field(page, "username").fill(user.username)
    field(page, "password").fill(user.secret)
    with page.expect_response(
        lambda r: r.url.endswith("/auth/login") and r.request.method == "POST"
    ) as accepted:
        submit.tap()
    assert accepted.value.ok and accepted.value.json()["id"] == user.id
    home = page.get_by_test_id(home_id)
    tenant_choice = page.get_by_test_id("tenant-" + tenant)
    expect(home.or_(tenant_choice).first).to_be_visible()
    if tenant_choice.is_visible():
        tenant_choice.tap()
    expect(home).to_be_visible()
    fits(page)


def ledger_flow(page, company, writer, wallet):
    month_entry = unique("ledger-api")
    today = writer.client.call("GET", "/weight")["today"]
    writer.client.call(
        "POST",
        company.ledger + "/entries",
        {
            "type": "INCOME",
            "date": today,
            "accountId": wallet["id"],
            "amount": 50,
            "note": month_entry,
        },
    )
    page.reload()
    page.get_by_test_id("mobile-ledger-tab-entries").tap()
    expect(page.get_by_text(month_entry, exact=True)).to_be_visible()
    note = unique("ledger-h5")
    page.get_by_test_id("mobile-ledger-new").tap()
    field(page, "mobile-ledger-amount").fill("12.34")
    field(page, "mobile-ledger-note").fill(note)
    with page.expect_response(
        lambda r: r.url.endswith("/ledger/entries") and r.request.method == "POST"
    ) as saved:
        page.get_by_test_id("mobile-ledger-save").tap()
    assert saved.value.ok, saved.value.status
    page.get_by_test_id("mobile-ledger-tab-entries").tap()
    expect(page.get_by_text(note, exact=True)).to_be_visible()
    posted = writer.client.call("GET", company.ledger + "/entries?q=" + note)
    assert posted["total"] == 1
    entry = posted["items"][0]
    assert (entry["type"], entry["amount"], entry["accountId"]) == (
        "EXPENSE",
        12.34,
        wallet["id"],
    )
    stats = writer.client.call("GET", company.ledger + "/stats")
    assert (stats["income"], stats["expense"], stats["net"]) == (50, 12.34, 37.66)
    assert stats["accounts"][0]["balance"] == 137.66
    page.get_by_test_id("mobile-ledger-tab-overview").tap()
    fits(page)
    return note


def weight_flow(page, company, writer):
    today = date.fromisoformat(writer.client.call("GET", "/weight")["today"])
    previous = (today - timedelta(days=1)).isoformat()
    seed = unique("weight-api")
    writer.client.call(
        "PUT",
        "/weight/entries/" + previous,
        {"weight": 76.1, "unit": "kg", "note": seed},
    )
    page.reload()
    page.get_by_test_id("weight-tab-history").tap()
    expect(page.get_by_test_id("weight-entry-" + previous)).to_contain_text(seed)
    page.get_by_test_id("weight-tab-overview").tap()
    page.get_by_test_id("weight-new").tap()
    page.get_by_test_id("weight-unit-jin").tap()
    field(page, "weight-value").fill("150.5")
    note = unique("weight-h5")
    field(page, "weight-note").fill(note)
    with page.expect_response(
        lambda r: "/weight/entries/" in r.url and r.request.method == "PUT"
    ) as saved:
        page.get_by_test_id("weight-save").tap()
    assert saved.value.ok, saved.value.status
    page.get_by_test_id("weight-tab-history").tap()
    expect(page.get_by_test_id("weight-entry-" + today.isoformat())).to_contain_text(
        note
    )
    result = writer.client.call("GET", "/weight?range=all")
    assert [(row["date"], row["kg"], row["note"]) for row in result["entries"]] == [
        (today.isoformat(), 75.25, note),
        (previous, 76.1, seed),
    ]
    assert company.owner.client.call("GET", "/weight")["entries"] == []
    page.get_by_test_id("weight-tab-trend").tap()
    page.get_by_test_id("weight-range-7").tap()
    fits(page)
    return note


def permissions(ledger, weight, company, writer, ledger_note, weight_note):
    owner, member = company.owner.client, company.base + "/members/" + writer.id
    owner.call("PUT", member, {"appPermissionCodes": [READ]})
    try:
        ledger.reload()
        ledger.get_by_test_id("mobile-ledger-tab-entries").tap()
        expect(ledger.get_by_text(ledger_note, exact=True)).to_be_visible()
        expect(ledger.get_by_test_id("mobile-ledger-new")).to_have_count(0)
        writer.client.denied(
            "POST",
            company.ledger + "/accounts",
            {"name": "Read only", "openingBalance": 0},
        )
        writer.client.denied("GET", "/weight")
        weight.reload()
        expect(weight.get_by_test_id("access-denied")).to_be_visible()
        expect(weight.get_by_test_id("weight-new")).to_have_count(0)
    finally:
        owner.call("PUT", member, {"appPermissionCodes": [READ, WRITE, WEIGHT]})
    weight.reload()
    weight.get_by_test_id("weight-tab-history").tap()
    expect(weight.get_by_text(weight_note, exact=True)).to_be_visible()
    ledger.reload()
    expect(ledger.get_by_test_id("mobile-ledger-new")).to_be_visible()


def signed_out(page):
    page.get_by_test_id("account-menu").tap()
    with page.expect_response(
        lambda r: r.url.endswith("/auth/logout") and r.request.method == "POST"
    ) as response:
        page.get_by_test_id("signout").tap()
    assert response.value.ok
    expect(page.get_by_test_id("auth-submit")).to_be_visible()


def main():
    require_test_instance()
    company = Company.create()
    writer = open_account(company, [READ, WRITE, WEIGHT])
    wallet = writer.client.call(
        "POST",
        company.ledger + "/accounts",
        {"name": "Mobile wallet", "openingBalance": 100},
    )
    executable = (
        os.getenv("ICP_CHROMIUM")
        or shutil.which("chromium")
        or shutil.which("google-chrome")
    )
    with sync_playwright() as driver:
        browser = driver.chromium.launch(executable_path=executable)
        contexts = []
        try:
            for width, height, language in [(393, 852, "zh-CN"), (360, 800, "en-US")]:
                contexts.append(
                    browser.new_context(
                        locale=language,
                        viewport={"width": width, "height": height},
                        is_mobile=True,
                        has_touch=True,
                    )
                )
            ledger, weight = [context.new_page() for context in contexts]
            errors = []
            for page in (ledger, weight):
                page.set_default_timeout(12000)
                page.on("pageerror", lambda e: errors.append(str(e)))
            sign_in(
                ledger,
                LEDGER,
                writer,
                company.id,
                "mobile-ledger-tab-entries",
                chinese=True,
            )
            sign_in(
                weight,
                WEIGHT_APP,
                writer,
                company.id,
                "weight-tab-history",
                chinese=False,
            )
            print(
                "PASS  Two separate mobile sessions: genuine invalid logins, Chinese/English errors and independent sign-in with the same enterprise account"
            )
            ledger_note = ledger_flow(ledger, company, writer, wallet)
            print(
                "PASS  Ledger mobile and API share entries, the active wallet, totals and balance"
            )
            weight_note = weight_flow(weight, company, writer)
            print(
                "PASS  Weight mobile and API share history and unit conversion; a second account sees only its own records"
            )
            permissions(ledger, weight, company, writer, ledger_note, weight_note)
            signed_out(ledger)
            weight.reload()
            expect(weight.get_by_test_id("weight-tab-history")).to_be_visible()
            signed_out(weight)
            assert not errors, errors
            print(
                "PASS  Read-only ledger, revoked and restored weight access, retained data and independent sign-out"
            )
        finally:
            for context in contexts:
                context.close()
            browser.close()


if __name__ == "__main__":
    main()
