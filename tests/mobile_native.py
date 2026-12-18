"""Run the packaged uni-app bundles against the Android HTTP client on the JVM.

Chromium supplies the WebView here. The Android key store and file picker are
represented by two independent in-memory cookie jars and CSV buffers.
"""

import base64
import json
import mimetypes
import os
import shutil
import subprocess
from contextlib import ExitStack
from datetime import date, timedelta
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit
from zipfile import ZipFile

from app_catalog_acceptance import require_test_instance
from ledger_acceptance import READ, WEIGHT, WRITE, Company, create_body
from mobile_browser import field, fits
from playwright.sync_api import expect, sync_playwright
from support import ROOT, Client, base_url, password, unique

CSP = (
    "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
    "img-src 'self' data: blob:; font-src 'self' data:; base-uri 'none'; "
    "form-action 'none'; frame-src 'none'"
)
LOCAL = "https://icp.localhost/"


class Device:
    def __init__(self, stack, classes, browser, app):
        self.runner = stack.enter_context(
            subprocess.Popen(
                ["java", "-cp", classes, "io.icp.mobile.NativeClientRunner"],
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                text=True,
            )
        )
        self.apk = stack.enter_context(ZipFile(ROOT / f"mobile/dist/icp-{app}.apk"))
        self.address = ""
        self.csv = ""
        self.errors = []
        self.page = browser.new_page(
            locale="zh-CN",
            is_mobile=True,
            has_touch=True,
            viewport={"width": 360, "height": 780},
        )
        self.page.set_default_timeout(14000)
        self.page.on("pageerror", lambda err: self.errors.append(str(err)))
        self.page.route("**/*", self.assets)
        self.page.expose_function("testNative", self.invoke)
        self.page.add_init_script("""
          // Android 12 may ship with a WebView predating Array.at and randomUUID.
          delete Array.prototype.at
          delete Crypto.prototype.randomUUID
          window.IcpNative = {
            server: () => localStorage.getItem("testOrigin") || "",
            invoke: (id, data) => window.testNative(JSON.parse(data)).then(([status, raw]) => {
              if (JSON.parse(data).action === "connect" && status === 200)
                localStorage.setItem("testOrigin", JSON.parse(raw).address)
              window.icpResult(id, status, raw)
            })
          }
        """)

    def assets(self, route):
        url = route.request.url
        assert url.startswith(LOCAL)
        name = "assets/" + (urlsplit(url).path.strip("/") or "index.html")
        if name not in self.apk.namelist():
            route.fulfill(status=404)
            return
        route.fulfill(
            body=self.apk.read(name),
            content_type=mimetypes.guess_type(name)[0],
            headers={"Content-Security-Policy": CSP, "Cache-Control": "no-store"},
        )

    def call(self, origin, path, method="GET", body="", headers=None, action="request"):
        h = {k.lower(): v for k, v in (headers or {}).items()}
        parts = [
            origin,
            method,
            path,
            body,
            h.get("x-csrf-token", ""),
            h.get("idempotency-key", ""),
            action,
        ]
        self.runner.stdin.write(
            "\t".join(base64.b64encode(p.encode()).decode() for p in parts) + "\n"
        )
        self.runner.stdin.flush()
        status, data = self.runner.stdout.readline().rstrip("\n").split("\t")
        return int(status), base64.b64decode(data).decode()

    def invoke(self, data):
        if data["action"] == "connect":
            address = data["address"]
            status, text = self.call(address, "/health")
            if status == 200 and json.loads(text)["status"] == "UP":
                self.address = address
                return 200, json.dumps({"address": address})
        else:
            status, text = self.call(
                self.address,
                data["path"],
                data["method"],
                data.get("body", ""),
                data.get("headers"),
                data["action"],
            )
            if data["action"] == "export" and status == 200:
                self.csv = text
                return 200, ""
        if not status:
            return 0, json.dumps({"code": text})
        return status, text

    def login(self, name, secret, permanent=None):
        page = self.page
        page.goto(LOCAL)
        field(page, "server-address").fill("http://example.com")
        page.get_by_test_id("connect").tap()
        expect(page.get_by_role("alert")).to_be_visible()
        field(page, "server-address").fill(base_url())
        page.get_by_test_id("connect").tap()
        field(page, "username").fill(name)
        field(page, "password").fill(secret)
        page.get_by_test_id("auth-submit").tap()
        if permanent:
            field(page, "new-password").wait_for()
            field(page, "password").fill(secret)
            for key in ("new-password", "repeat-password"):
                field(page, key).fill(permanent)
            page.get_by_test_id("auth-submit").tap()

    def export(self, button, match):
        self.page.get_by_test_id(button).tap()
        for _ in range(80):
            self.page.wait_for_timeout(80)
            if self.csv:
                break
        assert match in self.csv, "CSV does not contain the new entry"


