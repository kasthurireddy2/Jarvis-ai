"""JARVIS web server: Jarvis classic mode + Ultron mode in one phone app."""
from __future__ import annotations

import hashlib
import hmac
import logging
import os
import time

from fastapi import FastAPI, File, Form, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from .agent import JARVIS_NAME, chat, describe_image
from .linkedin_tool import delete_linkedin_post, post_to_linkedin, post_to_linkedin_with_image
from .memory import load_memory
from .phone import parse_phone_action, parse_phone_plan, phone_reply
from .security import action_log, rate_limiter, redact_secrets
from .tools import TOOL_RISK, TOOLS
from .web_reader import OBSCURA_VERSION, obscura_available

logger = logging.getLogger("jarvis")
app = FastAPI(title="JARVIS", docs_url=None, redoc_url=None, openapi_url=None)
BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
VERSION = "2.1-obscura"
MAX_MESSAGE_CHARS = 4000
MAX_IMAGE_BYTES = 5 * 1024 * 1024
IMAGE_TYPES = {"image/jpeg", "image/png", "image/webp", "image/gif"}


# SHA-256 of the token embedded in the owner's phone app.  Only the hash is
# stored here, never the token itself.  JARVIS_APP_TOKEN (env) is also accepted
# so the owner can rotate/add a token without rebuilding the app.
_BUILTIN_APP_TOKEN_SHA256 = "ee7b7d7c460b7701939cc323eb4ceb8bc15b5f9dcd83f981da9ed3de2e672ef2"


def _app_token() -> str:
    return os.environ.get("JARVIS_APP_TOKEN", "").strip()


def _auth_enabled() -> bool:
    return bool(_app_token() or _BUILTIN_APP_TOKEN_SHA256)


def _token_matches(provided: str) -> bool:
    if not provided:
        return False
    expected = _app_token()
    if expected and hmac.compare_digest(provided, expected):
        return True
    if _BUILTIN_APP_TOKEN_SHA256:
        provided_hash = hashlib.sha256(provided.encode()).hexdigest()
        return hmac.compare_digest(provided_hash, _BUILTIN_APP_TOKEN_SHA256)
    return False


def _provided_token(request: Request) -> str:
    auth = request.headers.get("authorization", "")
    if auth.lower().startswith("bearer "):
        return auth[7:].strip()
    return request.headers.get("x-jarvis-token", "").strip()


def _auth_error(request: Request) -> JSONResponse | None:
    """Require a valid app token.

    Accepted: JARVIS_APP_TOKEN env var, or the token whose SHA-256 hash is
    built in above (the owner's phone app token).  Browsers can save the
    token in Settings/localStorage.
    """
    if not _auth_enabled():
        return None
    provided = _provided_token(request)
    if not _token_matches(provided):
        action_log.add(request.url.path, status="unauthorized", risk="auth")
        return JSONResponse({"error": "App token required. Open Settings and save your Jarvis app token."},
                            status_code=401)
    return None


def _rate_error(request: Request, bucket: str, limit: int) -> JSONResponse | None:
    client = request.client.host if request.client else "unknown"
    token_part = hashlib.sha256(_provided_token(request).encode()).hexdigest()[:8]
    allowed, retry = rate_limiter.allow(f"{bucket}:{client}:{token_part}", limit, 60)
    if allowed:
        return None
    action_log.add(request.url.path, status="rate_limited", risk="abuse")
    return JSONResponse({"error": "Too many requests. Please wait a moment and try again."},
                        status_code=429, headers={"Retry-After": str(retry)})


@app.middleware("http")
async def security_headers(request: Request, call_next):
    started = time.monotonic()
    response = await call_next(request)
    response.headers.setdefault("X-Content-Type-Options", "nosniff")
    response.headers.setdefault("X-Frame-Options", "DENY")
    response.headers.setdefault("Referrer-Policy", "no-referrer")
    response.headers.setdefault("Permissions-Policy", "microphone=(self), camera=(self), geolocation=()")
    response.headers.setdefault(
        "Content-Security-Policy",
        "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
        "img-src 'self' blob: data:; connect-src 'self'; media-src 'self' blob:; "
        "object-src 'none'; base-uri 'self'; frame-ancestors 'none'",
    )
    if request.url.path.startswith("/api/"):
        response.headers.setdefault("Cache-Control", "no-store")
    # Content-free operational log only.
    logger.info("%s %s %s %.0fms", request.method, request.url.path,
                response.status_code, (time.monotonic() - started) * 1000)
    return response


