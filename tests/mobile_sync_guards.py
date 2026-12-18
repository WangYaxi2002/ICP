"""Exercise conditional mobile writes from two sessions against a disposable ICP."""

from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from threading import Barrier

from app_catalog_acceptance import require_test_instance
from ledger_acceptance import Company
from support import Client


def race(clients, path, choices, **condition):
    """Both clients wrote from the same snapshot. Exactly one may commit."""
    start = Barrier(2)

    def put(client, body):
        start.wait(timeout=10)
        return client.raw("PUT", path, {**body, **condition})

    with ThreadPoolExecutor(max_workers=2) as pool:
        replies = list(pool.map(put, clients, choices))
    successes = [i for i, (status, _) in enumerate(replies) if 200 <= status < 300]
    assert len(successes) == 1, (path, replies)
    winner = successes[0]
    status, error = replies[1 - winner]
    assert status == 409 and error.get("code"), (path, replies)
    return choices[winner]


def weight(clients):
    web, phone = clients
    initial = phone.call("GET", "/weight")
    today = initial["today"]
    path = "/weight/entries/" + today
    choices = [
        {"weight": 65.25, "unit": "kg", "note": "Morning"},
        {"weight": 66.50, "unit": "kg", "note": "Evening"},
    ]
    created = race(clients, path, choices, createOnly=True)
    [entry] = web.call("GET", "/weight")["entries"]
    assert (entry["date"], entry["kg"], entry["note"]) == (today, created["weight"], created["note"])
    phone.denied("PUT", path, {"weight": 70, "unit": "kg", "createOnly": True}, (409,))
    assert web.call("GET", "/weight")["entries"] == [entry]
    edited = phone.call("PUT", path, {"weight": 67, "unit": "kg", "expectedUpdatedAt": entry["updatedAt"]})
    assert edited["kg"] == 67 and web.call("GET", "/weight")["entries"] == [edited]

    path = "/weight/profile"
    original = initial["profile"]
    assert original == {"heightCm": None, "goal": None}
    target = (date.fromisoformat(today) + timedelta(days=60)).isoformat()
    goal = {"type": "lose", "startKg": 67, "targetKg": 63, "targetDate": target}
    choices = [{"heightCm": height, "goal": goal} for height in (165, 170)]
    saved = race(clients, path, choices, expectedProfile=original)
    assert phone.call("GET", "/weight")["profile"] == saved
    stale_height = {**saved, "heightCm": 160}
    phone.denied("PUT", path, {**original, "expectedProfile": stale_height}, (409,))
    assert web.call("GET", "/weight")["profile"] == saved
    # Changing only a nested field must invalidate a previously fetched profile.
    newer = {**saved, "goal": {**goal, "targetKg": 62.25}}
    web.call("PUT", path, {**newer, "expectedProfile": saved})
    clear = {"heightCm": 169, "goal": None}
    phone.denied("PUT", path, {**clear, "expectedProfile": saved}, (409,))
    assert web.call("GET", "/weight")["profile"] == newer
    phone.call("PUT", path, {**clear, "expectedProfile": newer})
    assert web.call("GET", "/weight")["profile"] == clear
    print("PASS  Same-day creation and profile updates preserve concurrent changes")


def directories(clients, ledger):
    web, phone = clients
    for kind, field, values in [
        ("accounts", "openingBalance", (100, 101.25, 102.50)),
        ("categories", "name", ("Travel", "Bus", "Taxi")),
        ("projects", "budget", (None, 0, 210.75)),
    ]:
        collection = ledger + "/" + kind
        initial = {"name": kind, "archived": False, field: values[0]}
        if kind == "categories":
            initial["type"] = "EXPENSE"
        item = web.call("POST", collection, initial)
        path = collection + "/" + item["id"]

        def current():
            [stored] = web.call("GET", collection)
            assert stored["id"] == item["id"]
            return {key: stored[key] for key in initial}

        assert current() == initial
        choices = [{**initial, field: value} for value in values[1:]]
        saved = race(clients, path, choices, expectedItem=initial)
        assert current() == saved
        if kind == "accounts":
            # A transaction changes the displayed balance, not the editable snapshot.
            web.call("POST", ledger + "/entries", {
                "type": "EXPENSE", "amount": 3.25, "accountId": item["id"],
            })
        archived = {**saved, "archived": True}
        web.call("PUT", path, {**archived, "expectedItem": saved})
        phone.denied("PUT", path, {**initial, "expectedItem": saved}, (409,))
        if kind == "categories":
            wrong_type = {**archived, "type": "INCOME"}
            phone.denied("PUT", path, {**initial, "expectedItem": wrong_type}, (409,))
        assert current() == archived
        phone.call("PUT", path, {**initial, "expectedItem": archived})
        assert current() == initial
    print("PASS  Account, category and project updates reject stale fields and accept refreshed snapshots")


def main():
    require_test_instance()
    team = Company.create()
    phone = Client()
    phone.login(team.owner.username, team.owner.secret)
    phone.switch(team.id)
    clients = (team.owner.client, phone)
    weight(clients)
    directories(clients, team.ledger)


if __name__ == "__main__":
    main()
