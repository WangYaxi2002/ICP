"""Test the public home page, login recovery and cookie policies without creating accounts.

Run the default UI and native checks on the isolated HTTP stack:
    python3 tests/login_regression.py

Check both entry points with the main stack's Secure cookie policy:
    python3 tests/login_regression.py --cookies-only --url http://127.0.0.1:3190 --local-url http://127.0.0.1:3191

For a main deployment explicitly configured for plain HTTP, add --primary-http.
"""

import argparse
import json
import os
import shutil
from http.cookies import SimpleCookie
from urllib.parse import parse_qs, urlsplit

from playwright.sync_api import expect, sync_playwright
from support import ROOT, Client, password, setting, unique

PREFIX = "/api/v1/auth/"


def messages(locale):
    return json.loads((ROOT / "web/src/locales" / (locale + ".json")).read_text())


def credentials(page, user, secret):
    page.get_by_test_id("username").fill(user)
    page.get_by_test_id("password").fill(secret)


def enter(page, url, user, secret):
    page.goto(url + "/login")
    credentials(page, user, secret)


def native_login(url, username, secret):
    client = Client(url)
    body = {"username": username, "password": secret}
    status, payload = client.raw("POST", "/auth/login", body, csrf=False)
    assert (status, payload.get("code")) == (403, "CSRF_INVALID"), status
    me = client.login(username, secret)
    assert me["id"] == client.call("GET", "/auth/me")["id"]
    client.call("POST", "/auth/logout")
    client.denied("GET", "/auth/me", statuses=(401,))
    print(
        "PASS  Native login rejects missing CSRF, accepts credentials, and invalidates the signed-out session"
    )


def public_home(browser, url, username, secret):
    context = browser.new_context(locale="zh-CN", viewport={"width": 393, "height": 852})
    try:
        page = context.new_page()
        page.set_default_timeout(10000)
        api_requests = []

        def record(request):
            path = urlsplit(request.url).path
            if path.startswith("/api/"):
                api_requests.append(path)

        page.on("request", record)
        page.goto(url + "/")
        products = page.locator("#products")
        login = page.get_by_test_id("home-login")
        expect(login).to_have_attribute("href", "/login")
        page.get_by_role("navigation").locator('a[href="/#products"]').click()
        expect(products.locator("h2")).to_be_in_viewport()
        expect(page.locator('nav [aria-current="location"]')).to_have_attribute("href", "/#products")
        for locale in ("zh-CN", "en-US"):
            page.get_by_test_id("locale").select_option(locale)
            labels = messages(locale)["nav"]
            for code in ("ledger", "games", "weight"):
                expect(products).to_contain_text(labels[code])
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        dialog = page.get_by_role("dialog")
        for code in ("ledger", "games", "weight"):
            products.get_by_test_id("product-" + code).click()
            entry = dialog.locator(f'a[href="/apps/{code}"]')
            expect(entry).to_be_visible()
            if code == "weight":
                assert not api_requests, api_requests
                entry.click()
            else:
                page.keyboard.press("Escape")
                expect(dialog).to_be_hidden()
        page.wait_for_url("**/login?**")
        assert parse_qs(urlsplit(page.url).query) == {"next": ["/apps/weight"]}
        credentials(page, username, secret)
        page.get_by_test_id("auth-submit").click()
        page.wait_for_url("**/apps/weight")
        expect(page.locator(".app-shell")).to_be_visible()

        page.set_viewport_size({"width": 1440, "height": 960})
        page.goto(url + "/")
        expect(page.get_by_test_id("locale")).to_have_value("en-US")
        login.click()
        page.wait_for_url("**/p/overview")
        page.get_by_role(
            "button", name=messages("en-US")["shell"]["logout"], exact=True
        ).click()
        page.wait_for_url("**/login")
        page.goto(url + "/p/apps")
        page.wait_for_url("**/login?**")
        assert parse_qs(urlsplit(page.url).query) == {"next": ["/p/apps"]}
        page.locator("a.public-brand").click()
        expect(page).to_have_url(url + "/")
        expect(products).to_be_visible()
    finally:
        context.close()
    print("PASS  Public bilingual home, app sign-in, dashboard access and guest redirects")


def login_ui(browser, url, username, secret):
    # Returning a CSRF token minted by a separate anonymous session reproduces
    # a session change between the token request and login. The real backend
    # processes every login and determines the response code.
    other = browser.new_context()
    try:
        response = other.request.get(url + PREFIX + "csrf")
        assert response.status == 200
        stale = response.json()["token"]
    finally:
        other.close()

    for case, locale in (
        ("recover", "en-US"),
        ("persistent", "en-US"),
        ("persistent", "zh-CN"),
        ("bad-password", "zh-CN"),
    ):
        login_case(browser, url, username, secret, stale, case, locale)
    print(
        "PASS  Vue retries one expired session, caps recurring CSRF errors in both languages, leaves authentication failures at one attempt, and signs out"
    )


