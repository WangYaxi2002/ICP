"""Private weight history, CSV, calculations and goal shapes on the real HTTP API."""
from concurrent.futures import ThreadPoolExecutor
import csv
from datetime import date, timedelta
from io import StringIO
from statistics import linear_regression
from urllib.request import Request

from game_fixtures import EnterprisePlayers


def dashboard(user, window="all"):
    return user.client.call("GET", f"/weight?range={window}")


def put(user, day, mass, unit="kg", note=""):
    return user.client.call("PUT", "/weight/entries/" + day.isoformat(), {
        "unit": unit, "weight": mass, "note": note,
    })


def near(actual, expected, tolerance=0.011):
    assert actual is not None and abs(float(actual) - expected) <= tolerance, (actual, expected)


def main():
    team = EnterprisePlayers.create(game_access=False)
    team.set_player_permissions(["weight:journal:use"])
    alice, bob = team.owner, team.recruit("weight")
    initial = dashboard(alice)
    assert initial["entries"] == [] and initial["stats"]["totalCount"] == 0
    today = date.fromisoformat(initial["today"])
    rows = [(-13, 83), (-8, 82), (-1, 80.5), (0, 80.25)]
    for offset, mass in rows:
        put(alice, today + timedelta(days=offset), mass)
    note = '晨起, "morning"'
    put(alice, today, 160.5, "jin", note)
    full = dashboard(alice)
    entries = full["entries"]
    assert [r["date"] for r in entries] == [(today + timedelta(days=d)).isoformat() for d, _ in reversed(rows)]
    assert entries[0]["note"] == note
    stats = full["stats"]
    assert stats["totalCount"] == len(entries) == stats["count"] == 4
    assert stats["streak"] == 2
    near(stats["latestKg"], 80.25)
    near(stats["averageKg"], sum(m for _, m in rows) / len(rows))
    near(stats["minKg"], 80.25)
    near(stats["maxKg"], 83)
    near(stats["changeKg"], -2.75)
    short = dashboard(alice, 7)
    assert {r["date"] for r in short["entries"]} == {today.isoformat(), (today - timedelta(days=1)).isoformat()}
    for window in [30, 90]:
        assert dashboard(alice, window)["stats"]["count"] == 4
    assert len(full["weeks"]) == 8
    week_begin = today - timedelta(days=today.weekday())
    this_week = next(w for w in full["weeks"] if w["startDate"] == week_begin.isoformat())
    masses = [mass for offset, mass in rows if today + timedelta(days=offset) >= week_begin]
    assert stats["weekCount"] == this_week["count"] == len(masses)
    near(this_week["averageKg"], sum(masses) / len(masses))

    target = {"type": "lose", "startKg": 83, "targetKg": 77, "targetDate": (today + timedelta(days=80)).isoformat()}
    alice.client.call("PUT", "/weight/profile", {"heightCm": 175, "goal": target})
    goal = dashboard(alice)
    near(goal["stats"]["bmi"], 80.25 / 1.75**2, 0.06)
    assert goal["stats"]["bmiCategory"] == "overweight"
    assert not goal["goalStats"]["reached"]
    near(goal["goalStats"]["remainingKg"], 3.25)
    near(goal["goalStats"]["progressPercent"], 100 * (83 - 80.25) / (83 - 77), 0.51)
    from math import ceil
    slope = linear_regression([d for d, _ in rows], [m for _, m in rows]).slope
    assert goal["goalStats"]["estimatedDays"] == ceil((77 - 80.25) / slope)
    target.update(type="maintain", startKg=80.25, targetKg=80)
    alice.client.call("PUT", "/weight/profile", {"heightCm": 175, "goal": target})
    assert dashboard(alice)["goalStats"]["reached"]
    print("PASS  Daily upsert, jin/kg, rolling ranges, eight weeks, streak, BMI, progress and trend prediction")

    request = Request(alice.client.base + "/api/v1/weight/export.csv")
    with alice.client.http.open(request, timeout=15) as resp:
        assert resp.status == 200 and "csv" in resp.headers["Content-Type"].lower()
        exported = list(csv.reader(StringIO(resp.read().decode("utf-8-sig"))))
    assert len(exported) == 5 and any(today.isoformat() in row and note in row for row in exported)

    # A second account on the same day has an independent timeline and profile.
    assert dashboard(bob)["entries"] == [] and dashboard(bob)["profile"]["heightCm"] is None
    put(bob, today, 100)
    assert len(dashboard(bob)["entries"]) == 1
    near(dashboard(alice)["stats"]["latestKg"], 80.25)
    for mass in [19.99, 400.01]:
        alice.client.denied("PUT", "/weight/entries/" + today.isoformat(), {"unit": "kg", "weight": mass}, (400, 422))
    alice.client.denied("PUT", "/weight/entries/" + today.isoformat(), {"unit": "kg", "weight": 80, "note": "a" * 201}, (400, 422))
    alice.client.denied("DELETE", "/weight/entries", {"confirm": False}, (400, 422))
    # Moving an existing date is atomic and refuses to overwrite another date.
    original = (today - timedelta(days=13)).isoformat()
    edited = (today - timedelta(days=12)).isoformat()
    move = {"weight": 83, "unit": "kg", "note": "moved", "originalDate": original}
    alice.client.denied("PUT", "/weight/entries/" + today.isoformat(), move, (409,))
    alice.client.call("PUT", "/weight/entries/" + edited, move)
    assert {r["date"] for r in dashboard(alice)["entries"]} == {
        edited, today.isoformat(), (today - timedelta(days=1)).isoformat(), (today - timedelta(days=8)).isoformat(),
    }
    alice.client.call("DELETE", "/weight/entries/" + edited)
    assert dashboard(alice)["stats"]["totalCount"] == 3
    alice.client.call("DELETE", "/weight/entries", {"confirm": True})
    assert dashboard(alice)["entries"] == []
    assert len(dashboard(bob)["entries"]) == 1 and dashboard(bob)["stats"]["latestKg"] == 100

    # Independent authenticated sessions write one daily record concurrently.
    from support import Client, Identity
    parallel = Client()
    parallel.login(bob.username, bob.secret)
    other_session = Identity(parallel, bob.username, bob.secret, bob.id)
    with ThreadPoolExecutor(2) as pool:
        tasks = [pool.submit(put, who, today, mass) for who, mass in [(bob, 98), (other_session, 99)]]
        for task in tasks:
            task.result()
    final = dashboard(bob)
    assert len(final["entries"]) == 1 and final["stats"]["latestKg"] in (98, 99)
    # Detect stale edits/deletes across sessions, including edits racing a deletion.
    from urllib.parse import urlencode
    path = "/weight/entries/" + today.isoformat()
    stale = final["entries"][0]
    changed = parallel.call("PUT", path, {"weight": 97, "unit": "kg", "originalDate": stale["date"],
                            "expectedUpdatedAt": stale["updatedAt"]})
    assert changed["updatedAt"] != stale["updatedAt"]
    obsolete = {"weight": 96, "unit": "kg", "originalDate": stale["date"],
                "expectedUpdatedAt": stale["updatedAt"]}
    assert bob.client.raw("PUT", path, obsolete) == (409, {"code": "WEIGHT_STALE_ENTRY"})
    assert bob.client.raw("DELETE", path + "?" + urlencode({"expectedUpdatedAt": stale["updatedAt"]})) == (
        409, {"code": "WEIGHT_STALE_ENTRY"})
    assert dashboard(bob)["entries"][0]["kg"] == 97
    parallel.call("DELETE", path + "?" + urlencode({"expectedUpdatedAt": changed["updatedAt"]}))
    bob.client.denied("PUT", path, {**obsolete, "expectedUpdatedAt": changed["updatedAt"]}, (404,))
    assert dashboard(bob)["entries"] == []

    # Bounded reads still use older sparse observations for goal estimates and retain global counts.
    bob.client.call("PUT", "/weight/profile", {"heightCm": None, "goal": {
        "type":"lose", "startKg":100, "targetKg":75, "targetDate":(today+timedelta(days=365)).isoformat()}})
    for offset, mass in [(-720,100),(-180,95),(-60,90)]:
        put(bob,today+timedelta(days=offset),mass)
    full_sparse = dashboard(bob)
    narrow = dashboard(bob,7)
    assert narrow["entries"] == [] and narrow["stats"]["totalCount"] == 3
    assert narrow["stats"]["latestKg"] == 90 and narrow["stats"]["streak"] == 0
    assert narrow["goalStats"] == full_sparse["goalStats"] and narrow["goalStats"]["estimatedDays"] > 0
    print("PASS  Stale edits and deletions, deleted-entry resurrection, bounded sparse-history metrics")
    print("PASS  CSV quoting, account privacy, validation, per-day concurrency, single/bulk deletion")


if __name__ == "__main__":
    main()
