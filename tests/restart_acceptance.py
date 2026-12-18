"""Restart a disposable Compose stack and verify a member's data and Redis session."""
import argparse
from pathlib import Path
import subprocess
import time
from urllib.error import URLError

from support import company, platform, registered, unique


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", required=True, help="Compose project serving ICP_TEST_URL")
    project = parser.parse_args().project
    root = platform()
    tenant = company(root, "restart")
    tenant_id = tenant["tenant"]["id"]
    owner = registered(tenant["inviteToken"], "restart-owner")
    owner.client.switch(tenant_id)
    role = owner.client.role(tenant_id, unique("persistent-role"), ["icp:member:read"])

    compose = ["docker", "compose", "-p", project]
    workdir = Path(__file__).resolve().parents[1]
    subprocess.run([*compose, "restart"], cwd=workdir, check=True)
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        try:
            if root.raw("GET", "/health") == (200, {"status": "UP"}):
                break
        except (URLError, ConnectionError):
            pass
        time.sleep(1)
    else:
        raise RuntimeError("ICP did not become healthy after restart")

    me = owner.client.call("GET", "/me")
    assert me["id"] == owner.id and me["activeTenantId"] == tenant_id, me["id"]
    roles = owner.client.call("GET", f"/tenants/{tenant_id}/roles")
    assert any(item["id"] == role["id"] and item["permissionCodes"] == ["icp:member:read"]
               for item in roles)
    print("PASS  PostgreSQL saved the account, membership and role; Redis preserved the session")


if __name__ == "__main__":
    main()
