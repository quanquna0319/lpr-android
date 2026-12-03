#!/usr/bin/env python3
"""Small deterministic Vz camera mock for Android emulator/manual verification."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
import json
import sys

STATE = {
    "netip": "192.0.2.20", "netmask": "255.255.255.0", "gateway": "192.0.2.1",
    "dnsip": "8.8.8.8", "httpport": "8080",
    "softwareversion": "1.2.3.4",
    "encode_param": {
        "stream_id": 0, "resolution": 1, "frame_rate": 25, "encode_type": 1,
        "rate_type": 0, "data_rate": 2048, "video_quality": 2, "width": 1280, "height": 720,
    },
    "osd_param": {
        "realtime_show": 1, "distance": 10, "plate_pos": 1,
        "date": {"enable": 1, "date_format": "YYYY/MM/DD", "pos_x": 10, "pos_y": 10},
        "text": {"enable": 1, "timeout": 3, "overlaytext": "DEMO", "pos_x": 10, "pos_y": 90},
    },
    "manu_enable": 0, "manu_mode": 0, "manu_results": [],
}

class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        print(f"{self.address_string()} {fmt % args}", flush=True)

    def _send(self, body, status=200, content_type="text/plain; charset=utf-8"):
        data = body.encode("utf-8") if isinstance(body, str) else body
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _json(self, obj, status=200):
        self._send(json.dumps(obj, ensure_ascii=False), status, "application/json; charset=utf-8")

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/":
            return self._send("<!doctype html><meta charset='utf-8'><title>LPR mock</title><h1>LPR mock device</h1><p>Web fallback test page.</p>", content_type="text/html; charset=utf-8")
        if parsed.path == "/main.htm":
            return self._send("<!doctype html><meta charset='utf-8'><title>Mock config</title><h1>Device web configuration</h1>", content_type="text/html; charset=utf-8")
        if parsed.path == "/vb.htm":
            q = parse_qs(parsed.query, keep_blank_values=True)
            if "getnetip" in q:
                return self._send("&".join(f"{k}={STATE[k]}" for k in ("netip", "netmask", "gateway", "dnsip", "httpport")))
            network_keys = ("netip", "netmask", "gateway", "dnsip", "httpport")
            for key in network_keys:
                if key in q:
                    STATE[key] = q[key][0]
            if any(key in q for key in network_keys):
                return self._send("&".join(f"{k}={STATE[k]}" for k in network_keys))
            if "paratest" in q:
                return self._send("softwareversion=" + STATE["softwareversion"])
            if "ipcamrestartcmd" in q:
                return self._send("ret=0")
            return self._send("unknown query", 404)
        return self._send("not found", 404)

    def do_POST(self):
        parsed = urlparse(self.path)
        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length).decode("utf-8")
        if parsed.path == "/login.php":
            self.send_response(200)
            self.send_header("Set-Cookie", "sessionID=demo-session; Path=/")
            self._json({"success": True})
            return
        if parsed.path != "/avsjson.php":
            return self._send("not found", 404)
        try:
            req = json.loads(raw)
        except json.JSONDecodeError:
            return self._json({"success": False, "message": "invalid json"}, 400)
        typ = req.get("type")
        body = req.get("body") or {}
        if typ == "AVS_GET_ENCODE_PARAM":
            return self._json({"success": True, "body": {"encode_param": json.dumps(STATE["encode_param"])}})
        if typ == "AVS_SET_ENCODE_PARAM":
            inner = body.get("encode_param")
            if isinstance(inner, str):
                inner = json.loads(inner)
            STATE["encode_param"] = inner
            return self._json({"success": True, "body": {"encode_param": json.dumps(STATE["encode_param"])}})
        if typ == "AVS_GET_OSD_PARAM":
            return self._json({"success": True, "body": {"osd_param": STATE["osd_param"]}})
        if typ == "AVS_SET_OSD_PARAM":
            STATE["osd_param"] = body.get("osd_param", STATE["osd_param"])
            return self._json({"success": True, "body": {"osd_param": STATE["osd_param"]}})
        if typ == "AVS_GET_MANU_RESULT_PARAM":
            return self._json({"success": True, "body": {"manu_enable": STATE["manu_enable"], "manu_mode": STATE["manu_mode"], "manu_results": STATE["manu_results"]}})
        if typ == "AVS_SET_MANU_RESULT_PARAM":
            for key in ("manu_enable", "manu_mode", "manu_results"):
                if key in body:
                    STATE[key] = body[key]
            return self._json({"success": True, "body": {k: STATE[k] for k in ("manu_enable", "manu_mode", "manu_results")}})
        return self._json({"success": False, "message": "unsupported type"}, 400)

if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8080
    STATE["httpport"] = str(port)
    print(f"Mock LPR device listening on 0.0.0.0:{port}; emulator host alias is 10.0.2.2", flush=True)
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
