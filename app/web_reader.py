"""Safe public-webpage reader for Jarvis.

Primary path: the non-stealth Obscura headless browser, invoked with a fixed
``fetch --dump text`` command.  No user/model supplied JavaScript, login,
form submission, download execution, identity, proxy, or private-network
flag is ever passed.

Fallback path: a bounded ``requests`` GET with manual redirect validation
and a small stdlib HTML text extractor.

Both paths accept only public HTTP/HTTPS URLs on the standard port.  DNS
answers are checked before connecting; Obscura also performs its own
DNS-time SSRF check for the page and its subresources.  Page text returned
from here is untrusted data and must be wrapped before any model use.
"""
from __future__ import annotations

import ipaddress
import os
import re
import shutil
import socket
import subprocess
import threading
import time
from html.parser import HTMLParser
from urllib.parse import urljoin, urlparse, urlunparse

import requests

OBSCURA_VERSION = "0.2.9"
MAX_URL_CHARS = 2000
MAX_RESPONSE_BYTES = 1024 * 1024
MAX_TEXT_CHARS = 3500
OBSCURA_TIMEOUT_SECONDS = 18
REQUEST_TIMEOUT_SECONDS = 12
MAX_REDIRECTS = 5
USER_AGENT = (
    "Jarvis/2.1 (+https://github.com/kasthurireddy2/Jarvis-ai) "
    f"Obscura/{OBSCURA_VERSION}"
)
_BLOCKED_HOST_SUFFIXES = (".localhost", ".local", ".internal", ".home", ".lan")
_BLOCKED_HOSTS = {
    "localhost",
    "metadata.google.internal",
    "metadata",
    "instance-data",
}


class WebReaderError(ValueError):
    """A safe, user-facing webpage-read failure."""


def _is_public_ip(value: str) -> bool:
    try:
        ip = ipaddress.ip_address(value.split("%", 1)[0])
    except ValueError:
        return False
    # is_global is the important check: it excludes loopback, RFC1918,
    # link-local (including 169.254.169.254), multicast, reserved,
    # unspecified, documentation and shared/CGNAT ranges.
    return bool(ip.is_global)


def _resolve_public_ips(hostname: str) -> list[str]:
    try:
        infos = socket.getaddrinfo(hostname, None, type=socket.SOCK_STREAM)
    except (socket.gaierror, UnicodeError) as exc:
        raise WebReaderError("I could not resolve that website name.") from exc
    ips = []
    for info in infos:
        ip = str(info[4][0])
        if ip not in ips:
            ips.append(ip)
    if not ips or not all(_is_public_ip(ip) for ip in ips):
        raise WebReaderError(
            "I can only read public websites, not local or private network addresses."
        )
    return ips


def validate_public_url(raw_url: str, *, resolve_dns: bool = True) -> str:
    """Return a normalized public URL or raise WebReaderError.

    ``resolve_dns=False`` exists for deterministic unit tests of the syntax
    and literal-IP rules; production calls always resolve and check DNS.
    """
    url = (raw_url or "").strip().strip("<>\"'")
    if not url or len(url) > MAX_URL_CHARS or any(ord(c) < 32 for c in url):
        raise WebReaderError("Give me one complete public webpage URL.")
    if " " in url:
        raise WebReaderError("Give me one complete public webpage URL without spaces.")
    try:
        parsed = urlparse(url)
        port = parsed.port
    except ValueError as exc:
        raise WebReaderError("That URL does not look valid.") from exc

    scheme = parsed.scheme.lower()
    if scheme not in {"http", "https"}:
        raise WebReaderError("I can only read public http or https webpages.")
    if parsed.username or parsed.password:
        raise WebReaderError("URLs with a username or password are not allowed.")
    if not parsed.hostname:
        raise WebReaderError("That URL does not look valid.")
    if port is not None and port != (443 if scheme == "https" else 80):
        raise WebReaderError("I can only read webpages on the standard http or https port.")

    hostname = parsed.hostname.rstrip(".").lower()
    try:
        hostname_ascii = hostname.encode("idna").decode("ascii")
    except UnicodeError as exc:
        raise WebReaderError("That website name does not look valid.") from exc
    if (
        hostname_ascii in _BLOCKED_HOSTS
        or hostname_ascii.endswith(_BLOCKED_HOST_SUFFIXES)
        or "." not in hostname_ascii
    ):
        raise WebReaderError(
            "I can only read public websites, not local or private network addresses."
        )

    try:
        literal_ip = ipaddress.ip_address(hostname_ascii)
    except ValueError:
        literal_ip = None
    if literal_ip is not None:
        if not _is_public_ip(str(literal_ip)):
            raise WebReaderError(
                "I can only read public websites, not local or private network addresses."
            )
    elif resolve_dns:
        _resolve_public_ips(hostname_ascii)

    # Drop the fragment: it is never sent to a server and only adds noise.
    return urlunparse(
        (scheme, hostname_ascii, parsed.path or "/", parsed.params, parsed.query, "")
    )


