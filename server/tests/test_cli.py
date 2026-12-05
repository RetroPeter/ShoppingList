"""cli/slist: link resolution (`slist join`) against a local stdlib HTTP server,
JPEG metadata stripping, photo commands against the real server, and
trust on first use for self-signed certificates against a local HTTPS server."""

import importlib.machinery
import importlib.util
import io
import json
import shutil
import socket
import ssl
import subprocess
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

from app import codes

SLIST = Path(__file__).resolve().parent.parent / "cli" / "slist"


def load_slist():
    loader = importlib.machinery.SourceFileLoader("slist", str(SLIST))
    spec = importlib.util.spec_from_loader("slist", loader)
    module = importlib.util.module_from_spec(spec)
    loader.exec_module(module)
    return module


slist = load_slist()
CODE = codes.generate()
NORM = codes.normalize(CODE)


@pytest.fixture
def server():
    """Serves /<scenario>/info; records the requested paths."""
    seen = []

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):  # noqa: N802 - stdlib name
            seen.append(self.path)
            scenario = self.path.strip("/").split("/")[0]
            if scenario == "api" and self.path.endswith("/info"):
                body, status, ctype = json.dumps(
                    {"api_url": "https://api.example.org/", "share_url": None}
                ), 200, "application/json"
            elif scenario == "same" and self.path.endswith("/info"):
                body, status, ctype = json.dumps({"api_url": None}), 200, "application/json"
            elif scenario == "evil" and self.path.endswith("/info"):
                body, status, ctype = json.dumps({"api_url": "file:///etc/passwd"}), 200, "application/json"
            elif scenario == "nohost" and self.path.endswith("/info"):
                body, status, ctype = json.dumps({"api_url": "https:///path"}), 200, "application/json"
            elif scenario == "html":
                body, status, ctype = "<html>website</html>", 200, "text/html"
            elif scenario == "broken":
                body, status, ctype = json.dumps({"detail": "boom"}), 500, "application/json"
            else:
                body, status, ctype = json.dumps({"detail": "Not Found"}), 404, "application/json"
            data = body.encode()
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *args):
            pass

    httpd = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=httpd.serve_forever, args=(0.02,), daemon=True)
    thread.start()
    try:
        yield f"http://127.0.0.1:{httpd.server_address[1]}", seen
    finally:
        httpd.shutdown()
        httpd.server_close()


def test_bare_code_uses_configured_url():
    assert slist.resolve_join(CODE.upper().replace("-", " "), "https://mine") == ("https://mine", NORM)


def test_app_scheme_link():
    link = f"shoppinglist://join?api=https%3A%2F%2Fx.example%2Fapi#{CODE}"
    assert slist.resolve_join(link, "https://mine") == ("https://x.example/api", NORM)


def test_bare_code_needs_a_server():
    with pytest.raises(slist.CliError):
        slist.resolve_join(CODE, "")


def test_info_announces_api_url(server):
    base, seen = server
    assert slist.resolve_join(f"{base}/api/#{CODE}", "x") == ("https://api.example.org", NORM)
    assert seen == ["/api/info"]


def test_info_without_api_url_means_base(server):
    base, _ = server
    assert slist.resolve_join(f"{base}/same#{CODE}", "x") == (f"{base}/same", NORM)


def test_query_is_not_part_of_the_base(server):
    base, seen = server
    assert slist.resolve_join(f"{base}/api/?utm=x#{CODE}", "x") == ("https://api.example.org", NORM)
    assert seen == ["/api/info"]


@pytest.mark.parametrize("scenario", ["missing", "html"])
def test_no_usable_info_falls_back_to_base(server, capsys, scenario):
    base, _ = server
    assert slist.resolve_join(f"{base}/{scenario}/#{CODE}", "x") == (f"{base}/{scenario}", NORM)
    assert f"{base}/{scenario}/info" in capsys.readouterr().err


