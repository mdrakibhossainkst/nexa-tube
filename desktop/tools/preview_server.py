#!/usr/bin/env python3
"""Browser preview of the desktop UI (screenshots only): serves dist/ and implements the
dev endpoints /__nexa_proxy (HTTP via Python, like the Rust http_request command) and
/__nexa_stream/s (simple relay). Usage: python3 preview_server.py [port]"""
import http.server, json, os, sys, urllib.request, urllib.parse
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dist")
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 1430

class H(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k): super().__init__(*a, directory=ROOT, **k)
    def log_message(self, *a): pass
    def do_POST(self):
        if self.path != "/__nexa_proxy": return self.send_error(404)
        req = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        data = req.get("body"); data = data.encode() if isinstance(data, str) else None
        r = urllib.request.Request(req["url"], data=data, method=req.get("method", "GET"), headers=req.get("headers") or {})
        try:
            with urllib.request.urlopen(r, timeout=30) as resp:
                out = {"status": resp.status, "body": resp.read().decode("utf-8", "replace"), "headers": {k.lower(): v for k, v in resp.headers.items()}}
        except urllib.error.HTTPError as e:
            out = {"status": e.code, "body": e.read().decode("utf-8", "replace"), "headers": {}}
        except Exception as e:
            out = {"status": 0, "body": str(e), "headers": {}}
        if out["status"] != 200: sys.stderr.write(f"proxy {out['status']} {req['url'][:120]} {str(out['body'])[:160]} hdr={list((req.get('headers') or {}).keys())}\n")
        b = json.dumps(out).encode()
        self.send_response(200); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        if self.path.startswith("/__nexa_stream/s"):
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            h = {"User-Agent": q.get("ua", [""])[0]}
            if self.headers.get("Range"): h["Range"] = self.headers["Range"]
            try:
                with urllib.request.urlopen(urllib.request.Request(q["u"][0], headers=h), timeout=30) as resp:
                    self.send_response(resp.status)
                    for k in ("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"):
                        if resp.headers.get(k): self.send_header(k, resp.headers[k])
                    self.end_headers(); self.wfile.write(resp.read())
            except Exception: self.send_error(502)
            return
        if "." not in os.path.basename(self.path.split("?")[0]): self.path = "/index.html"
        return super().do_GET()

http.server.ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
