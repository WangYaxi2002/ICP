"""Prepare a private first-run Docker Compose environment using only the Python standard library."""
import argparse
import os
from pathlib import Path
import secrets

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--https", action="store_true", help="Set Secure on the session cookie")
args = parser.parse_args()
path = Path(__file__).resolve().parent.parent / ".env"
values = {name: secrets.token_urlsafe(32) for name in (
    "POSTGRES_PASSWORD", "ICP_APP_PASSWORD", "ICP_MIGRATOR_PASSWORD",
    "REDIS_PASSWORD", "ICP_ADMIN_PASSWORD",
)}
values.update(ICP_ADMIN_USERNAME="admin", ICP_HTTP_PORT="3000",
              ICP_COOKIE_SECURE=str(args.https).lower())
try:
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
except FileExistsError:
    parser.exit(1, f"{path} already exists. Existing settings have been preserved.\n")
with os.fdopen(descriptor, "w") as env_file:
    env_file.writelines(f"{key}={value}\n" for key, value in values.items())
print("Created .env with mode 0600. The initial login uses ICP_ADMIN_USERNAME and ICP_ADMIN_PASSWORD.")
