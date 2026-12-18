"""Create a credentialed employee on desktop and manage the enterprise ledger on a phone."""

import os
import shutil

from app_catalog_acceptance import require_test_instance
from apps_browser_acceptance import fits
from ledger_acceptance import READ, Company
from playwright.sync_api import expect, sync_playwright
from support import Client, base_url, password, unique


def login(page, username, secret, destination):
    page.goto(base_url() + "/login")
    page.get_by_test_id("username").fill(username)
    page.get_by_test_id("password").fill(secret)
    page.get_by_test_id("auth-submit").click()
    page.wait_for_url(destination)


def check_empty_ledger(page, tenant_id):
    # A direct visit must work without first loading an admin page's dialog styles.
    page.goto(base_url() + f"/t/{tenant_id}/ledger")
    page.get_by_test_id("ledger-tab-projects").click()
    page.get_by_test_id("ledger-dict-new").click()
    dialog = page.get_by_role("dialog")
    expect(dialog.get_by_test_id("ledger-dict-name")).to_be_in_viewport()
    page.keyboard.press("Escape")
    expect(dialog).to_have_count(0)

    page.get_by_test_id("ledger-entry-new").click()
    expect(dialog.get_by_test_id("ledger-entry-amount")).to_be_in_viewport()
    expect(dialog.get_by_test_id("ledger-entry-save")).to_be_disabled()
    dialog.get_by_role("button", name="创建账户").click()
    expect(dialog.get_by_test_id("ledger-dict-name")).to_be_in_viewport()
    page.keyboard.press("Escape")
    expect(dialog).to_have_count(1)
    expect(dialog.get_by_test_id("ledger-entry-amount")).to_be_in_viewport()
    page.keyboard.press("Escape")
    expect(dialog).to_have_count(0)


def new_dictionary(page, name, value=None, kind=None):
    page.get_by_test_id("ledger-dict-new").click()
    form = page.get_by_role("dialog")
    expect(form.get_by_test_id("ledger-dict-name")).to_be_in_viewport()
    form.get_by_test_id("ledger-dict-name").fill(name)
    if value is not None:
        form.get_by_test_id("ledger-dict-amount").fill(value)
    if kind:
        form.get_by_test_id("ledger-dict-type").select_option(kind)
    form.get_by_test_id("ledger-dict-save").click()
    expect(form).to_have_count(0)


def new_entry(
    page, kind, amount, source, note, destination=None, category=None, project=None
):
    page.get_by_test_id("ledger-entry-new").click()
    form = page.get_by_role("dialog")
    expect(form.get_by_test_id("ledger-entry-amount")).to_be_in_viewport()
    form.get_by_test_id("ledger-entry-type").select_option(kind)
    form.get_by_test_id("ledger-entry-amount").fill(amount)
    form.get_by_test_id("ledger-entry-account").select_option(label=source)
    if destination:
        form.get_by_test_id("ledger-entry-to").select_option(label=destination)
    if category:
        form.get_by_test_id("ledger-entry-category").select_option(label=category)
    if project:
        form.get_by_test_id("ledger-entry-project").select_option(label=project)
    form.get_by_test_id("ledger-entry-note").fill(note)
    form.get_by_test_id("ledger-entry-save").click()
    expect(form).to_have_count(0)


