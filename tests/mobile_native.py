"""Run the packaged uni-app bundles against the Android HTTP client on the JVM.

Chromium supplies the WebView here. Each device gets its own SQLite database,
in-memory cookie jar and CSV buffer in place of Android's persistent services.
"""

import base64
import json
import mimetypes
import os
import shutil
import sqlite3
import subprocess
from contextlib import ExitStack, contextmanager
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
        self.db = sqlite3.connect(":memory:")
        stack.callback(self.db.close)
        self.db.execute(
            "CREATE TABLE storage(address TEXT, key TEXT, value TEXT NOT NULL, PRIMARY KEY(address,key))"
        )
        self.address = ""
        self.online = True
        self.lose_response = None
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
            storageVersion: () => 1,
            online: () => localStorage.getItem("testOffline") !== "true",
            invoke: (id, data) => window.testNative(JSON.parse(data)).then(([status, raw]) => {
              if (JSON.parse(data).action === "connect" && status === 200)
                localStorage.setItem("testOrigin", JSON.parse(raw).address)
              window.icpResult(id, status, raw)
            })
          }
        """)

    def set_online(self, online):
        self.online = online
        if self.page.url == "about:blank":
            if not online:
                self.page.add_init_script("""
                  if (localStorage.getItem('testOffline') === null)
                    localStorage.setItem('testOffline', 'true')
                """)
            return
        self.page.evaluate("""online => {
            localStorage.setItem('testOffline', String(!online))
            window.dispatchEvent(new Event('icp:connectivity'))
        }""", online)

    def wait_for_sync(self):
        self.page.locator(
            '[data-testid="sync-status"][data-state="synced"][data-pending="0"]'
        ).wait_for(state="attached", timeout=30000)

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

    def check_addresses(self):
        # Only normalize these examples. Never send a request to a sample host.
        for address, origin in [
            ("http://203.0.113.8:8080/", "http://203.0.113.8:8080"),
            ("http://example.com", "http://example.com"),
            (" HTTP://ICP.Example.com:3000/api/v1/ ", "http://icp.example.com:3000"),
            ("https://ICP.example.com:8443/api/v1", "https://icp.example.com:8443"),
        ]:
            assert self.call(address, "", action="normalize") == (200, origin), address
        for address in [
            "example.com:8080",
            "ftp://example.com",
            "http://user:pass@example.com",
            "http://999.0.0.1",
            "http://example.com:",
            "http://example.com:0",
            "http://example.com:65536",
            "http://example.com/login",
            "http://example.com/?query",
            "https://example.com/#fragment",
        ]:
            assert self.call(address, "", action="normalize") == (0, "BAD_ADDRESS"), address

    def invoke(self, data):
        action = data["action"]
        if action in ("localRead", "localWrite", "localExport"):
            address = data.get("address")
            if address not in ("", self.address):
                return 0, json.dumps({"code": "LOCAL_STORAGE_ERROR"})
            if action == "localRead":
                row = self.db.execute(
                    "SELECT value FROM storage WHERE address=? AND key=?", (address, data["key"])
                ).fetchone()
                return 200, json.dumps({"value": row[0] if row else None})
            if action == "localWrite":
                with self.db:
                    for key, value in data["values"].items():
                        if value is None:
                            self.db.execute(
                                "DELETE FROM storage WHERE address=? AND key=?", (address, key)
                            )
                        else:
                            self.db.execute(
                                "INSERT OR REPLACE INTO storage VALUES (?,?,?)", (address, key, value)
                            )
            else:
                self.csv = data["body"]
            return 204, ""
        if action == "forget":
            return self.call(self.address, "", action="forget")
        if not self.online:
            return 0, json.dumps({"code": "NETWORK_ERROR"})
        if action == "connect":
            address = data["address"]
            status, text = self.call(address, "/health")
            if status == 200 and json.loads(text)["status"] == "UP":
                _, self.address = self.call(address, "", action="normalize")
                self.call(self.address, "", action="forget")
                return 200, json.dumps({"address": self.address})
        else:
            status, text = self.call(
                self.address,
                data["path"],
                data["method"],
                data.get("body", ""),
                data.get("headers"),
                action,
            )
            if self.lose_response == (data["method"], data["path"]) and 200 <= status < 300:
                self.lose_response = None
                return 0, json.dumps({"code": "NETWORK_ERROR"})
            if action == "export" and status == 200:
                self.csv = text
                return 200, ""
        if not status:
            return 0, json.dumps({"code": text})
        return status, text

    def login(self, name, secret, permanent=None):
        page = self.page
        page.goto(LOCAL)
        address = field(page, "server-address")
        warning = page.get_by_test_id("http-warning")
        address.fill("http://example.com:3000")
        expect(warning).to_be_visible()
        address.fill("https://example.com")
        expect(warning).to_be_hidden()
        address.fill("ftp://127.0.0.1")
        page.get_by_test_id("connect").tap()
        expect(page.get_by_role("alert")).to_be_visible()
        self.connect()
        self.sign_in(name, secret, permanent)

    def connect(self):
        page = self.page
        field(page, "server-address").fill(base_url())
        page.get_by_test_id("connect").tap()

    def sign_in(self, name, secret, permanent=None):
        page = self.page
        warning = page.get_by_test_id("http-warning")
        field(page, "username").fill(name)
        http = urlsplit(base_url()).scheme == "http"
        expect(warning).to_be_visible(visible=http)
        field(page, "password").fill(secret)
        page.get_by_test_id("auth-submit").tap()
        if permanent:
            field(page, "new-password").wait_for()
            expect(warning).to_be_visible(visible=http)
            field(page, "password").fill(secret)
            for key in ("new-password", "repeat-password"):
                field(page, key).fill(permanent)
            page.get_by_test_id("auth-submit").tap()

    def export(self, button, match):
        self.csv = ""
        self.page.get_by_test_id(button).tap()
        for _ in range(80):
            self.page.wait_for_timeout(80)
            if self.csv:
                break
        assert match in self.csv, "CSV does not contain the new entry"


@contextmanager
def devices():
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
        ledger, weight = (Device(stack, classes, browser, app) for app in ("ledger", "weight"))
        yield ledger, weight
        assert not ledger.errors and not weight.errors, (ledger.errors, weight.errors)


def main():
    require_test_instance()
    team = Company.create()
    name, temp, secret = unique("phone"), password(), password()
    team.owner.client.call(
        "POST", team.base + "/members", create_body(name, temp, [READ, WRITE, WEIGHT])
    )
    with devices() as (ledger, weight):
        ledger.check_addresses()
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
        ledger.wait_for_sync()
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
        ledger.wait_for_sync()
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
        weight.wait_for_sync()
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
        weight.wait_for_sync()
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
        expect(page.get_by_test_id("tenant-" + second.id)).to_be_visible()
        ledger.set_online(False)
        page.get_by_test_id("tenant-" + second.id).tap()
        page.get_by_test_id("mobile-ledger-tab-entries").tap()
        expect(page.get_by_text("安卓端流水", exact=True)).to_be_visible()
        ledger.set_online(True)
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
        print(
            "PASS  Workspace change, read-only ledger, isolated sessions, packaged assets and CSP"
        )


if __name__ == "__main__":
    main()
