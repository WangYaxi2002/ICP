"""Advance a single test invitation's expiry in a disposable local Compose database."""
import hashlib
import os
import subprocess
from datetime import datetime, timezone

from support import ROOT, Client, company, platform, registered


def main():
    project = os.environ["COMPOSE_PROJECT_NAME"]
    root = platform()
    tenant = company(root, "expiry")
    owner = registered(tenant["inviteToken"], "expiry-owner")
    tid = tenant["tenant"]["id"]
    owner.client.switch(tid)
    role = owner.client.role(tid, "Expired invitation fixture", [])
    token = owner.client.invite(tid, role["id"])
    preview = Client().call("GET", f"/invitations/{token}")
    remaining = datetime.fromisoformat(preview["expiresAt"].replace("Z", "+00:00")) - datetime.now(timezone.utc)
    assert 47.9 < remaining.total_seconds() / 3600 <= 48.01, remaining
    digest = hashlib.sha256(token.encode("ascii")).hexdigest()
    subprocess.run(
        ["docker", "compose", "-p", project, "exec", "-T", "postgres",
         "psql", "-U", "postgres", "-d", "icp", "-v", "ON_ERROR_STOP=1",
         "-v", "test_digest=" + digest, "-v", "test_tenant=" + tid],
        cwd=ROOT, check=True, text=True,
        input="UPDATE invitation SET expires_at=now() - interval '1 minute' WHERE token_hash=:'test_digest' AND tenant_id=:'test_tenant'::uuid;\n",
    )
    assert Client().call("GET", f"/invitations/{token}")["status"] == "EXPIRED"
    owner.client.denied("POST", f"/invitations/{token}/accept", statuses=(410,))
    print("PASS  48-hour lifetime, expired preview and rejection")


if __name__ == "__main__":
    main()
