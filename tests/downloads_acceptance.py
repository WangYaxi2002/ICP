"""Verify APK downloads through the web gateway of an isolated ICP instance."""
from urllib.error import HTTPError

from app_catalog_acceptance import require_test_instance
from ledger_acceptance import GRANTS, READ, WEIGHT, Company, open_account
from support import ROOT, Client, platform, unique

DOWNLOAD = "icp:file:download"
APPS = ("ledger", "weight")


def blocked(client, path, expected=403):
    for method, headers in [("GET", {}), ("HEAD", {}), ("GET", {"Range": "bytes=0-3"})]:
        status, _ = client.raw(method, path, extra_headers={"Accept": "*/*", **headers})
        assert status == expected, (method, path, headers, status)


def no_public_copy(guest, filename):
    for prefix in ("/", "/assets/", "/downloads/", "/mobile/dist/"):
        path = prefix + filename
        try:
            with guest.http.open(guest.base + path, timeout=15):
                raise AssertionError(f"Static APK path should be blocked: {path}")
        except HTTPError as error:
            with error:
                assert error.code == 404, (path, error.code)


def verify_file(client, path, item):
    code = item["code"]
    filename = f"icp-{code}.apk"
    expected = (ROOT / "mobile/dist" / filename).read_bytes()
    assert item["nameZh"] and item["nameEn"]
    assert item["fileName"] == filename and item["sizeBytes"] == len(expected)
    with client.http.open(client.base + "/api/v1" + path + "/" + code, timeout=25) as response:
        headers = response.headers
        assert response.status == 200
        assert headers.get_content_type() == "application/vnd.android.package-archive"
        assert headers.get_content_disposition() == "attachment" and headers.get_filename() == filename
        assert "no-store" in headers["Cache-Control"]
        assert response.read() == expected, filename


def main():
    require_test_instance()
    guest, root = Client(), platform()
    team = Company.create([*GRANTS, DOWNLOAD])
    admin = team.owner.client
    path = team.base + "/downloads"
    member = open_account(team, [READ, WEIGHT])
    user = member.client
    edit = team.base + "/members/" + member.id

    def menu_visible():
        access = user.call("GET", team.base + "/access")
        visible = any(m["route"] == "downloads" for m in access["menus"])
        assert visible == (DOWNLOAD in access["permissions"])
        return visible

    assert not menu_visible()
    guest.denied("GET", path, statuses=(401,))
    user.denied("GET", path, statuses=(403,))
    for code in APPS:
        blocked(guest, path + "/" + code, 401)
        blocked(root, path + "/" + code)
        blocked(user, path + "/" + code)
        no_public_copy(guest, f"icp-{code}.apk")
    print("PASS  Anonymous, platform-only and app-only accounts cannot fetch private APKs")

    role = admin.role(team.id, unique("download"), [DOWNLOAD])
    admin.call("PUT", edit, {"roleIds": [role["id"]]})
    assert menu_visible()
    files = user.call("GET", path)
    assert sorted(item["code"] for item in files) == list(APPS), files
    for item in files:
        verify_file(user, path, item)
    blocked(user, path + "/other.apk", 404)
    print("PASS  Authorized downloads match both signed builds and forbid shared caching")

    other = unique("other")
    created = root.call("POST", "/platform/tenants", {"name": other, "code": other})
    assert DOWNLOAD not in created["tenant"]["permissionCodes"]
    user.accept(created["inviteToken"])
    blocked(user, path + "/ledger")
    blocked(user, "/tenants/" + created["tenant"]["id"] + "/downloads/ledger")
    user.switch(team.id)
    admin.call("PUT", edit, {"appPermissionCodes": [READ]})
    assert [item["code"] for item in user.call("GET", path)] == ["ledger"]
    blocked(user, path + "/weight")
    admin.call("PUT", edit, {"roleIds": []})
    assert not menu_visible()
    user.denied("GET", path, statuses=(403,))
    blocked(user, path + "/ledger")
    admin.call("PUT", edit, {"roleIds": [role["id"]]})
    assert menu_visible()
    root.call("PUT", "/platform/tenants/" + team.id,
              {"name": unique("downloads"), "enabled": True, "permissionCodes": GRANTS})
    assert not menu_visible()
    blocked(user, path + "/ledger")
    blocked(admin, path + "/ledger")
    print("PASS  Switching enterprises and revoking app or download access invalidate direct links")


if __name__ == "__main__":
    main()