def _clean_text(text: str, limit: int = MAX_TEXT_CHARS) -> str:
    text = (text or "").replace("\x00", " ")
    text = re.sub(r"[ \t\r\f\v]+", " ", text)
    text = re.sub(r"\n[ \n]+", "\n\n", text)
    text = "\n".join(line.strip() for line in text.splitlines())
    text = re.sub(r"\n{3,}", "\n\n", text).strip()
    if len(text) > limit:
        text = text[:limit].rstrip() + "\n[Page text truncated.]"
    return text


def obscura_path() -> str | None:
    configured = os.getenv("OBSCURA_PATH", "").strip()
    if configured:
        return configured if os.path.isfile(configured) and os.access(configured, os.X_OK) else None
    return shutil.which("obscura")


def obscura_available() -> bool:
    return obscura_path() is not None


def _read_capped_process(command: list[str], timeout: int) -> tuple[int, bytes, bytes]:
    """Run a fixed command, killing it on timeout or excessive output."""
    env = {
        "PATH": os.getenv("PATH", "/usr/local/bin:/usr/bin:/bin"),
        "HOME": "/tmp",
        "TMPDIR": "/tmp",
        "LANG": "C.UTF-8",
        # Explicitly keep Obscura's private-network SSRF guard on, even if
        # the host environment was configured differently.
        "OBSCURA_ALLOW_PRIVATE_NETWORK": "0",
    }
    process = subprocess.Popen(
        command,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        stdin=subprocess.DEVNULL,
        cwd="/tmp",
        env=env,
    )
    chunks: dict[str, list[bytes]] = {"stdout": [], "stderr": []}
    sizes = {"stdout": 0, "stderr": 0}
    overflow = threading.Event()

    def drain(name: str, stream) -> None:
        cap = MAX_RESPONSE_BYTES if name == "stdout" else 64 * 1024
        while True:
            chunk = stream.read(64 * 1024)
            if not chunk:
                return
            sizes[name] += len(chunk)
            if sizes[name] > cap:
                overflow.set()
                process.kill()
                return
            chunks[name].append(chunk)

    threads = [
        threading.Thread(target=drain, args=("stdout", process.stdout), daemon=True),
        threading.Thread(target=drain, args=("stderr", process.stderr), daemon=True),
    ]
    for thread in threads:
        thread.start()
    try:
        return_code = process.wait(timeout=timeout)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait(timeout=5)
        raise WebReaderError("That webpage took too long to read.")
    finally:
        for thread in threads:
            thread.join(timeout=2)
    if overflow.is_set():
        raise WebReaderError("That webpage is too large for Jarvis to read safely.")
    return return_code, b"".join(chunks["stdout"]), b"".join(chunks["stderr"])


def _read_with_obscura(url: str) -> str:
    binary = obscura_path()
    if not binary:
        raise WebReaderError("Obscura is not available in this Jarvis deployment.")
    # Fixed command only. In particular: no --stealth, no --eval, no
    # --allow-private-network, no identity/proxy/storage options.
    command = [
        binary,
        "--user-agent",
        USER_AGENT,
        "fetch",
        url,
        "--dump",
        "text",
        "--timeout",
        "12",
        "--wait",
        "2",
        "--quiet",
    ]
    return_code, stdout, _stderr = _read_capped_process(
        command, OBSCURA_TIMEOUT_SECONDS
    )
    text = _clean_text(stdout.decode("utf-8", "replace"))
    if return_code != 0 or len(text) < 20:
        raise WebReaderError("Obscura could not extract readable text from that page.")
    return text


