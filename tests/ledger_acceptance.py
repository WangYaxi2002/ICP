"""Exercise enterprise account provisioning and the shared ledger in an isolated ICP."""

import csv
from dataclasses import dataclass
from decimal import Decimal
from io import StringIO
from urllib.parse import urlencode
from urllib.request import Request
from uuid import uuid4

from app_catalog_acceptance import require_test_instance
from support import Client, Identity, password, platform, registered, unique

READ = "ledger:book:read"
WRITE = "ledger:book:write"
WEIGHT = "weight:journal:use"
GAMES = "games:room:play"
GRANTS = [
    READ,
    WRITE,
    WEIGHT,
    GAMES,
    "icp:member:read",
    "icp:member:manage",
    "icp:member:invite",
    "icp:role:read",
    "icp:role:manage",
    "icp:audit:read",
]


@dataclass
class Company:
    id: str
    owner: Identity

    @property
    def base(self):
        return "/tenants/" + self.id

    @property
    def ledger(self):
        return self.base + "/ledger"

    @classmethod
    def create(cls, grants=None):
        name = unique("ledger")
        made = platform().call(
            "POST",
            "/platform/tenants",
            {
                "name": name,
                "code": name,
                "permissionCodes": GRANTS if grants is None else grants,
            },
        )
        tid = made["tenant"]["id"]
        owner = registered(made["inviteToken"], "ledger-admin")
        owner.client.switch(tid)
        return cls(tid, owner)


def create_body(username, temporary, apps, roles=None):
    return {
        "username": username,
        "displayName": "QA " + username,
        "temporaryPassword": temporary,
        "roleIds": roles or [],
        "appPermissionCodes": apps,
    }


def open_account(team, apps, roles=None, name=None):
    name = name or unique("staff")
    temporary, permanent = password(), password()
    status, record = team.owner.client.raw(
        "POST", team.base + "/members", create_body(name, temporary, apps, roles)
    )
    assert (
        status == 201 and record["username"] == name and record["mustChangePassword"]
    ), (status, record)
    client = Client()
    assert client.login(name, temporary)["mustChangePassword"]
    status, result = client.raw("POST", "/auth/switch-tenant", {"tenantId": team.id})
    assert status == 403 and result["code"] == "PASSWORD_CHANGE_REQUIRED", (
        status,
        result,
    )
    assert not client.call(
        "POST",
        "/auth/change-password",
        {"currentPassword": temporary, "newPassword": permanent},
    )["mustChangePassword"]
    client.update_csrf()
    client.call("POST", "/auth/logout")
    client.update_csrf()
    client.denied(
        "POST",
        "/auth/login",
        {"username": name, "password": temporary},
        statuses=(401,),
    )
    me = client.login(name, permanent)
    assert me["id"] == record["accountId"] and not me["mustChangePassword"]
    client.switch(team.id)
    return Identity(client, name, permanent, me["id"])


def codes(user, team):
    return set(user.client.call("GET", team.base + "/access")["permissions"])


def ledger_only_company():
    team = Company.create([READ])
    permissions = codes(team.owner, team)
    assert {
        "icp:member:read",
        "icp:member:manage",
        "icp:member:invite",
        READ,
    } <= permissions
    assert not {GAMES, WEIGHT, WRITE, "icp:role:manage"} & permissions
    options = team.owner.client.call("GET", team.base + "/member-app-options")
    assert [
        (row["appCode"], [p["code"] for p in row["permissions"]]) for row in options
    ] == [
        ("ledger", [READ]),
    ]
    staff = open_account(team, [READ])
    assert codes(staff, team) == {READ}
    assert staff.client.call("GET", team.ledger + "/entries")["items"] == []
    staff.client.denied(
        "POST", team.base + "/members", create_body(unique("denied"), password(), [])
    )
    staff.client.denied("GET", team.base + "/member-app-options")
    team.owner.client.denied(
        "POST", team.base + "/roles", {"name": "Not granted", "permissionCodes": []}
    )
    print(
        "PASS  Enterprise with only ledger read can provision members; staff and advanced administration stay restricted"
    )