def test_unreachable_falls_back_to_base(capsys):
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]  # closed again: nothing listens there
    base = f"http://127.0.0.1:{port}"
    assert slist.resolve_join(f"{base}/#{CODE}", "x") == (base, NORM)
    assert "cannot reach" in capsys.readouterr().err


def test_server_error_is_reported(server):
    base, _ = server
    with pytest.raises(slist.CliError, match="HTTP 500"):
        slist.resolve_join(f"{base}/broken/#{CODE}", "x")


@pytest.mark.parametrize("target", ["hello", "ftp://x/#abc", "https://x.example/", "https://x/#nocode"])
def test_invalid_targets(target):
    with pytest.raises(slist.CliError):
        slist.resolve_join(target, "x")


@pytest.mark.parametrize("link", [
    "https://x.example/#b0123456789abcdefghjkmnpqrs",
    "shoppinglist://join?api=https%3A%2F%2Fx.example#b0123456789abcdefghjkmnpqrs",
])
def test_bundle_link_is_refused(link):
    with pytest.raises(slist.CliError, match="several lists"):
        slist.resolve_join(link, "https://mine")


@pytest.mark.parametrize("api", [
    "file%3A%2F%2F%2Fetc%2Fpasswd", "ftp%3A%2F%2Fx.example", "https%3A%2F%2F", "%2Frelative", "x.example",
])
def test_app_scheme_link_rejects_non_http_api(api):
    with pytest.raises(slist.CliError, match="API URL"):
        slist.resolve_join(f"shoppinglist://join?api={api}#{CODE}", "https://mine")


@pytest.mark.parametrize("scenario", ["evil", "nohost"])
def test_info_with_bad_api_url_is_ignored(server, capsys, scenario):
    base, _ = server
    assert slist.resolve_join(f"{base}/{scenario}/#{CODE}", "x") == (f"{base}/{scenario}", NORM)
    err = capsys.readouterr().err
    assert "ignoring api_url" in err and f"{base}/{scenario}" in err


# --- JPEG metadata stripping ------------------------------------------------


def seg(marker: int, payload: bytes) -> bytes:
    return bytes([0xFF, marker]) + (len(payload) + 2).to_bytes(2, "big") + payload


def tiff(orientation: int | None, big_endian: bool = True, gps: bool = True) -> bytes:
    """TIFF block: IFD0 with orientation + GPS IFD pointer, GPS IFD with a latitude."""
    bo = "big" if big_endian else "little"

    def u16(v):
        return v.to_bytes(2, bo)

    def u32(v):
        return v.to_bytes(4, bo)

    entries = []
    if orientation is not None:
        entries.append(u16(0x0112) + u16(3) + u32(1) + u16(orientation) + b"\0\0")
    entries.append(u16(0x010F) + u16(2) + u32(4) + b"Cam\0")  # Make
    gps_offset = 8 + 2 + 12 * (len(entries) + (1 if gps else 0)) + 4
    if gps:
        entries.append(u16(0x8825) + u16(4) + u32(1) + u32(gps_offset))
    head = (b"MM\0*" if big_endian else b"II*\0") + u32(8)
    ifd0 = u16(len(entries)) + b"".join(entries) + u32(0)
    gps_ifd = b""
    if gps:
        # GPSLatitudeRef 'N' + a marker string that must never survive
        gps_ifd = u16(1) + u16(0x0001) + u16(2) + u32(2) + b"N\0\0\0" + u32(0) + b"GPS-SECRET-52.5N"
    return head + ifd0 + gps_ifd