def login_case(browser, url, username, secret, stale, case, locale):
    context = browser.new_context(locale=locale)
    try:
        page = context.new_page()
        page.set_default_timeout(10000)
        events = []
        stale_remaining = 1 if case == "recover" else 0

        def record(response):
            endpoint = urlsplit(response.url).path
            if endpoint in (PREFIX + "csrf", PREFIX + "login", PREFIX + "logout"):
                events.append((endpoint.split("/")[-1], response.status))

        def issue_token(route):
            nonlocal stale_remaining
            issued = sum(path == "csrf" for path, _ in events)
            if issued >= 4:
                route.abort()
            elif case == "persistent" or stale_remaining:
                stale_remaining = max(0, stale_remaining - 1)
                response = route.fetch()
                body = response.json()
                route.fulfill(response=response, json={**body, "token": stale})
                response.dispose()
            else:
                route.continue_()

        page.on("response", record)
        enter(
            page,
            url,
            unique("missing") if case == "bad-password" else username,
            password() if case == "bad-password" else secret,
        )
        page.route("**/api/v1/auth/csrf", issue_token)
        page.get_by_test_id("auth-submit").click()
        if case == "recover":
            page.wait_for_url("**/p/overview")
            assert events == [
                ("csrf", 200),
                ("login", 403),
                ("csrf", 200),
                ("login", 200),
            ], events
            page.reload()
            expect(page.get_by_role("heading", level=1)).to_be_visible()
            assert context.request.get(url + PREFIX + "me").status == 200
            logout = page.get_by_role(
                "button", name=messages(locale)["shell"]["logout"], exact=True
            )
            # A CSRF rejection for another write must not be retried.
            stale_remaining = 1
            logout.click()
            expect(page.get_by_role("alert")).to_have_text(
                messages(locale)["errors"]["CSRF_INVALID"]
            )
            assert events[4:] == [("csrf", 200), ("logout", 403)], events
            assert context.request.get(url + PREFIX + "me").status == 200
            logout.click()
            page.wait_for_url("**/login")
            assert events[-2:] == [("csrf", 200), ("logout", 204)], events
            assert context.request.get(url + PREFIX + "me").status == 401
        else:
            code = (
                "LOGIN_SESSION_INVALID"
                if case == "persistent"
                else "INVALID_CREDENTIALS"
            )
            expect(page.get_by_role("alert")).to_have_text(
                messages(locale)["errors"][code]
            )
            expected = (
                [("csrf", 200), ("login", 403)] * 2
                if case == "persistent"
                else [("csrf", 200), ("login", 401)]
            )
            assert events == expected, events
            assert context.request.get(url + PREFIX + "me").status == 401
    finally:
        context.close()


def expired_workspace(browser, url, username, secret):
    for locale in ("zh-CN", "en-US"):
        context = browser.new_context(locale=locale)
        try:
            page = context.new_page()
            page.set_default_timeout(10000)
            enter(page, url, username, secret)
            page.get_by_test_id("auth-submit").click()
            page.wait_for_url("**/p/overview")
            page.get_by_role("navigation").locator('a[href="/p/apps"]').click()
            expect(page.get_by_test_id("app-admin-row-games")).to_be_visible()
            context.clear_cookies()
            with page.expect_response(
                lambda r: r.url.endswith("/api/v1/apps/catalog") and r.status == 401
            ) as expired:
                page.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
            assert expired.value.json().get("code") == "UNAUTHENTICATED"
            page.wait_for_url("**/login?**")
            assert parse_qs(urlsplit(page.url).query) == {
                "expired": ["1"],
                "next": ["/p/apps"],
            }
            expect(page.get_by_role("status")).to_have_text(
                messages(locale)["errors"]["SESSION_EXPIRED"]
            )
            credentials(page, username, secret)
            page.get_by_test_id("auth-submit").click()
            page.wait_for_url("**/p/apps")
            expect(page.get_by_test_id("app-admin-row-games")).to_be_visible()
            page.get_by_role(
                "button", name=messages(locale)["shell"]["logout"], exact=True
            ).click()
            page.wait_for_url("**/login")
        finally:
            context.close()
    print(
        "PASS  Expired workspace sessions receive a genuine 401, show localized guidance, and return to the application catalog after login"
    )


def server_cookie(response, name, secure, path):
    emitted = SimpleCookie()
    for header in response.headers_array():
        if header["name"].lower() == "set-cookie":
            emitted.load(header["value"])
    assert name in emitted, "Expected entry-point session cookie is missing"
    cookie = emitted[name]
    assert bool(cookie["secure"]) == secure, "Unexpected Secure flag"
    assert cookie["httponly"] and cookie["samesite"].lower() == "lax", (
        "Unexpected session cookie policies"
    )
    assert cookie["path"] == path, "Unexpected session cookie path"
    assert set(emitted).intersection({"ICPSESSION", "ICPLOCALSESSION"}) == {name}