def accounting(team, user):
    api, base = user.client, team.ledger

    def add(resource, body):
        return api.call("POST", base + "/" + resource, body)

    cash = add("accounts", {"name": "Cash", "openingBalance": 1000.25})
    bank = add("accounts", {"name": "Bank", "openingBalance": 500.10})
    sale = add("categories", {"name": "Revenue", "type": "INCOME"})
    food = add("categories", {"name": "Supplies", "type": "EXPENSE"})
    project = add("projects", {"name": "Spring fair", "budget": 500})
    cid, bid, pid = cash["id"], bank["id"], project["id"]
    income = {
        "date": "2025-03-28",
        "type": "INCOME",
        "amount": 450.50,
        "accountId": cid,
        "categoryId": sale["id"],
        "projectId": pid,
        "note": 'March, "sales"',
    }
    expense = {
        "date": "2025-04-01",
        "type": "EXPENSE",
        "amount": 125.25,
        "accountId": cid,
        "categoryId": food["id"],
        "projectId": pid,
        "note": "Event supplies",
    }
    transfer = {
        "date": "2025-04-02",
        "type": "TRANSFER",
        "amount": 200,
        "accountId": cid,
        "toAccountId": bid,
        "note": "Cash deposit",
    }
    fee = {
        "date": "2025-04-03",
        "type": "EXPENSE",
        "amount": 33.10,
        "accountId": bid,
        "note": "Bank fee",
    }
    headers = {"Idempotency-Key": str(uuid4())}
    created, inc = api.raw("POST", base + "/entries", income, extra_headers=headers)
    retried, same = api.raw("POST", base + "/entries", income, extra_headers=headers)
    assert 200 <= created < 300 and 200 <= retried < 300 and inc["id"] == same["id"]
    conflict, _ = api.raw(
        "POST", base + "/entries", {**income, "amount": 1}, extra_headers=headers
    )
    assert (
        conflict == 409
        and api.call("GET", base + "/entries/" + inc["id"])["amount"] == 450.50
    )
    exp, move, charge = [add("entries", item) for item in (expense, transfer, fee)]
    stats = api.call("GET", base + "/stats")
    assert (stats["income"], stats["expense"], stats["net"]) == (
        450.5,
        158.35,
        292.15,
    ), stats
    balances = {row["id"]: row["balance"] for row in stats["accounts"]}
    assert balances == {cid: 1125.50, bid: 667.00}, balances
    project_row = next(p for p in stats["projects"] if p["id"] == pid)
    assert (
        project_row["budget"],
        project_row["income"],
        project_row["expense"],
        project_row["net"],
    ) == (500, 450.5, 125.25, 325.25)
    assert abs(Decimal(str(project_row["progress"])) - Decimal("25.05")) <= Decimal(
        ".05"
    )
    # Budget alerts use all project expenses even when the report only shows April supplies.
    march = add("entries", {**expense, "date": "2025-03-01", "categoryId": None, "amount": 400})
    project_transfer = add("entries", {**transfer, "projectId": pid})
    period = urlencode({"from": "2025-04-01", "to": "2025-04-30", "categoryId": food["id"], "projectId": pid})
    april = api.call("GET", base + "/stats?" + period)
    assert len(april["days"]) == 30
    assert april["days"][0] == {"date": "2025-04-01", "income": 0, "expense": 125.25, "net": -125.25}
    assert april["days"][-1]["date"] == "2025-04-30" and all(d["net"] == 0 for d in april["days"][1:])
    assert april["months"] == [{"month": "2025-04", "income": 0, "expense": 125.25, "net": -125.25}]
    cross = api.call("GET", base + "/stats?from=2025-03-28&to=2025-04-02")
    assert [d["net"] for d in cross["days"]] == [450.50, 0, 0, 0, -125.25, 0]
    assert [(m["month"], m["net"]) for m in cross["months"]] == [("2025-03", 450.5), ("2025-04", -125.25)]
    assert "days" not in stats
    row = april["projects"][0]
    assert (april["expense"], row["expense"], row["progress"]) == (125.25, 125.25, 25.05)
    assert (row["lifetimeExpense"], row["lifetimeProgress"], row["overBudget"]) == (525.25, 105.05, True)
    # An archived project can exceed its budget by one cent even when the rounded percentage is 100.
    api.call("PUT", base + "/projects/" + pid, {"name": "Spring fair", "budget": 525.24, "archived": True})
    idle = api.call("GET", base + "/stats?" + urlencode({"from": "2026-01-01", "projectId": pid}))
    archived = idle["projects"][0]
    assert (idle["net"], archived["expense"], archived["progress"], archived["archived"]) == (0, 0, 0, True)
    assert (archived["lifetimeExpense"], archived["lifetimeProgress"], archived["overBudget"]) == (525.25, 100, True)
    api.call("PUT", base + "/projects/" + pid, {"name": "Spring fair", "budget": 500, "archived": False})
    api.call("DELETE", base + "/entries/" + march["id"])
    api.call("DELETE", base + "/entries/" + project_transfer["id"])
    months = {
        m["month"]: (m["income"], m["expense"], m["net"]) for m in stats["months"]
    }
    assert months["2025-03"] == (450.5, 0, 450.5) and months["2025-04"] == (
        0,
        158.35,
        -158.35,
    )
    assert any(
        r["id"] == food["id"] and r["expense"] == 125.25 for r in stats["categories"]
    )
    for params, ids in [
        ({"from": "2025-04-01", "to": "2025-04-01"}, {exp["id"]}),
        ({"accountId": bid}, {move["id"], charge["id"]}),
        ({"projectId": pid}, {inc["id"], exp["id"]}),
        ({"projectId": "none"}, {move["id"], charge["id"]}),
        ({"categoryId": food["id"]}, {exp["id"]}),
        ({"q": "March"}, {inc["id"]}),
        ({"type": "TRANSFER"}, {move["id"]}),
        (
            {
                "type": "EXPENSE",
                "accountId": cid,
                "categoryId": food["id"],
                "projectId": pid,
                "from": "2025-04-01",
                "to": "2025-04-01",
                "q": "supplies",
            },
            {exp["id"]},
        ),
    ]:
        subset = api.call("GET", base + "/entries?" + urlencode(params))
        assert (
            subset["total"] == len(ids) and {r["id"] for r in subset["items"]} == ids
        ), params
    page = api.call("GET", base + "/entries?page=2&pageSize=1")
    assert page["total"] == 4 and page["items"][0]["id"] == move["id"]
    filtered = api.call("GET", base + "/stats?type=TRANSFER")
    assert filtered["income"] == filtered["expense"] == filtered["net"] == 0
    assert {r["id"]: r["balance"] for r in filtered["accounts"]} == balances
    for locale, headers, kinds in (
        ("en-US", ["date", "type", "amount"], {"INCOME", "EXPENSE"}),
        ("zh-CN", ["日期", "类型", "金额"], {"收入", "支出"}),
    ):
        query = urlencode({"projectId": pid, "lang": locale, "pageSize": 1})
        request = Request(api.base + "/api/v1" + base + "/export.csv?" + query)
        with api.http.open(request, timeout=15) as response:
            assert response.status == 200 and "csv" in response.headers["Content-Type"]
            data = response.read()
        assert data.startswith(b"\xef\xbb\xbf")
        rows = list(csv.reader(StringIO(data.decode("utf-8-sig"))))
        assert rows[0][:3] == headers and {row[1] for row in rows[1:]} == kinds
        assert len(rows) == 3 and {row[-1] for row in rows[1:]} == {
            income["note"],
            expense["note"],
        }
    for invalid in [
        {**transfer, "toAccountId": cid},
        {**expense, "categoryId": sale["id"]},
        {**fee, "amount": 0},
    ]:
        api.denied("POST", base + "/entries", invalid, (400, 409, 422))
    update = {**income, "amount": 480.50, "expectedUpdatedAt": inc["updatedAt"]}
    api.call("PUT", base + "/entries/" + inc["id"], update)
    api.denied("PUT", base + "/entries/" + inc["id"], {**update, "amount": 1}, (409,))
    stale = urlencode({"expectedUpdatedAt": inc["updatedAt"]})
    api.denied("DELETE", base + "/entries/" + inc["id"] + "?" + stale, statuses=(409,))
    api.call("PUT", base + "/entries/" + move["id"], {**transfer, "amount": 150})
    api.call("DELETE", base + "/entries/" + exp["id"])
    updated = api.call("GET", base + "/stats")
    assert (updated["income"], updated["expense"], updated["net"]) == (
        480.50,
        33.10,
        447.40,
    )
    assert {r["id"]: r["balance"] for r in updated["accounts"]} == {
        cid: 1330.75,
        bid: 617.00,
    }
    api.call(
        "PUT",
        base + "/projects/" + pid,
        {"name": "Spring fair", "budget": 650, "archived": True},
    )
    assert api.call("GET", base + "/entries?projectId=" + pid)["total"] == 1
    api.denied("POST", base + "/entries", income, (400, 409, 422))
    print(
        "PASS  Cash, categories, project, receipts/payments, internal transfer, precision, edits/deletion, balances, filters, pages, CSV and budgets"
    )
    return cash


