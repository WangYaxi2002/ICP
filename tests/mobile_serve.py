"""Serve one compiled mobile app on loopback with a same-origin ICP proxy for UI tests."""

import argparse
import http.client
import os
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1] / "mobile" / "dist"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("application", choices=["ledger", "weight"])
    parser.add_argument("--port", type=int)
    args = parser.parse_args()
    remote = urlsplit(os.environ.get("ICP_TEST_URL", "http://127.0.0.1:3191"))
    if remote.scheme != "http" or remote.hostname not in ("localhost", "127.0.0.1"):
        raise SystemExit("Use a loopback HTTP acceptance server")
    dist = ROOT / args.application

    class Handler(SimpleHTTPRequestHandler):
        def __init__(self, *items, **kwargs):
            super().__init__(*items, directory=str(dist), **kwargs)

        def log_message(self, *_):
            pass

        def proxy(self):
            if not self.path.startswith("/api/v1/"):
                self.send_error(404)
                return
            data = self.rfile.read(int(self.headers.get("Content-Length", 0)))
            headers = {
                k: v
                for k, v in self.headers.items()
                if k.lower()
                in (
                    "cookie",
                    "accept",
                    "content-type",
                    "x-csrf-token",
                    "idempotency-key",
                )
            }
            conn = http.client.HTTPConnection(remote.hostname, remote.port, timeout=30)
            try:
                conn.request(
                    self.command,
                    self.path,
                    body=data if data else None,
                    headers=headers,
                )
                response = conn.getresponse()
                self.send_response(response.status)
                for key, value in response.getheaders():
                    if key.lower() in (
                        "content-type",
                        "content-disposition",
                        "set-cookie",
                        "cache-control",
                    ):
                        self.send_header(key, value)
                self.end_headers()
                self.wfile.write(response.read())
            finally:
                conn.close()

        do_POST = do_PUT = do_DELETE = proxy

        def do_GET(self):
            if self.path.startswith("/api/"):
                self.proxy()
            else:
                super().do_GET()

    port = args.port or (5181 if args.application == "ledger" else 5182)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