class _TextExtractor(HTMLParser):
    _SKIP = {"script", "style", "noscript", "svg", "canvas", "iframe", "form"}
    _BLOCK = {
        "address", "article", "aside", "blockquote", "br", "dd", "div", "dt",
        "figcaption", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header",
        "li", "main", "nav", "p", "pre", "section", "table", "td", "th", "tr",
    }

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: list[str] = []
        self.title_parts: list[str] = []
        self._skip_depth = 0
        self._in_title = False

    def handle_starttag(self, tag, attrs):
        tag = tag.lower()
        if tag in self._SKIP:
            self._skip_depth += 1
        if tag == "title":
            self._in_title = True
        if tag in self._BLOCK:
            self.parts.append("\n")

    def handle_endtag(self, tag):
        tag = tag.lower()
        if tag in self._SKIP and self._skip_depth:
            self._skip_depth -= 1
        if tag == "title":
            self._in_title = False
        if tag in self._BLOCK:
            self.parts.append("\n")

    def handle_data(self, data):
        if self._skip_depth:
            return
        if self._in_title:
            self.title_parts.append(data)
        self.parts.append(data)


def extract_html_text(html: str) -> str:
    parser = _TextExtractor()
    parser.feed(html or "")
    parser.close()
    title = _clean_text(" ".join(parser.title_parts), limit=300)
    body = _clean_text("".join(parser.parts))
    if title and title.lower() not in body[:500].lower():
        return _clean_text(f"{title}\n\n{body}")
    return body


def _read_with_requests(url: str) -> tuple[str, str]:
    session = requests.Session()
    session.trust_env = False  # Ignore proxy environment variables.
    current = url
    deadline = time.monotonic() + REQUEST_TIMEOUT_SECONDS
    for redirect_count in range(MAX_REDIRECTS + 1):
        # Re-validate DNS for the first URL and every redirect target.
        current = validate_public_url(current)
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise WebReaderError("That webpage took too long to read.")
        try:
            response = session.get(
                current,
                headers={
                    "User-Agent": USER_AGENT,
                    "Accept": "text/html,application/xhtml+xml,text/plain;q=0.8",
                },
                timeout=(min(5, remaining), remaining),
                allow_redirects=False,
                stream=True,
            )
        except requests.RequestException as exc:
            raise WebReaderError("I could not open that webpage right now.") from exc
        with response:
            if response.status_code in {301, 302, 303, 307, 308}:
                location = response.headers.get("Location", "").strip()
                if not location or redirect_count >= MAX_REDIRECTS:
                    raise WebReaderError("That webpage redirected too many times.")
                current = urljoin(current, location)
                continue
            if response.status_code != 200:
                raise WebReaderError(
                    f"That webpage returned HTTP {response.status_code}, so I could not read it."
                )
            content_type = response.headers.get("Content-Type", "").split(";", 1)[0].strip().lower()
            if content_type not in {"text/html", "application/xhtml+xml", "text/plain", ""}:
                raise WebReaderError("That link is not a readable webpage.")
            chunks = []
            total = 0
            try:
                for chunk in response.iter_content(chunk_size=64 * 1024):
                    if not chunk:
                        continue
                    total += len(chunk)
                    if total > MAX_RESPONSE_BYTES:
                        raise WebReaderError(
                            "That webpage is too large for Jarvis to read safely."
                        )
                    chunks.append(chunk)
                    if time.monotonic() > deadline:
                        raise WebReaderError("That webpage took too long to read.")
            except requests.RequestException as exc:
                raise WebReaderError("I could not finish reading that webpage.") from exc
            raw = b"".join(chunks)
            encoding = response.encoding or "utf-8"
            try:
                decoded = raw.decode(encoding, "replace")
            except (LookupError, UnicodeError):
                decoded = raw.decode("utf-8", "replace")
            text = _clean_text(decoded) if content_type == "text/plain" else extract_html_text(decoded)
            if len(text) < 20:
                raise WebReaderError("I could not extract readable text from that page.")
            return current, text
    raise WebReaderError("That webpage redirected too many times.")


def read_url(raw_url: str) -> str:
    """Read one public webpage and return a bounded, labelled excerpt."""
    try:
        url = validate_public_url(raw_url)
    except WebReaderError as exc:
        return str(exc)

    obscura_error = None
    if obscura_available():
        try:
            text = _read_with_obscura(url)
            return f"Source: {url}\nReader: Obscura {OBSCURA_VERSION}\n\n{text}"
        except WebReaderError as exc:
            obscura_error = str(exc)
    try:
        final_url, text = _read_with_requests(url)
    except WebReaderError as exc:
        if obscura_error:
            return f"I could not read that webpage. {exc}"
        return str(exc)
    return f"Source: {final_url}\nReader: direct fallback\n\n{text}"
