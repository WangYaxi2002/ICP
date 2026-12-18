"""Shared acceptance-test client. Run against a disposable Compose project."""
from __future__ import annotations

import json
import os
import secrets
from dataclasses import dataclass
from http.cookiejar import CookieJar
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener

ROOT = Path(__file__).resolve().parents[1]


def setting(key, fallback=None):
    if key in os.environ:
        return os.environ[key]
    env_file = Path(os.getenv("ICP_TEST_ENV_FILE", ROOT / ".env"))
    if env_file.exists():
        for line in env_file.read_text().splitlines():
            name, separator, value = line.partition("=")
            if separator and name.strip() == key:
                return value.strip().strip('"').strip("'")
    return fallback


def base_url():
    return setting("ICP_TEST_URL", "http://127.0.0.1:" + setting("ICP_HTTP_PORT", "3000")).rstrip("/")


def unique(prefix):
    return prefix + "-" + secrets.token_hex(4)


def password():
    return "Icp-a!" + secrets.token_urlsafe(17)


class Client:
    def __init__(self, url=None):
        self.base = url or base_url()
        self.http = build_opener(HTTPCookieProcessor(CookieJar()))
        self.csrf = {}

    def update_csrf(self):
        token = self.call("GET", "/auth/csrf")
        self.csrf = {token["headerName"]: token["token"]}

    def raw(self, method, path, body=None, csrf=True, extra_headers=None):
        data = json.dumps(body, ensure_ascii=False).encode() if body is not None else None
        headers = {"Accept": "application/json", "Content-Type": "application/json"}
        if csrf and method not in ("GET", "HEAD", "OPTIONS"):
            if not self.csrf:
                self.update_csrf()
            headers.update(self.csrf)
        if extra_headers:
            headers.update(extra_headers)
        request = Request(self.base + "/api/v1" + path, method=method, data=data, headers=headers)
        try:
            response = self.http.open(request, timeout=25)
        except HTTPError as e:
            response = e
        with response:
            raw = response.read()
            if not raw:
                result = None
            elif "json" in response.headers.get("Content-Type", ""):
                result = json.loads(raw)
            else:
                result = {"code": "NON_JSON_RESPONSE"}
            return response.status, result

    def call(self, method, path, body=None):
        status, result = self.raw(method, path, body)
        if not 200 <= status < 300:
            # Invitations are bearer secrets. Do not include their URLs in reports.
            safe_path = path.split("/invitations/")[0] if "/invitations/" in path else path
            raise AssertionError(f"{method} {safe_path} returned {status}: {result}")
        return result

    def denied(self, method, path, body=None, statuses=(403, 404)):
        status, result = self.raw(method, path, body)
        assert status in statuses and isinstance(result, dict) and result.get("code"), (method, status, result)

    def login(self, username, secret):
        self.update_csrf()
        result = self.call("POST", "/auth/login", {"username": username, "password": secret})
        self.update_csrf()
        return result

    def register(self, username, secret, token):
        result = self.call("POST", "/auth/register", {"username": username, "password": secret, "token": token})
        self.update_csrf()
        return result

    def accept(self, token):
        return self.call("POST", f"/invitations/{token}/accept")

    def switch(self, tenant):
        return self.call("POST", "/auth/switch-tenant", {"tenantId": tenant})

    def invite(self, tenant, role):
        return self.call("POST", f"/tenants/{tenant}/invitations", {"roleIds": [role]})["inviteToken"]

    def role(self, tenant, name, permissions):
        return self.call("POST", f"/tenants/{tenant}/roles", {"name": name, "permissionCodes": permissions})


@dataclass
class Identity:
    client: Client
    username: str
    secret: str
    id: str


def registered(token, prefix):
    client = Client()
    username = unique(prefix)
    secret = password()
    result = client.register(username, secret, token)
    client.accept(token)
    return Identity(client, username, secret, result["id"])


def platform():
    secret = setting("ICP_ADMIN_PASSWORD")
    if not secret:
        raise RuntimeError("Set ICP_ADMIN_PASSWORD or provide ICP_TEST_ENV_FILE")
    client = Client()
    client.login(setting("ICP_ADMIN_USERNAME", "admin"), secret)
    return client


def company(root, prefix):
    code = unique(prefix)
    # A parallel catalog test may publish a short-lived permission. Select the
    # intended capabilities explicitly so the fixtures do not adopt its grant.
    permissions = [
        "icp:member:read", "icp:member:manage", "icp:member:invite",
        "icp:role:read", "icp:role:manage", "icp:audit:read",
    ]
    return root.call("POST", "/platform/tenants", {"code": code, "name": "QA " + code, "permissionCodes": permissions})
