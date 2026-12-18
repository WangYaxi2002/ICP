"""Exercise two real tenants through the public HTTP API."""
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier

from support import Client, company, password, platform, registered, unique


def catalog_flow(root, admin, tenant):
    tid = tenant["id"]
    code = unique("qa") + ":catalog:read"
    root.call("POST", "/platform/permissions", {"code": code, "nameZh": "查看测试项目", "nameEn": "View test item"})
    root.call("PUT", "/platform/permissions/" + code, {"nameZh": "读取测试项目", "nameEn": "Read test item"})
    expected_names = {"nameZh": "测试导航", "nameEn": "Test navigation"}
    payload = {**expected_names, "permissionCode": code, "sortOrder": 90, "route": "members", "enabled": True}
    root.denied("POST", "/platform/menus", {**payload, "nameEn": ""}, statuses=(400, 409, 422))
    menu = root.call("POST", "/platform/menus", payload)
    access_path = f"/tenants/{tid}/access"
    assert not any(m["id"] == menu["id"] for m in admin.call("GET", access_path)["menus"])
    tenant_path = "/platform/tenants/" + tid
    edit = {"name": tenant["name"], "enabled": True, "permissionCodes": tenant["permissionCodes"]}
    root.call("PUT", tenant_path, {**edit, "permissionCodes": [*edit["permissionCodes"], code]})
    published = next(m for m in admin.call("GET", access_path)["menus"] if m["id"] == menu["id"])
    assert all(published[key] == value for key, value in expected_names.items())
    root.call("PUT", tenant_path, edit)
    assert code not in admin.call("GET", access_path)["permissions"]
    root.call("DELETE", "/platform/menus/" + menu["id"])
    root.call("DELETE", "/platform/permissions/" + code)
    print("PASS  Bilingual catalog publication, tenant entitlements, menu filtering and removal")