def entry_points(browser, primary, local, username, secret, primary_secure):
    # Cookie matching does not distinguish TCP ports. Sharing the cookie jar
    # is essential: separate contexts would miss accidental session reuse.
    one, two = urlsplit(primary), urlsplit(local)
    if one.hostname != two.hostname or one.port == two.port:
        raise ValueError("Use two entry points on different ports of the same host")
    jar = browser.new_context(locale="en-US")
    try:
        page = jar.new_page()
        page.set_default_timeout(10000)

        # Use Chromium's network stack for these requests. APIRequestContext has
        # different loopback Secure-cookie semantics from browser navigation.
        def fetch_status(origin, endpoint):
            page.goto(origin + "/login")
            return page.evaluate(
                "path => fetch(path).then(r => r.status)", PREFIX + endpoint
            )

        def cookie_check(origin, name, secure, path):
            page.goto(origin + "/login")
            with page.expect_response(
                lambda r: r.url == origin + PREFIX + "csrf"
            ) as observed:
                page.evaluate(
                    "path => fetch(path).then(r => r.status)", PREFIX + "csrf"
                )
            assert observed.value.status == 200
            server_cookie(observed.value, name, secure, path)

        cookie_check(primary, "ICPSESSION", primary_secure, "/")
        enter(page, primary, username, secret)
        page.get_by_test_id("auth-submit").click()
        page.wait_for_url("**/p/overview")
        assert fetch_status(local, "me") == 401, (
            "Main session was accepted on the local entry point"
        )
        cookie_check(local, "ICPLOCALSESSION", False, "/api/")
        enter(page, local, username, secret)
        page.get_by_test_id("auth-submit").click()
        page.wait_for_url("**/p/overview")
        assert (
            page.evaluate("path => fetch(path).then(r => r.status)", PREFIX + "me")
            == 200
        )

        # Sign out at each origin while the other still has a live session.
        def logout():
            page.get_by_role(
                "button", name=messages("en-US")["shell"]["logout"], exact=True
            ).click()
            page.wait_for_url("**/login")

        assert fetch_status(primary, "me") == 200
        logout()
        assert fetch_status(primary, "me") == 401, (
            "Local session was accepted on main entry point"
        )
        assert fetch_status(local, "me") == 200, (
            "Main logout invalidated the local session"
        )
        enter(page, primary, username, secret)
        page.get_by_test_id("auth-submit").click()
        page.wait_for_url("**/p/overview")
        assert fetch_status(local, "me") == 200
        logout()
        assert fetch_status(local, "me") == 401
        assert fetch_status(primary, "me") == 200, (
            "Local logout invalidated the main session"
        )
        logout()
        assert fetch_status(primary, "me") == 401

        # Standard CookieJar enforces Secure on HTTP even on a loopback address.
        # A fictional account can only reach credential validation if its token
        # and the local session cookie made it back to the server together.
        for url, secure in [(primary, primary_secure), (local, False)]:
            http = Client(url)
            status, value = http.raw(
                "POST",
                "/auth/login",
                {"username": unique("absent"), "password": password()},
            )
            enforced = secure and urlsplit(url).scheme == "http"
            expected = (
                (403, "CSRF_INVALID") if enforced else (401, "INVALID_CREDENTIALS")
            )
            assert (status, value.get("code")) == expected, status
    finally:
        jar.close()
    print(
        "PASS  Main/local cookie names, paths, HttpOnly, SameSite, Secure policy, independent logins/logout, and strict HTTP client"
    )


def main():
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    parser.add_argument(
        "--url", default=os.getenv("ICP_TEST_URL") or "http://127.0.0.1:3190"
    )
    parser.add_argument(
        "--local-url", help="Also test this loopback HTTP entry point alongside --url"
    )
    parser.add_argument(
        "--cookies-only",
        action="store_true",
        help="Run only the paired entry-point checks",
    )
    parser.add_argument(
        "--primary-http",
        action="store_true",
        help="Expect the main cookie without Secure in paired checks",
    )
    args = parser.parse_args()
    if args.cookies_only and not args.local_url:
        parser.error("--cookies-only requires --local-url")
    username, secret = (
        setting("ICP_ADMIN_USERNAME", "admin"),
        setting("ICP_ADMIN_PASSWORD"),
    )
    if not secret:
        parser.error(
            "Configure the isolated instance credentials with ICP_TEST_ENV_FILE or ICP_ADMIN_PASSWORD"
        )
    url = args.url.rstrip("/")
    executable = (
        os.getenv("ICP_CHROMIUM")
        or shutil.which("chromium")
        or shutil.which("google-chrome")
    )
    with sync_playwright() as p:
        browser = p.chromium.launch(executable_path=executable)
        try:
            if not args.cookies_only:
                native_login(url, username, secret)
                public_home(browser, url, username, secret)
                login_ui(browser, url, username, secret)
                expired_workspace(browser, url, username, secret)
            if args.local_url:
                entry_points(
                    browser,
                    url,
                    args.local_url.rstrip("/"),
                    username,
                    secret,
                    not args.primary_http,
                )
        finally:
            browser.close()


if __name__ == "__main__":
    main()
