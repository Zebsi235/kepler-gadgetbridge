import base64
import os
from pathlib import Path
import socket
import sqlite3
import ssl
import struct
import tempfile
import threading
import time
import unittest
import uuid
from unittest.mock import patch

from cryptography import x509
from cryptography.hazmat.primitives import serialization as ser
import interpret
import relay


def request():
    return dict(id=str(uuid.uuid4()), expires=int(time.time()*1000)+9500, language="en",
                words="Please go to the following song", allowed=["NEXT", "BATTERY"], route="Codex")


def exchange(sock, obj):
    data = relay.json.dumps(obj).encode()
    sock.sendall(struct.pack("!I",len(data))+data)
    with sock.makefile("rb") as reader:
        n, = struct.unpack("!I",reader.read(4))
        return relay.decode(reader.read(n))


def client_context(reply):
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.load_verify_locations(cafile=str(relay.SERVER))
    if reply:
        with tempfile.TemporaryDirectory() as work:
            key = ser.load_der_private_key(base64.b64decode(reply["key"]),None)
            cert = x509.load_der_x509_certificate(base64.b64decode(reply["cert"]))
            pem = Path(work)/"client.pem"
            pem.write_bytes(key.private_bytes(ser.Encoding.PEM,ser.PrivateFormat.PKCS8,ser.NoEncryption())
                            + cert.public_bytes(ser.Encoding.PEM))
            ctx.load_cert_chain(pem)
    return ctx


class Tests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        base = Path(tmp.name)
        fields = {k:base/getattr(relay,k).name for k in ("SERVER","KEY","CLIENT","CODE")}
        swap = patch.multiple(relay,BASE=base,**fields)
        swap.start()
        self.addCleanup(swap.stop)
        relay.initialize()

    def test_limits(self):
        now = int(time.time()*1000)
        obj = request()
        for change in ({"expires":now},{"extra":1},{"allowed":["SMS"]},{"route":"OpenAI API"},{"words":"a"*241}):
            with self.assertRaises(ValueError):
                interpret.validate(obj | change,["Codex"],now)
        relay.reserve(obj,now,2)
        with self.assertRaises(sqlite3.IntegrityError):
            relay.reserve(obj,now,2)
        with self.assertRaises(ValueError):
            relay.reserve(request(),now,1)
        self.assertFalse(relay.private("0.0.0.0"))
        self.assertFalse(relay.private("8.8.8.8"))

    def test_no_fallback(self):
        with patch.object(interpret,"cli",side_effect=TimeoutError), patch.object(interpret,"api") as api:
            with self.assertRaises(TimeoutError):
                interpret.interpret(request(),{"Codex":True,"OpenAI API":"fake"})
            api.assert_not_called()
        for obj in (dict(action="SMS",answer=""),dict(action="NEXT",answer="sent"),
                    dict(action="NEXT",answer="",other=1)):
            with self.assertRaises(ValueError):
                interpret.checked(request(),obj)
        with self.assertRaises(ValueError):
            interpret.decode('{"action":"NEXT","action":"RING"}')

    def connect(self,ctx,obj):
        server,client = socket.socketpair()
        def worker():
            with server:
                try:
                    relay.connection(server,{"Codex":True},10)
                except (ValueError,ssl.SSLError):
                    pass
        thread = threading.Thread(target=worker)
        thread.start()
        try:
            with client,ctx.wrap_socket(client) as sock:
                return exchange(sock,obj)
        finally:
            thread.join(3)

    def test_mutual_tls(self):
        secret = relay.pairing_line("192.168.1.1").split()[-1]
        with self.assertRaises(ValueError):
            relay.enroll("bad",{})
        reply = self.connect(client_context(None),{"pair":secret})
        self.assertEqual(["Codex"],reply["routes"])
        with self.assertRaises(ValueError):
            relay.enroll(secret,{})
        with self.assertRaises((OSError,struct.error)):
            self.connect(client_context(None),request())
        ctx = client_context(reply)
        with patch.object(interpret,"cli",return_value={"action":"NEXT","answer":""}):
            self.assertEqual("NEXT",self.connect(ctx,request())["action"])
        relay.CLIENT.unlink()
        with self.assertRaises((OSError,struct.error)):
            self.connect(ctx,request())


if __name__ == "__main__":
    unittest.main()