APP0 = seg(0xE0, b"JFIF\0\x01\x02\0\0\x01\0\x01\0\0")
DQT = seg(0xDB, b"\0" + bytes(range(64)))
SOF = seg(0xC0, b"\x08\0\x10\0\x10\x01\x01\x11\0")
DHT = seg(0xC4, b"\0" + b"\1" + b"\0" * 15 + b"\0")
SOS = seg(0xDA, b"\x01\x01\0\0\x3f\0")
# entropy-coded data with byte stuffing (FF 00) and a restart marker (FF D0)
SCAN = b"\x12\x34\xff\x00\x56\xff\xd0\x78\x9a\xff\x00"
EOI = b"\xff\xd9"
PIXELS = DQT + SOF + DHT + SOS + SCAN + EOI


def minimal_exif(orientation: int) -> bytes:
    return seg(0xE1, b"Exif\0\0MM\0*\0\0\0\x08\0\x01\x01\x12\0\x03\0\0\0\x01"
               + orientation.to_bytes(2, "big") + b"\0\0\0\0\0\0")


def photo_with_metadata(orientation=6, big_endian=True) -> bytes:
    exif = seg(0xE1, b"Exif\0\0" + tiff(orientation, big_endian))
    xmp = seg(0xE1, b"http://ns.adobe.com/xap/1.0/\0<x:xmpmeta>XMP-SECRET</x:xmpmeta>")
    icc = seg(0xE2, b"ICC_PROFILE\0\x01\x01ICC-SECRET")
    com = seg(0xFE, b"COM-SECRET")
    # trailing data after EOI (e.g. an appended preview with its own EXIF)
    trailer = b"\xff\xd8" + seg(0xE1, b"Exif\0\0TRAILER-SECRET") + EOI
    return b"\xff\xd8" + APP0 + exif + xmp + icc + com + PIXELS + trailer


def assert_no_secrets(data: bytes) -> None:
    for secret in (b"GPS-SECRET", b"XMP-SECRET", b"ICC-SECRET", b"COM-SECRET",
                   b"TRAILER-SECRET", b"Cam\0", b"http://ns.adobe.com"):
        assert secret not in data, secret


@pytest.mark.parametrize("big_endian", [True, False])
def test_strip_keeps_orientation_and_pixels(big_endian):
    out = slist.strip_metadata(photo_with_metadata(6, big_endian))
    assert out == b"\xff\xd8" + APP0 + minimal_exif(6) + PIXELS
    assert_no_secrets(out)
    # pixels (entropy-coded data after SOS) byte-identical
    assert out.split(SOS, 1)[1] == SCAN + EOI


@pytest.mark.parametrize("orientation", [None, 1, 0, 9])
def test_strip_without_rotation_adds_no_exif(orientation):
    out = slist.strip_metadata(photo_with_metadata(orientation))
    assert out == b"\xff\xd8" + APP0 + PIXELS


def test_strip_without_app0_puts_exif_after_soi():
    src = b"\xff\xd8" + seg(0xE1, b"Exif\0\0" + tiff(8, gps=False)) + seg(0xFE, b"x") + PIXELS
    assert slist.strip_metadata(src) == b"\xff\xd8" + minimal_exif(8) + PIXELS


def test_strip_progressive_keeps_every_scan():
    scan2 = b"\xab\xff\x00\xcd"
    sos2 = seg(0xDA, b"\x01\x01\0\x01\x3f\0")
    src = (b"\xff\xd8" + APP0 + DQT + SOF + DHT + SOS + SCAN
           + DHT + seg(0xE1, b"Exif\0\0late GPS-SECRET") + sos2 + scan2 + EOI)
    out = slist.strip_metadata(src)
    assert out == b"\xff\xd8" + APP0 + DQT + SOF + DHT + SOS + SCAN + DHT + sos2 + scan2 + EOI
    assert_no_secrets(out)


def test_strip_tolerates_fill_bytes_between_segments():
    src = b"\xff\xd8" + APP0 + b"\xff\xff" + seg(0xFE, b"COM-SECRET")[1:] + PIXELS
    assert slist.strip_metadata(src) == b"\xff\xd8" + APP0 + PIXELS