def member_edit_conflicts(team, user):
    admin = team.owner.client
    path = team.base + "/members/" + user.id
    role = admin.role(team.id, unique("reviewer"), ["icp:audit:read"])

    def snapshot():
        member = next(row for row in admin.call("GET", team.base + "/members") if row["accountId"] == user.id)
        return {key: member[key] for key in ("enabled", "roleIds", "appsExplicit", "appPermissionCodes")}

    admin.call("PUT", path, {"roleIds": [role["id"]]})
    opened = snapshot()
    admin.call("PUT", path, {"roleIds": [], "appPermissionCodes": [READ]})
    for stale in ({"roleIds": [role["id"]]}, {"appPermissionCodes": [READ, WRITE, WEIGHT]}):
        status, error = admin.raw("PUT", path, {**stale, "expected": opened})
        assert (status, error["code"]) == (409, "MEMBER_CHANGED")
    updated = snapshot()
    assert updated["roleIds"] == [] and updated["appPermissionCodes"] == [READ]
    # A concurrent edit of unrelated fields does not prevent a status-only update.
    admin.call("PUT", path, {"enabled": False, "expected": opened})
    admin.call("PUT", path, {"enabled": True, "appPermissionCodes": [READ, WRITE], "expected": snapshot()})
    assert codes(user, team) == {READ, WRITE}
    print("PASS  Stale role and app edits cannot restore revoked access; a fresh snapshot succeeds")


