import pathlib
import socketserver
import sys

destination = pathlib.Path(sys.argv[1])


class Handler(socketserver.StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(10)
        self.wfile.write(b"220 radar-fixture ESMTP\r\n")
        while command := self.rfile.readline(8192):
            verb = command.split(maxsplit=1)[0].upper()
            if verb in (b"EHLO", b"HELO", b"MAIL", b"RCPT", b"RSET", b"NOOP"):
                self.wfile.write(b"250 OK\r\n")
            elif verb == b"DATA":
                self.wfile.write(b"354 End with <CRLF>.<CRLF>\r\n")
                data = bytearray()
                while line := self.rfile.readline(8192):
                    if line == b".\r\n":
                        with destination.open("ab") as captured:
                            captured.write(data)
                            captured.write(b"\n")
                        self.wfile.write(b"250 Accepted\r\n")
                        break
                    data.extend(line)
                    if len(data) > 128 * 1024:
                        self.wfile.write(b"552 Message too large\r\n")
                        return
            elif verb == b"QUIT":
                self.wfile.write(b"221 Closing connection\r\n")
                return
            else:
                self.wfile.write(b"502 Unsupported command\r\n")


with socketserver.TCPServer(("0.0.0.0", 11436), Handler) as server:
    server.serve_forever()