def test_strip_keeps_a_file_without_metadata_as_is():
    src = b"\xff\xd8" + APP0 + PIXELS
    assert slist.strip_metadata(src) == src


@pytest.mark.parametrize("broken", [
    b"GIF89a",
    b"\xff\xd8",                                   # nothing after SOI
    b"\xff\xd8" + APP0[:-3],                       # truncated segment
    b"\xff\xd8\x00\x00" + PIXELS,                  # not a marker
    b"\xff\xd8" + APP0 + DQT + SOF + SOS + SCAN,   # no EOI
])
def test_strip_rejects_broken_jpegs(broken):
    with pytest.raises(slist.CliError):
        slist.strip_metadata(broken)


def test_broken_exif_is_just_dropped():
    src = b"\xff\xd8" + seg(0xE1, b"Exif\0\0MM\0*\0\0\xff\xff") + PIXELS
    assert slist.strip_metadata(src) == b"\xff\xd8" + PIXELS


# --- against the real server ------------------------------------------------


@pytest.fixture
def live_server(make_settings):
    """The real app in uvicorn on a free port (limit: 1 remembered photo)."""
    import time

    import uvicorn

    from app.main import create_app

    app = create_app(make_settings({"SHOPPINGLIST_MAX_PERSISTENT_PHOTOS": "1"}))
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    server = uvicorn.Server(uvicorn.Config(app, log_level="warning"))
    thread = threading.Thread(target=server.run, kwargs={"sockets": [sock]}, daemon=True)
    thread.start()
    deadline = time.monotonic() + 10
    while not server.started:
        assert time.monotonic() < deadline, "server did not start"
        time.sleep(0.01)
    try:
        yield f"http://127.0.0.1:{sock.getsockname()[1]}"
    finally:
        server.should_exit = True
        thread.join(10)
        sock.close()


def run_slist(capsys, *argv):
    code = slist.main(list(argv))
    out = capsys.readouterr()
    return code, out.out, out.err


