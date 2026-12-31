import json
from http.server import BaseHTTPRequestHandler, HTTPServer


class ModelHandler(BaseHTTPRequestHandler):
    def request_body(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            chunks = []
            remaining = 256 * 1024
            while True:
                size = int(self.rfile.readline(100).split(b";", 1)[0].strip(), 16)
                if size == 0:
                    return b"".join(chunks)
                if size > remaining:
                    raise ValueError("Fixture request exceeds the size limit")
                chunks.append(self.rfile.read(size))
                remaining -= size
                if self.rfile.read(2) != b"\r\n":
                    raise ValueError("Invalid chunk delimiter")
        size = int(self.headers.get("Content-Length", "0"))
        if not 0 < size <= 256 * 1024:
            raise ValueError("Invalid fixture request length")
        return self.rfile.read(size)

    def do_POST(self):
        try:
            body = json.loads(self.request_body())
        except ValueError:
            self.send_error(400)
            return
        if self.path != "/api/chat" or body.get("model") != "radar-test" or body.get("stream") is not False:
            self.send_error(400)
            return
        draft = {"summary": "Desarrollador Java de prueba", "skills": ["Java", "Spring Boot"]}
        try:
            context = json.loads(body["messages"][-1]["content"])
        except (ValueError, KeyError, IndexError, TypeError):
            context = {}
        if not isinstance(context, dict):
            context = {}
        if context.get("modificarCv"):
            if "candidato@example.invalid" in context.get("cv", ""):
                self.send_error(400)
                return
            draft = {"cv": "Perfil profesional revisado con Java y Spring Boot."}
        response = json.dumps({"message": {"content": json.dumps(draft)}}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(response)))
        self.end_headers()
        self.wfile.write(response)


HTTPServer(("0.0.0.0", 11435), ModelHandler).serve_forever()
