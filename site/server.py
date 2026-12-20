#!/usr/bin/env python3
import http.server
import mimetypes
import os
import sys

PORT = int(os.environ.get("PORT", "8765"))
ROOT = os.path.dirname(os.path.abspath(__file__))

mimetypes.add_type("application/vnd.android.package-archive", ".apk")

class FluentFlowHandler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=ROOT, **kwargs)

    def end_headers(self):
        if self.path.lower().endswith(".apk"):
            filename = os.path.basename(self.path.split("?", 1)[0])
            self.send_header("Content-Disposition", f'attachment; filename="{filename}"')
            self.send_header("Cache-Control", "public, max-age=300")
        else:
            self.send_header("Cache-Control", "no-cache")
        super().end_headers()

    def log_message(self, fmt, *args):
        sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

if __name__ == "__main__":
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), FluentFlowHandler).serve_forever()