def main():
    root = platform()
    a = company(root, "tenant-a")
    b = company(root, "tenant-b")
    aid, bid = a["tenant"]["id"], b["tenant"]["id"]
    ap, bp = f"/tenants/{aid}", f"/tenants/{bid}"
    owner = registered(a["inviteToken"], "owner")
    admin = owner.client
    admin.accept(b["inviteToken"])
    assert {m["tenantId"] for m in admin.call("GET", "/me")["memberships"]} == {aid, bid}

    admin.switch(aid)
    first = next(r for r in admin.call("GET", ap + "/roles") if r["isAdmin"])
    admin.denied("PUT", ap + "/members/" + owner.id, {"enabled": False, "roleIds": [first["id"]]}, (400, 403, 409, 422))
    status, reason = root.raw("PUT", "/platform/accounts/" + owner.id, {"enabled": False})
    assert status == 409 and reason["code"] == "LAST_ADMIN"
    admin.denied("GET", "/platform/accounts")
    admin.denied("GET", "/platform/overview")
    overview = root.call("GET", "/platform/overview")
    assert len(overview["tenants"]) <= 6 and overview["tenantCount"] >= 2
    assert overview["accountCount"] >= 2 and overview["permissionCount"] > 0
    filtered = root.call("GET", "/platform/overview?q=" + a["tenant"]["code"].upper())
    assert [row["id"] for row in filtered["tenants"]] == [aid]
    assert set(filtered["tenants"][0]) == {"id", "code", "name", "enabled", "createdAt"}
    assert root.call("GET", "/platform/overview?q=%25" + a["tenant"]["code"])["tenants"] == []
    root.denied("GET", "/platform/overview?q=" + "x" * 201, statuses=(400, 422))
    print("PASS  Platform totals, bounded tenant results, literal search and admin-only access")
    assert admin.raw("POST", ap + "/roles", {"name": unique("noc"), "permissionCodes": []}, csrf=False)[0] == 403
    print("PASS  Tenant invitation, platform boundary, protected administrator and CSRF")

    catalog_flow(root, admin, a["tenant"])
    read = "icp:member:read"
    reader = admin.role(aid, unique("reader"), [read])
    optional = admin.role(aid, unique("secondary"), ["icp:audit:read"])
    manager_role = admin.role(aid, unique("delegated"), ["icp:member:manage", "icp:role:manage", "icp:member:invite"])
    delegate = registered(admin.invite(aid, manager_role["id"]), "delegate")
    delegate.client.switch(aid)
    for protected in (first["id"], optional["id"]):
        delegate.client.denied("POST", ap + "/invitations", {"roleIds": [protected]})
        delegate.client.denied("PUT", ap + "/members/" + delegate.id, {"enabled": True, "roleIds": [protected]})
    delegate.client.denied("PUT", ap + "/roles/" + optional["id"], {"name": "unauthorized", "permissionCodes": []})
    print("PASS  Delegated administrators stay within their assigned permissions")

    token = admin.invite(aid, reader["id"])
    invitation = admin.call("GET", f"/invitations/{token}")
    assert invitation["tenantName"] == a["tenant"]["name"]
    member = registered(token, "member")
    user = member.client
    user.switch(aid)
    assert read in user.call("GET", ap + "/access")["permissions"]
    assert any(x["accountId"] == owner.id for x in user.call("GET", ap + "/members"))
    user.denied("POST", ap + "/roles", {"name": "probe", "permissionCodes": []})
    user.denied("GET", bp + "/members")
    user.denied("POST", "/auth/switch-tenant", {"tenantId": bid}, (400, 403, 404))

    admin.switch(bid)
    other = admin.role(bid, unique("visitor"), ["icp:audit:read"])
    user.accept(admin.invite(bid, other["id"]))
    user.switch(bid)
    assert read not in user.call("GET", bp + "/access")["permissions"]
    user.denied("GET", bp + "/members")
    admin.denied("PUT", bp + "/roles/" + reader["id"], {"name": "no", "permissionCodes": []}, (400, 403, 404, 409, 422))
    admin.denied("PUT", bp + "/members/" + member.id, {"enabled": True, "roleIds": [reader["id"]]}, (400, 403, 404, 409, 422))
    print("PASS  One account in two enterprises, independent grants, foreign-object rejection")

    admin.switch(aid)
    user.switch(aid)
    admin.call("PUT", ap + "/members/" + member.id, {"enabled": True, "roleIds": [reader["id"], optional["id"]]})
    assert {read, "icp:audit:read"} <= set(user.call("GET", ap + "/access")["permissions"])
    admin.call("PUT", ap + "/roles/" + reader["id"], {"name": reader["name"], "permissionCodes": []})
    user.denied("GET", ap + "/members")
    admin.call("PUT", ap + "/members/" + member.id, {"enabled": False, "roleIds": [reader["id"]]})
    user.denied("GET", ap + "/access")
    user.switch(bid)
    assert "icp:audit:read" in user.call("GET", bp + "/access")["permissions"]
    print("PASS  Multiple roles, immediate revocation and tenant-only suspension")

    # Two existing users may possess an invitation before either has accepted it.
    admin.switch(bid)
    pending = [registered(admin.invite(bid, other["id"]), "racer").client for _ in range(2)]
    admin.switch(aid)
    bound_token = admin.invite(aid, optional["id"])
    bound = Client()
    created = bound.register(unique("bound"), password(), bound_token)
    assert not created["memberships"]
    assert bound.call("GET", "/apps/catalog") == []
    bound.denied("GET", "/weight", statuses=(403,))
    Client().denied("POST", "/auth/register", {
        "username": unique("extra"), "password": password(), "token": bound_token,
    }, (400, 403, 409, 410))
    pending[0].denied("POST", f"/invitations/{bound_token}/accept", statuses=(403, 404, 409, 410))
    bound.accept(bound_token)
    contested = admin.invite(aid, optional["id"])
    gate = Barrier(2)

    def accept(client):
        gate.wait(timeout=10)
        return client.raw("POST", f"/invitations/{contested}/accept")[0]

    with ThreadPoolExecutor(2) as pool:
        statuses = list(pool.map(accept, pending))
    assert sum(200 <= status < 300 for status in statuses) == 1 and all(status < 500 for status in statuses), statuses
    assert Client().call("GET", f"/invitations/{contested}")["status"] == "USED"
    unused = admin.invite(aid, optional["id"])
    before = admin.call("GET", ap + "/invitations")
    current = next(i for i in before if i["status"] == "PENDING")
    admin.call("DELETE", ap + "/invitations/" + current["id"])
    assert Client().call("GET", f"/invitations/{unused}")["status"] == "REVOKED"
    admin.denied("POST", f"/invitations/{unused}/accept", statuses=(400, 403, 404, 409, 410))
    assert admin.call("GET", ap + "/audit")
    print("PASS  Atomic invitation consumption, revocation and enterprise audit")

    temporary, permanent = password(), password()
    root.call("POST", "/platform/accounts/" + member.id + "/reset-password", {"password": temporary})
    user.denied("GET", "/me", statuses=(401, 403))
    assert user.login(member.username, temporary)["mustChangePassword"]
    user.denied("POST", "/auth/switch-tenant", {"tenantId": bid})
    result = user.call("POST", "/auth/change-password", {"currentPassword": temporary, "newPassword": permanent})
    assert not result["mustChangePassword"]
    user.update_csrf()
    user.switch(bid)
    assert "icp:audit:read" in user.call("GET", bp + "/access")["permissions"]
    print("PASS  Password reset, forced change and session renewal")

    root.call("PUT", "/platform/accounts/" + member.id, {"enabled": False})
    user.denied("GET", "/me", statuses=(401, 403))
    print("PASS  Global suspension invalidates access for the active session")


if __name__ == "__main__":
    main()