@app.get("/health")
def health():
    return {
        "status": "ok",
        "agent": JARVIS_NAME,
        "model": os.getenv("GEMINI_MODEL", "gemini-3.8-flash"),
        "version": VERSION,
        "ultron_mode": True,
        "auth_enabled": _auth_enabled(),
        "web_reader": {
            "tool": "read_url",
            "obscura_available": obscura_available(),
            "obscura_version": OBSCURA_VERSION if obscura_available() else None,
            "fallback": "direct",
        },
    }


@app.get("/")
def home():
    return FileResponse(os.path.join(BASE, "static", "index.html"))


@app.get("/ultron")
def ultron_home():
    # Same Jarvis app/page; the UI reads the path and starts in Ultron mode.
    return FileResponse(os.path.join(BASE, "static", "index.html"))


def _chat_payload(payload) -> tuple[str, list, list, JSONResponse | None]:
    if not isinstance(payload, dict):
        return "", [], [], JSONResponse({"error": "Invalid request."}, status_code=400)
    message = payload.get("message", "")
    if not isinstance(message, str) or not message.strip():
        return "", [], [], JSONResponse({"error": "Empty message."}, status_code=400)
    if len(message) > MAX_MESSAGE_CHARS:
        return "", [], [], JSONResponse({"error": "Message is too long."}, status_code=413)
    history = payload.get("history") or []
    if not isinstance(history, list) or len(history) > 24:
        return "", [], [], JSONResponse({"error": "Conversation history is too long."}, status_code=413)
    approved = payload.get("approved_tools") or []
    if not isinstance(approved, list):
        approved = []
    approved = [str(x)[:60] for x in approved[:5] if isinstance(x, str)]
    return message.strip(), history, approved, None


def _do_chat(request: Request, payload: dict, persona: str):
    err = _auth_error(request) or _rate_error(request, "chat", 30)
    if err:
        return err
    message, history, approved, err = _chat_payload(payload)
    if err:
        return err
    phone_plan = parse_phone_plan(message)
    if phone_plan:
        action_log.add("phone.plan", status="sent_to_app", risk="confirm")
        return {"reply": f"Pilot plan ready: {len(phone_plan)} bounded steps. Risky steps will ask first, and Stop Pilot works anytime.",
                "persona": persona, "phone_plan": phone_plan}
    phone_action = parse_phone_action(message)
    if phone_action:
        action_log.add(f"phone.{phone_action['type']}", status="sent_to_app",
                       risk=phone_action.get("risk", "read"))
        return {"reply": phone_reply(phone_action), "persona": persona,
                "phone_action": phone_action}
    try:
        reply = chat(message, history=history, persona=persona, approved_tools=approved)
        action_log.add(f"chat.{persona}", status="ok", risk="read")
        return {"reply": redact_secrets(reply, limit=6000), "persona": persona}
    except Exception:
        logger.exception("chat failed persona=%s", persona)
        action_log.add(f"chat.{persona}", status="error", risk="read")
        return JSONResponse({"error": "Jarvis could not answer right now. Please try again in a moment."},
                            status_code=502)


@app.post("/api/chat")
def api_chat(request: Request, payload: dict):
    return _do_chat(request, payload, "jarvis")


@app.post("/api/ultron/chat")
def api_ultron_chat(request: Request, payload: dict):
    return _do_chat(request, payload, "ultron")


def _image_kind(data: bytes) -> str | None:
    if data.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if len(data) >= 12 and data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    if data.startswith((b"GIF87a", b"GIF89a")):
        return "image/gif"
    return None


async def _do_vision(request: Request, file: UploadFile, question: str, persona: str):
    err = _auth_error(request) or _rate_error(request, "vision", 12)
    if err:
        return err
    if (file.content_type or "").lower() not in IMAGE_TYPES:
        return JSONResponse({"error": "Please upload a JPG, PNG, WebP, or GIF image."}, status_code=415)
    chunks, total = [], 0
    while True:
        chunk = await file.read(1024 * 256)
        if not chunk:
            break
        total += len(chunk)
        if total > MAX_IMAGE_BYTES:
            return JSONResponse({"error": "Image is too large. Please use an image under 5 MB."},
                                status_code=413)
        chunks.append(chunk)
    data = b"".join(chunks)
    kind = _image_kind(data)
    if not kind:
        return JSONResponse({"error": "That file does not look like a supported image."}, status_code=415)
    try:
        reply = describe_image(data, kind, (question or "What is in this image?")[:500], persona=persona)
        action_log.add(f"vision.{persona}", status="ok", risk="read")
        return {"reply": redact_secrets(reply, limit=4000), "persona": persona}
    except Exception:
        logger.exception("vision failed persona=%s", persona)
        action_log.add(f"vision.{persona}", status="error", risk="read")
        return JSONResponse({"error": "Jarvis could not look at that image right now. Please try again."},
                            status_code=502)