def main():
    require_test_instance()
    a = Company.create()
    b = Company.create([code for code in GRANTS if code != WRITE])
    own, path = a.owner.client, a.base
    options = own.call("GET", path + "/member-app-options")
    assert {r["appCode"] for r in options} == {"games", "weight", "ledger"}
    ledger = next(row for row in options if row["appCode"] == "ledger")
    assert {p["code"] for p in ledger["permissions"]} == {READ, WRITE}
    name = unique("staff")
    own.denied(
        "POST", path + "/members", create_body(name, password(), [WRITE]), (400,)
    )
    b.owner.client.denied(
        "POST",
        b.base + "/members",
        create_body(name, password(), [READ, WRITE]),
        (403,),
    )
    writer = open_account(a, [READ, WRITE], name=name)
    assert {READ, WRITE} <= codes(writer, a) and not {
        WEIGHT,
        GAMES,
        "icp:member:manage",
    } & codes(writer, a)
    member = next(
        m for m in own.call("GET", path + "/members") if m["accountId"] == writer.id
    )
    assert (
        member["roleIds"] == []
        and member["appsExplicit"]
        and set(member["appPermissionCodes"]) == {READ, WRITE}
    )
    assert {app["code"] for app in writer.client.call("GET", "/apps/catalog")} == {
        "ledger"
    }
    writer.client.denied("GET", "/weight")
    writer.client.denied("GET", path + "/games/rooms")
    for team in (a, b):
        team.owner.client.denied(
            "POST",
            team.base + "/members",
            create_body(writer.username.upper(), password(), [READ]),
            (409,),
        )
    assert not any(
        m["accountId"] == writer.id
        for m in b.owner.client.call("GET", b.base + "/members")
    )
    role = a.owner.client.role(
        a.id, "Delegated manager", ["icp:member:manage", "icp:audit:read", GAMES]
    )
    manager = open_account(a, [], [role["id"]])
    manager.client.denied(
        "POST", path + "/members", create_body(unique("denied"), password(), [READ])
    )
    manager.client.denied(
        "PUT", path + "/members/" + writer.id, {"appPermissionCodes": [WEIGHT]}
    )
    print(
        "PASS  New global account, mandatory password change, role-free app user, uniqueness and administrator-only provisioning"
    )
    member_edit_conflicts(a, writer)
    cash = accounting(a, writer)

    # Expose an additional workspace through the existing invitation flow. Its role grants remain independent.
    legacy = b.owner.client.role(b.id, "Legacy reader", [READ])
    writer.client.accept(b.owner.client.invite(b.id, legacy["id"]))
    writer.client.switch(b.id)
    assert codes(writer, b) == {READ}
    inherited = next(
        m for m in b.owner.client.call("GET", b.base + "/members") if m["accountId"] == writer.id
    )
    assert not inherited["appsExplicit"] and inherited["appPermissionCodes"] == [READ]
    assert not writer.client.call("GET", b.ledger + "/accounts")
    writer.client.denied(
        "POST", b.ledger + "/accounts", {"name": "Forbidden", "openingBalance": 1}
    )
    writer.client.denied("GET", a.ledger + "/stats")
    # Create a writable second book to test foreign IDs independently from role checks.
    c = Company.create()
    c.owner.client.denied(
        "PUT",
        c.ledger + "/accounts/" + cash["id"],
        {"name": "Foreign", "openingBalance": 0, "archived": False},
        (404,),
    )
    c.owner.client.denied(
        "POST",
        c.ledger + "/entries",
        {"accountId": cash["id"], "date": "2025-04-05", "type": "EXPENSE", "amount": 5},
        (400, 404, 409, 422),
    )
    writer.client.switch(a.id)
    role_read = a.owner.client.role(
        a.id, "Ledger role", [READ, WRITE, GAMES, WEIGHT, "icp:audit:read"]
    )
    own.call(
        "PUT",
        path + "/members/" + writer.id,
        {"roleIds": [role_read["id"]], "appPermissionCodes": [READ]},
    )
    assert {READ, "icp:audit:read"} <= codes(writer, a) and not {
        WRITE,
        WEIGHT,
        GAMES,
    } & codes(writer, a)
    assert writer.client.call("GET", a.ledger + "/stats")["income"] == 480.50
    for method, route, body in [
        ("POST", "/accounts", {"name": "No", "openingBalance": 0}),
        ("PUT", "/accounts/" + cash["id"], {"name": "No", "openingBalance": 0}),
        (
            "POST",
            "/entries",
            {
                "type": "INCOME",
                "amount": 1,
                "accountId": cash["id"],
                "date": "2025-04-05",
            },
        ),
    ]:
        writer.client.denied(method, a.ledger + route, body)
    own.call("PUT", path + "/members/" + writer.id, {"appPermissionCodes": []})
    assert {app["code"] for app in writer.client.call("GET", "/apps/catalog")} == set()
    writer.client.denied("GET", a.ledger + "/accounts")
    own.call("PUT", path + "/members/" + writer.id, {"appPermissionCodes": [WEIGHT]})
    assert {app["code"] for app in writer.client.call("GET", "/apps/catalog")} == {"weight"}
    assert writer.client.call("GET", "/weight")["entries"] == []
    writer.client.switch(b.id)
    assert codes(writer, b) == {READ}
    writer.client.denied("GET", "/weight", statuses=(403,))
    assert writer.client.call("GET", b.ledger + "/stats")["income"] == 0
    print(
        "PASS  Explicit grants replace app roles, regular permissions remain, cross-enterprise isolation, immediate read-only and empty grants"
    )
    print(
        "PASS  Existing invited memberships retain their independent role-based application permissions"
    )
    ledger_only_company()


if __name__ == "__main__":
    main()