def test_photo_round_trip(live_server, tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("XDG_CONFIG_HOME", str(tmp_path / "cfg"))
    for var in ("SLIST_URL", "SLIST_CODE", "SLIST_AUTHOR"):
        monkeypatch.delenv(var, raising=False)
    assert run_slist(capsys, "--url", live_server, "new", "Test")[0] == 0
    src = tmp_path / "in.jpg"
    src.write_bytes(photo_with_metadata(6))

    # --keep needs a caption, checked before anything is sent
    code, _, err = run_slist(capsys, "photo", str(src), "--keep")
    assert code == 1 and "caption" in err

    code, out, _ = run_slist(capsys, "photo", str(src), "Lasagne", "--keep")
    assert code == 0 and "Lasagne" in out and "remembered" in out
    code, out, err = run_slist(capsys, "photo", str(src), "Pizza", "--keep")
    assert code == 0 and "limit" in (out + err)
    code, out, _ = run_slist(capsys, "photo", str(src))
    assert code == 0

    code, out, _ = run_slist(capsys, "ls")
    assert "[photo] Lasagne" in out and "[photo] Pizza" in out

    dest = tmp_path / "out.jpg"
    assert run_slist(capsys, "img", "lasagne", "-o", str(dest))[0] == 0
    data = dest.read_bytes()
    assert data == b"\xff\xd8" + APP0 + minimal_exif(6) + PIXELS
    assert_no_secrets(data)

    code, out, _ = run_slist(capsys, "photos")
    assert code == 0
    lines = [line for line in out.splitlines() if "Lasagne" in line]
    assert len(lines) == 1 and "1 item" in lines[0]
    assert "Pizza" not in out
    code, out, _ = run_slist(capsys, "--json", "photos")
    photos = json.loads(out)
    assert [p["label"] for p in photos] == ["🍝 Lasagne"]


def test_photo_rejects_non_jpeg(tmp_path, capsys):
    src = tmp_path / "x.png"
    src.write_bytes(b"\x89PNG\r\n")
    code, _, err = run_slist(capsys, "--url", "http://127.0.0.1:9", "--code", CODE, "photo", str(src))
    assert code == 1 and "JPEG" in err


def test_item_label_marks_photos():
    photo = {"id": 1, "name": "a" * 32 + ".jpg", "thumb": False}
    assert slist.item_label({"text": "Brot", "emoji": "🍞", "photo": photo}) == "🍞 [photo] Brot"
    assert slist.item_label({"text": "", "emoji": None, "photo": photo}) == "[photo]"
    assert slist.item_label({"text": "Brot", "emoji": None, "photo": None}) == "Brot"


def test_strip_keeps_fill_bytes_before_a_restart_marker_in_a_scan():
    scan = b"\x12\xff\xff\xd0\x34\xff\x00"
    src = b"\xff\xd8" + APP0 + DQT + SOF + DHT + SOS + scan + EOI
    assert slist.strip_metadata(src) == src


@pytest.mark.parametrize("marker", [b"\xff\x00", b"\xff\xd8"])
def test_strip_rejects_bad_markers_between_segments(marker):
    with pytest.raises(slist.CliError):
        # well-formed length, so only the marker byte itself is wrong
        slist.strip_metadata(b"\xff\xd8" + APP0 + marker + b"\x00\x04ab" + PIXELS)


# --- self-signed certificates (trust on first use) -------------------------


@pytest.fixture(scope="module")
def self_signed(tmp_path_factory):
    """(cert file, key file, SHA-256 fingerprint) of a fresh self-signed cert."""
    if not shutil.which("openssl"):
        pytest.skip("openssl not installed")
    d = tmp_path_factory.mktemp("cert")
    cert, key = d / "cert.pem", d / "key.pem"
    subprocess.run(
        ["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
         "-nodes", "-keyout", str(key), "-out", str(cert), "-days", "1", "-subj", "/CN=slist-test"],
        check=True, capture_output=True,
    )
    der = ssl.PEM_cert_to_DER_cert(cert.read_text())
    return cert, key, slist.cert_fingerprint(der)


@pytest.fixture
def https_server(self_signed, tmp_path, monkeypatch):
    """Serves /info over HTTPS with the self-signed cert; yields
    (base URL, host:port, fingerprint). Fresh config dir, no pins."""
    cert, key, fingerprint = self_signed
    monkeypatch.setenv("XDG_CONFIG_HOME", str(tmp_path / "cfg"))
    monkeypatch.setattr(slist, "PINNED_OK", {})

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):  # noqa: N802 - stdlib name
            data = json.dumps({"api_url": None}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *args):
            pass

    class Server(ThreadingHTTPServer):
        def handle_error(self, request, client_address):
            pass  # slist drops the connection after fetching the certificate

    httpd = Server(("127.0.0.1", 0), Handler)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(cert, key)
    httpd.socket = ctx.wrap_socket(httpd.socket, server_side=True)
    thread = threading.Thread(target=httpd.serve_forever, args=(0.02,), daemon=True)
    thread.start()
    port = httpd.server_address[1]
    try:
        yield f"https://127.0.0.1:{port}", f"127.0.0.1:{port}", fingerprint
    finally:
        httpd.shutdown()
        httpd.server_close()


class FakeTTY(io.StringIO):
    def isatty(self):
        return True


def answer_prompt(monkeypatch, answer: str) -> FakeTTY:
    """stdin/stderr as terminals; input() reads the answer from stdin."""
    stderr = FakeTTY()
    monkeypatch.setattr(sys, "stdin", FakeTTY(answer + "\n"))
    monkeypatch.setattr(sys, "stderr", stderr)
    return stderr


OTHER = ":".join(["AB"] * 32)


