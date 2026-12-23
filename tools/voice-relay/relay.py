#!/usr/bin/env python3
"""Personal, single-phone Voice interpreter. No HTTP, public listener or command endpoint."""
import argparse
import base64
from datetime import datetime, timedelta, timezone
import ipaddress
import json
import os
from pathlib import Path
import secrets
import socket
import sqlite3
import ssl
import struct
import time

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import ExtendedKeyUsageOID, NameOID

from interpret import checked, decode, interpret, require, validate

BASE = Path(os.environ.get("VOICE_STATE", Path.home() / ".local/state/kepler-voice"))
SERVER, KEY, CLIENT, CODE = [BASE / n for n in ("server.pem", "key.pem", "phone.pem", "pair")]
NETWORKS = [ipaddress.ip_network(n) for n in ("192.168.0.0/16", "10.0.0.0/8", "172.16.0.0/12")]


def private(address):
    return any(ipaddress.ip_address(address) in network for network in NETWORKS)


def identity(client):
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Voice phone" if client else "Voice relay")])
    now = datetime.now(timezone.utc)
    purpose = ExtendedKeyUsageOID.CLIENT_AUTH if client else ExtendedKeyUsageOID.SERVER_AUTH
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - timedelta(minutes=5))
            .not_valid_after(now + timedelta(days=90 if client else 365))
            .add_extension(x509.BasicConstraints(ca=False, path_length=None), critical=True)
            .add_extension(x509.ExtendedKeyUsage([purpose]), critical=False)
            .sign(key, hashes.SHA256()))
    return key, cert


def initialize():
    os.umask(0o077)
    BASE.mkdir(mode=0o700, parents=True, exist_ok=True)
    if not SERVER.exists():
        key, cert = identity(False)
        KEY.write_bytes(key.private_bytes(ser.Encoding.PEM, ser.PrivateFormat.PKCS8, ser.NoEncryption()))
        SERVER.write_bytes(cert.public_bytes(ser.Encoding.PEM))


def pairing_line(address):
    require(not CLIENT.exists())
    secret = secrets.token_urlsafe(24)
    tmp = BASE / "new-pair"
    tmp.write_text(secret)
    tmp.replace(CODE)
    cert = x509.load_pem_x509_certificate(SERVER.read_bytes())
    pin = base64.urlsafe_b64encode(cert.fingerprint(hashes.SHA256())).decode().rstrip("=")
    return f"{address} {pin} {secret}"


def enroll(token, routes):
    require(not CLIENT.exists() and CODE.exists() and 0 <= time.time() - CODE.stat().st_mtime < 300)
    require(secrets.compare_digest(CODE.read_text(), token))
    CODE.unlink()
    key, cert = identity(True)
    CLIENT.write_bytes(cert.public_bytes(ser.Encoding.PEM))
    der = key.private_bytes(ser.Encoding.DER, ser.PrivateFormat.PKCS8, ser.NoEncryption())
    return {"cert": base64.b64encode(cert.public_bytes(ser.Encoding.DER)).decode(),
            "key": base64.b64encode(der).decode(), "routes": list(routes)}


def reserve(request, now, cap):
    # A committed ID is consumed even if the network or interpreter fails.
    with sqlite3.connect(BASE / "quota.db") as db:
        db.execute("CREATE TABLE IF NOT EXISTS used (id TEXT PRIMARY KEY, ts INTEGER)")
        db.execute("DELETE FROM used WHERE ts < ?", (now - 86400000,))
        require(db.execute("SELECT COUNT(*) FROM used").fetchone()[0] < cap)
        db.execute("INSERT INTO used VALUES (?,?)", (request["id"], now))


def connection(raw, routes, cap):
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(SERVER, KEY)
    paired = CLIENT.exists()
    if paired:
        tls.load_verify_locations(cafile=str(CLIENT))
        tls.verify_mode = ssl.CERT_REQUIRED
    else:
        require(CODE.exists())
    raw.settimeout(2)
    with tls.wrap_socket(raw, server_side=True) as conn, conn.makefile("rb") as reader:
        size, = struct.unpack("!I", reader.read(4))
        require(0 < size <= 4096)
        payload = reader.read(size)
        require(len(payload) == size)
        request = decode(payload.decode("utf8"))
        if paired:
            cert = x509.load_pem_x509_certificate(CLIENT.read_bytes()).public_bytes(ser.Encoding.DER)
            require(secrets.compare_digest(conn.getpeercert(binary_form=True), cert))
            now = int(time.time() * 1000)
            validate(request, routes, now)
            reserve(request, now, cap)
            response = interpret(request, routes)
            require(CLIENT.exists() and CLIENT.read_bytes() == ssl.DER_cert_to_PEM_cert(cert).encode())
        else:
            require(set(request) == {"pair"})
            response = enroll(request["pair"], routes)
        data = json.dumps(response).encode()
        conn.sendall(struct.pack("!I", len(data)) + data)


def serve(address, routes, cap):
    with socket.socket() as sock:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind((address, 8471))
        sock.listen(1)
        while True:
            raw, peer = sock.accept()
            with raw:
                try:
                    if private(peer[0]):
                        connection(raw, routes, cap)
                except Exception:
                    # Fail closed. Never log transcripts, keys, or upstream error bodies.
                    pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["serve", "pair", "revoke"])
    parser.add_argument("--address", required=True)
    args = parser.parse_args()
    require(private(args.address))
    initialize()
    if args.command == "revoke":
        CLIENT.unlink(missing_ok=True)
        CODE.unlink(missing_ok=True)
    elif args.command == "pair":
        print(pairing_line(args.address))
    else:
        routes = {}
        for route, variable in (("Claude Code", "VOICE_CLAUDE_PLAN"), ("Codex", "VOICE_CODEX_PLAN"),
                                ("Claude API", "VOICE_CLAUDE_KEY"), ("OpenAI API", "VOICE_OPENAI_KEY")):
            value = os.getenv(variable)
            if value and (route.endswith(" API") or value == "yes"):
                routes[route] = value
        cap = int(os.getenv("VOICE_DAILY_LIMIT", "30"))
        require(0 < cap <= 1000)
        serve(args.address, routes, cap)


if __name__ == "__main__":
    main()