def main():
    require_test_instance()
    company = Company.create()
    name, initial, secret = unique("ledger-web"), password(), password()
    executable = (
        os.getenv("ICP_CHROMIUM")
        or shutil.which("chromium")
        or shutil.which("google-chrome")
    )
    with sync_playwright() as p:
        browser = p.chromium.launch(executable_path=executable)
        admin_view = browser.new_context(
            locale="zh-CN", viewport={"width": 1440, "height": 960}
        )
        staff_view = browser.new_context(
            locale="en-US",
            is_mobile=True,
            has_touch=True,
            viewport={"width": 393, "height": 852},
        )
        try:
            admin, staff = admin_view.new_page(), staff_view.new_page()
            errors = []
            for page in (admin, staff):
                page.set_default_timeout(15000)
                page.on("pageerror", lambda exc: errors.append(str(exc)))
            login(admin, company.owner.username, company.owner.secret, "**/t/**")
            check_empty_ledger(admin, company.id)
            admin.goto(base_url() + f"/t/{company.id}/members")
            admin.get_by_test_id("admin-create").click()
            form = admin.get_by_role("dialog")
            form.get_by_test_id("member-username").fill(name)
            form.get_by_test_id("member-display-name").fill(name)
            form.get_by_test_id("member-temp-password").fill(initial)
            form.get_by_test_id("member-access-ledger").select_option("write")
            expect(form.get_by_test_id("member-access-weight")).to_have_value("none")
            expect(form.get_by_test_id("member-access-games")).to_have_value("none")
            form.get_by_test_id("admin-save").click()
            member_row = admin.get_by_test_id("admin-row").filter(has_text=name)
            expect(member_row).to_be_visible()
            login(staff, name, initial, "**/account**")
            staff.locator('input[autocomplete="current-password"]').fill(initial)
            fresh = staff.locator('input[autocomplete="new-password"]')
            fresh.nth(0).fill(secret)
            fresh.nth(1).fill(secret)
            with staff.expect_response(
                lambda r: (
                    r.url.endswith("/auth/change-password")
                    and r.request.method == "POST"
                )
            ) as changed:
                staff.locator("form").get_by_role("button").click()
            assert changed.value.ok
            client = Client()
            account = client.login(name, secret)
            client.switch(company.id)
            assert not account["mustChangePassword"]
            staff.wait_for_url("**/t/*/overview")
            expect(
                staff.locator('a[href$="/games"], a[href="/apps/weight"]')
            ).to_have_count(0)
            staff.get_by_role("main").locator(
                f'a[href="/t/{company.id}/ledger"]'
            ).click()
            expect(staff.get_by_test_id("ledger-tab-overview")).to_be_visible()
            fits(staff)

            staff.get_by_test_id("ledger-tab-dictionaries").click()
            staff.get_by_test_id("ledger-dict-accounts").click()
            new_dictionary(staff, "Wallet", "100")
            new_dictionary(staff, "Savings", "50")
            staff.get_by_test_id("ledger-dict-categories").click()
            new_dictionary(staff, "Materials", kind="EXPENSE")
            staff.get_by_test_id("ledger-tab-projects").click()
            new_dictionary(staff, "Outreach", "200")
            staff.get_by_test_id("ledger-tab-entries").click()
            new_entry(staff, "INCOME", "42.50", "Wallet", "Received")
            new_entry(
                staff,
                "EXPENSE",
                "12.50",
                "Wallet",
                "Purchase",
                category="Materials",
                project="Outreach",
            )
            new_entry(
                staff, "TRANSFER", "20.00", "Wallet", "Rebalance", destination="Savings"
            )
            expect(staff.get_by_test_id("ledger-entries")).to_contain_text("Purchase")
            stats = client.call("GET", company.ledger + "/stats")
            assert (stats["income"], stats["expense"], stats["net"]) == (
                42.50,
                12.50,
                30,
            )
            assert {a["name"]: a["balance"] for a in stats["accounts"]} == {
                "Wallet": 110,
                "Savings": 70,
            }
            for width, height in ((393, 852), (820, 1180)):
                staff.set_viewport_size({"width": width, "height": height})
                fits(staff)
            staff.get_by_test_id("locale").select_option("zh-CN")
            expect(staff.locator("html")).to_have_attribute("lang", "zh-CN")
            with staff.expect_download() as download:
                staff.get_by_test_id("ledger-export").click()
            assert download.value.suggested_filename.endswith(".csv")
            member_row.get_by_test_id("admin-edit").click()
            form = admin.get_by_role("dialog")
            form.get_by_test_id("member-access-ledger").select_option("read")
            form.get_by_test_id("admin-save").click()
            expect(form).to_have_count(0)
            staff.reload()
            staff.get_by_test_id("ledger-tab-entries").click()
            expect(staff.get_by_test_id("ledger-entries")).to_contain_text("Rebalance")
            expect(staff.get_by_test_id("ledger-entry-new")).to_have_count(0)
            expect(staff.get_by_test_id("ledger-entry-edit")).to_have_count(0)
            granted = client.call("GET", company.base + "/access")["permissions"]
            assert granted == [READ]
            assert not errors, errors
            print(
                "PASS  Desktop direct provisioning, mobile first sign-in/password change, editable app selection, finance directories, projects, three flows, export and read-only downgrade"
            )
        finally:
            admin_view.close()
            staff_view.close()
            browser.close()


if __name__ == "__main__":
    main()