def test_unknown_cert_without_terminal_is_an_error(https_server):
    base, key, fingerprint = https_server
    with pytest.raises(slist.CliError) as e:
        slist.Client(base).request("GET", "/info")
    assert fingerprint in str(e.value) and f"--trust-cert {key}={fingerprint}" in str(e.value)
    assert slist.load_config() == {}


def test_trusting_at_the_prompt_saves_the_pin(https_server, monkeypatch):
    base, key, fingerprint = https_server
    slist.save_config({"author": "Jan"})
    stderr = answer_prompt(monkeypatch, "y")
    assert slist.Client(base).request("GET", "/info") == {"api_url": None}
    assert "does not trust" in stderr.getvalue() and fingerprint in stderr.getvalue()
    assert slist.load_config() == {"author": "Jan", "certs": {key: fingerprint}}


def test_declined_prompt_saves_nothing(https_server, monkeypatch):
    base, _, _ = https_server
    answer_prompt(monkeypatch, "")
    with pytest.raises(slist.CliError):
        slist.fetch_info(base)
    assert slist.load_config() == {}


def test_matching_pin_needs_no_prompt(https_server, monkeypatch):
    base, key, fingerprint = https_server
    slist.save_config({"certs": {key: fingerprint}})
    assert slist.fetch_info(base) == {"api_url": None}

    # Checked once per process: later requests connect pinned right away.
    def no_fetch(*args, **kwargs):
        raise AssertionError("certificate fetched again")

    monkeypatch.setattr(ssl, "get_server_certificate", no_fetch)
    assert slist.Client(base).request("GET", "/info") == {"api_url": None}


def test_pinned_connection_rejects_another_cert(https_server):
    base, key, _ = https_server
    slist.PINNED_OK[key] = OTHER
    with pytest.raises(slist.CliError) as e:
        slist.Client(base).request("GET", "/info")
    assert "not the trusted one" in str(e.value)
    assert key not in slist.PINNED_OK


def test_changed_cert_without_terminal_is_an_error(https_server):
    base, key, fingerprint = https_server
    slist.save_config({"certs": {key: OTHER}})
    with pytest.raises(slist.CliError) as e:
        slist.Client(base).request("GET", "/info")
    assert "CHANGED" in str(e.value) and OTHER in str(e.value) and fingerprint in str(e.value)
    assert slist.load_config()["certs"] == {key: OTHER}


def test_changed_cert_warns_and_replaces_the_pin(https_server, monkeypatch):
    base, key, fingerprint = https_server
    slist.save_config({"certs": {key: OTHER}})
    stderr = answer_prompt(monkeypatch, "yes")
    assert slist.Client(base).request("GET", "/info") == {"api_url": None}
    assert "WARNING" in stderr.getvalue() and OTHER in stderr.getvalue()
    assert slist.load_config()["certs"] == {key: fingerprint}


def test_config_trust_and_untrust_cert(https_server, capsys):
    base, key, fingerprint = https_server
    plain = fingerprint.replace(":", "").lower()
    assert run_slist(capsys, "config", "--trust-cert", f"{key}={plain}")[0] == 0
    code, out, _ = run_slist(capsys, "config")
    assert code == 0 and json.loads(out[out.index("{"):])["certs"] == {key: fingerprint}
    assert slist.Client(base).request("GET", "/info") == {"api_url": None}

    assert run_slist(capsys, "config", "--untrust-cert", key)[0] == 0
    assert slist.load_config() == {}
    code, _, err = run_slist(capsys, "config", "--untrust-cert", key)
    assert code == 1 and "no trusted certificate" in err


@pytest.mark.parametrize("value", ["127.0.0.1=" + OTHER, "127.0.0.1:443=AB:CD", "127.0.0.1:443"])
def test_config_rejects_bad_trust_cert(value, tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("XDG_CONFIG_HOME", str(tmp_path))
    code, _, err = run_slist(capsys, "config", "--trust-cert", value)
    assert code == 1 and "HOST:PORT=FINGERPRINT" in err
    assert slist.load_config() == {}
