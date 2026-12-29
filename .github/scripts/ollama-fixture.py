import json
from http.server import BaseHTTPRequestHandler, HTTPServer


class ModelHandler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path != "/api/chat" or body.get("model") != "radar-test" or body.get("stream") is not False:
            self.send_error(400)
            return
        draft = {"summary": "Desarrollador Java de prueba", "skills": ["Java", "Spring Boot"]}
        response = json.dumps({"message": {"content": json.dumps(draft)}}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(response)))
        self.end_headers()
        self.wfile.write(response)


HTTPServer(("0.0.0.0", 11435), ModelHandler).serve_forever()