@app.post("/api/vision")
async def api_vision(request: Request, file: UploadFile = File(...),
                     question: str = Form("What is in this image?")):
    return await _do_vision(request, file, question, "jarvis")


@app.post("/api/ultron/vision")
async def api_ultron_vision(request: Request, file: UploadFile = File(...),
                            question: str = Form("What is in this image?")):
    return await _do_vision(request, file, question, "ultron")


@app.get("/api/memory")
def api_memory(request: Request):
    err = _auth_error(request) or _rate_error(request, "memory", 30)
    if err:
        return err
    return load_memory()


@app.get("/api/tools")
def api_tools(request: Request):
    err = _auth_error(request) or _rate_error(request, "tools", 60)
    if err:
        return err
    return {"tools": [
        {"name": name, "description": desc, "risk": TOOL_RISK.get(name, "read")}
        for name, (_fn, desc) in TOOLS.items()
    ]}


@app.get("/api/action-log")
def api_action_log(request: Request):
    err = _auth_error(request) or _rate_error(request, "action-log", 30)
    if err:
        return err
    return {"actions": action_log.list(50)}


def _check_post_secret(request: Request, payload: dict):
    """LinkedIn guard.  Body secret is kept for the existing daily cron;
    X-Jarvis-Post-Secret header is also accepted for future callers."""
    secret = os.environ.get("JARVIS_POST_SECRET")
    if not secret:
        return JSONResponse({"error": "LinkedIn posting endpoint is not configured."}, status_code=503)
    provided = request.headers.get("x-jarvis-post-secret", "") or (payload or {}).get("secret", "")
    if not isinstance(provided, str) or not hmac.compare_digest(provided, secret):
        action_log.add(request.url.path, status="unauthorized", risk="write")
        return JSONResponse({"error": "Unauthorized."}, status_code=401)
    return None


@app.post("/api/post-linkedin")
def api_post_linkedin(request: Request, payload: dict):
    err = _check_post_secret(request, payload) or _rate_error(request, "linkedin", 20)
    if err:
        return err
    text = ((payload or {}).get("text", "") or "").strip()
    if not text or len(text) > 3000:
        return JSONResponse({"error": "Empty or too-long post text."}, status_code=400)
    action_log.add("linkedin.post", status="requested", risk="write")
    return {"result": post_to_linkedin(text)}


@app.post("/api/post-linkedin-image")
def api_post_linkedin_image(request: Request, payload: dict):
    err = _check_post_secret(request, payload) or _rate_error(request, "linkedin", 20)
    if err:
        return err
    text = ((payload or {}).get("text", "") or "").strip()
    image_url = ((payload or {}).get("image_url", "") or "").strip()
    if not text or len(text) > 3000:
        return JSONResponse({"error": "Empty or too-long post text."}, status_code=400)
    if not image_url.startswith("https://") or len(image_url) > 2000:
        return JSONResponse({"error": "A valid HTTPS image_url is required."}, status_code=400)
    action_log.add("linkedin.post_image", status="requested", risk="write")
    return {"result": post_to_linkedin_with_image(text, image_url, ((payload or {}).get("alt_text", "") or "")[:300])}


@app.post("/api/delete-linkedin-post")
def api_delete_linkedin_post(request: Request, payload: dict):
    err = _check_post_secret(request, payload) or _rate_error(request, "linkedin", 20)
    if err:
        return err
    post = ((payload or {}).get("post", "") or "").strip()
    if not post or len(post) > 200:
        return JSONResponse({"error": "Empty post reference."}, status_code=400)
    action_log.add("linkedin.delete", status="requested", risk="write")
    return {"result": delete_linkedin_post(post)}


app.mount("/static", StaticFiles(directory=os.path.join(BASE, "static")), name="static")