def main():
    require_test_instance()
    team = Company.create()
    name, temp, secret = unique("phone"), password(), password()
    team.owner.client.call(
        "POST", team.base + "/members", create_body(name, temp, [READ, WRITE, WEIGHT])
    )
    with (
        TemporaryDirectory() as classes,
        sync_playwright() as driver,
        ExitStack() as stack,
    ):
        subprocess.run(
            [
                "javac",
                "-Xlint:-options",
                "--release",
                "8",
                "-d",
                classes,
                ROOT / "mobile/android/java/io/icp/mobile/IcpClient.java",
                ROOT / "tests/mobile/NativeClientRunner.java",
            ],
            check=True,
        )
        browser = driver.chromium.launch(
            executable_path=os.getenv("ICP_CHROMIUM")
            or shutil.which("chromium")
            or shutil.which("google-chrome")
        )
        stack.callback(browser.close)
        ledger = Device(stack, classes, browser, "ledger")
        weight = Device(stack, classes, browser, "weight")
        assert ledger.call(base_url(), "/auth/login", "POST", "{}")[0] == 403
        assert ledger.call(base_url(), "/platform/tenants") == (0, "BAD_ADDRESS")
        if secure := os.getenv("ICP_TEST_SECURE_URL"):
            assert ledger.call(secure, "/auth/csrf") == (0, "INSECURE_COOKIE")
        ledger.login(name, temp, secret)
        page = ledger.page
        page.set_viewport_size({"width": 800, "height": 1000})
        page.get_by_test_id("mobile-ledger-tab-directories").tap()
        for kind, title, amount in [
            ("accounts", "Mobile", "200"),
            ("categories", "差旅", ""),
            ("projects", "移动开发", "4500"),
        ]:
            page.get_by_test_id("mobile-ledger-directory-" + kind).tap()
            page.get_by_test_id("mobile-ledger-directory-new").tap()
            field(page, "mobile-ledger-name").fill(title)
            if amount:
                field(page, "mobile-ledger-amount").fill(amount)
            page.get_by_test_id("mobile-ledger-save").tap()
            expect(page.get_by_text(title, exact=True).first).to_be_visible()
            fits(page)
        assert (
            team.owner.client.call("GET", team.ledger + "/projects")[0]["budget"]
            == 4500
        )
        page.set_viewport_size({"width": 360, "height": 780})
        page.get_by_test_id("mobile-ledger-tab-overview").tap()
        page.get_by_test_id("mobile-ledger-new").tap()
        field(page, "mobile-ledger-amount").fill("42.75")
        field(page, "mobile-ledger-note").fill("安卓端流水")
        page.get_by_test_id("mobile-ledger-save").tap()
        page.get_by_test_id("mobile-ledger-tab-entries").tap()
        expect(page.get_by_text("安卓端流水", exact=True)).to_be_visible()
        ledger.export("mobile-ledger-export", "安卓端流水")
        assert team.owner.client.call("GET", team.ledger + "/stats")["expense"] == 42.75
        print(
            "PASS  Packaged ledger, Java networking, first password change, CSRF, accounts, categories, project budgets, enterprise posting and CSV"
        )
        weight.login(name, secret)
        journal = weight.page
        journal.get_by_test_id("weight-new").tap()
        field(journal, "weight-value").fill("76.25")
        field(journal, "weight-note").fill("安卓打卡")
        journal.get_by_test_id("weight-save").tap()
        journal.get_by_test_id("weight-tab-profile").tap()
        weight.export("weight-export", "安卓打卡")
        member = Client()
        member.login(name, secret)
        member.switch(team.id)
        assert member.call("GET", "/weight")["entries"][0]["kg"] == 76.25
        journal.set_viewport_size({"width": 900, "height": 620})
        journal.get_by_test_id("weight-settings").tap()
        field(journal, "weight-height").fill("175")
        journal.get_by_test_id("weight-goal-type").select_option("lose")
        field(journal, "weight-goal-start").fill("77")
        field(journal, "weight-goal-target").fill("70")
        deadline = (date.today() + timedelta(days=60)).isoformat()
        field(journal, "weight-goal-date").fill(deadline)
        journal.get_by_test_id("weight-settings-save").tap()
        expect(journal.get_by_test_id("weight-settings-save")).to_have_count(0)
        fits(journal)
        profile = member.call("GET", "/weight")["profile"]
        assert profile["heightCm"] == 175 and profile["goal"]["targetKg"] == 70
        print(
            "PASS  Packaged journal, same credentials, weight submission, goal settings and UTF-8 CSV"
        )
        second = Company.create()
        role = second.owner.client.role(second.id, "Reader", [READ])
        member.accept(second.owner.client.invite(second.id, role["id"]))
        page.reload()
        page.get_by_test_id("workspace").tap()
        page.get_by_test_id("tenant-" + second.id).tap()
        page.get_by_test_id("mobile-ledger-tab-entries").tap()
        expect(page.get_by_test_id("mobile-ledger-new")).to_have_count(0)
        expect(page.get_by_text("安卓端流水", exact=True)).to_have_count(0)
        assert (
            json.loads(ledger.call(base_url(), "/me")[1])["activeTenantId"] == second.id
        )
        page.get_by_test_id("account-menu").tap()
        page.get_by_test_id("signout").tap()
        expect(page.get_by_test_id("auth-submit")).to_be_visible()
        assert ledger.call(base_url(), "/me")[0] == 401
        journal.reload()
        expect(journal.get_by_test_id("weight-new")).to_be_visible()
        assert not ledger.errors and not weight.errors, (ledger.errors, weight.errors)
        print(
            "PASS  Workspace change, read-only ledger, isolated sessions, packaged assets and CSP"
        )


if __name__ == "__main__":
    main()
