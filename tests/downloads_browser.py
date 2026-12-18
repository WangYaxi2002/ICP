"""Check private APK navigation, downloads and live revocation in an isolated enterprise."""
import os
import shutil

from playwright.sync_api import expect, sync_playwright

from app_catalog_acceptance import require_test_instance
from apps_browser_acceptance import fits
from downloads_acceptance import APPS, DOWNLOAD
from ledger_acceptance import GRANTS, READ, WEIGHT, Company, open_account
from ledger_browser import login
from support import ROOT, base_url, unique


def main():
    require_test_instance()
    team = Company.create([*GRANTS, DOWNLOAD])
    admin = team.owner.client
    role = admin.role(team.id, unique("downloaders"), [DOWNLOAD])
    member = open_account(team, [READ, WEIGHT], [role["id"]])
    url = f"{base_url()}/t/{team.id}/downloads"
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(
            executable_path=os.getenv("ICP_CHROMIUM") or shutil.which("chromium")
        )
        page = browser.new_page(locale="zh-CN", viewport={"width": 1280, "height": 800})
        page.goto(url)
        page.wait_for_url("**/login?**")
        login(page, member.username, member.secret, "**/t/*/overview")
        page.locator("nav").get_by_role("link", name="文件下载").click()
        expect(page).to_have_url(url)
        expect(page.get_by_role("heading", level=1)).to_have_text("文件下载")
        page.get_by_test_id("locale").select_option("en-US")
        page.set_viewport_size({"width": 360, "height": 800})
        expect(page.get_by_role("heading", level=1)).to_have_text("File downloads")
        for code in APPS:
            with page.expect_download() as download:
                page.get_by_test_id("download-" + code).click()
            filename = f"icp-{code}.apk"
            assert download.value.suggested_filename == filename
            assert download.value.path().read_bytes() == (ROOT / "mobile/dist" / filename).read_bytes()
        fits(page)
        print("PASS  Bilingual enterprise navigation and both private APK downloads")

        admin.call("PUT", team.base + "/members/" + member.id, {"roleIds": []})
        with page.expect_response(lambda r: r.url.endswith("/downloads/ledger")) as denied:
            page.get_by_test_id("download-ledger").click()
        assert denied.value.status == 403
        expect(page.get_by_role("alert")).to_be_visible()
        page.goto(url)
        page.wait_for_url("**/t/*/overview")
        expect(page.locator('a[href$="/downloads"]')).to_have_count(0)
        print("PASS  Revocation blocks an open page and removes menu and direct entry")
        browser.close()


if __name__ == "__main__":
    main()
