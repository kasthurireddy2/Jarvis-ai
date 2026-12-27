"""Structured, allowlisted phone actions for the Jarvis Android app.

The server never sends arbitrary Android intents or code.  It only returns a
small action object from this allowlist; the phone app validates it again,
previews risky actions, and executes through Android intents/accessibility.
"""
from __future__ import annotations

import re

from .security import redact_secrets

PHONE_ACTIONS = {
    "open_app", "open_url", "open_maps", "dial", "sms_draft",
    "whatsapp_draft", "share_text", "set_alarm", "set_timer",
    "flashlight", "volume", "brightness", "calendar_insert",
    "read_screen", "pilot_click", "pilot_type", "pilot_scroll",
    "pilot_global", "pilot_stop", "show_overlay", "hide_overlay", "teach_mode", "screen_capture",
}
RISKY_ACTIONS = {"dial", "sms_draft", "whatsapp_draft", "calendar_insert",
                 "pilot_click", "pilot_type"}


def _action(kind: str, **fields) -> dict:
    data = {"type": kind, "risk": "confirm" if kind in RISKY_ACTIONS else "read"}
    for key, value in fields.items():
        if value is not None:
            data[key] = redact_secrets(value, limit=500) if isinstance(value, str) else value
    return data


def parse_phone_action(message: str) -> dict | None:
    text = re.sub(r"\s+", " ", (message or "").strip())
    low = text.lower().strip(" .!?")
    if low in {"stop pilot", "pilot stop", "stop", "emergency stop"}:
        return _action("pilot_stop")
    if low in {"read screen", "what is on my screen", "what's on my screen", "screen read"}:
        return _action("read_screen")
    m = re.match(r"^(?:open|launch|start)\s+(.+)$", low)
    if m and not m.group(1).startswith(("http://", "https://")):
        return _action("open_app", app=m.group(1).strip())
    m = re.match(r"^(?:open|go to)\s+(https?://\S+)$", text, re.I)
    if m:
        return _action("open_url", url=m.group(1))
    m = re.match(r"^(?:directions to|navigate to|maps? for|open maps? for)\s+(.+)$", low)
    if m:
        return _action("open_maps", query=m.group(1).strip())
    m = re.match(r"^(?:call|dial)\s+([+0-9][0-9 \-]{5,20})$", low)
    if m:
        return _action("dial", number=re.sub(r"[^+0-9]", "", m.group(1)))
    m = re.match(r"^(?:sms|message)\s+([+0-9][0-9 \-]{5,20})(?:\s*[:\-]\s*|\s+)(.+)$", text, re.I)
    if m:
        return _action("sms_draft", number=re.sub(r"[^+0-9]", "", m.group(1)), text=m.group(2))
    m = re.match(r"^whatsapp(?:\s+draft)?\s*[:\-]?\s*(.+)$", text, re.I)
    if m:
        return _action("whatsapp_draft", text=m.group(1))
    m = re.match(r"^share\s+(.+)$", text, re.I)
    if m:
        return _action("share_text", text=m.group(1))
    m = re.match(r"^(?:set\s+)?alarm\s+(?:for\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?$", low)
    if m:
        hour = int(m.group(1)); minute = int(m.group(2) or 0)
        if m.group(3) == "pm" and hour < 12: hour += 12
        if m.group(3) == "am" and hour == 12: hour = 0
        if 0 <= hour <= 23 and 0 <= minute <= 59:
            return _action("set_alarm", hour=hour, minute=minute, label="Jarvis alarm")
    m = re.match(r"^(?:set\s+)?timer\s+(?:for\s+)?(\d{1,3})\s*(seconds?|minutes?|mins?)$", low)
    if m:
        seconds = int(m.group(1)) * (60 if m.group(2).startswith("min") else 1)
        if 1 <= seconds <= 86400:
            return _action("set_timer", seconds=seconds, label="Jarvis timer")
    if low in {"flashlight on", "torch on", "turn on flashlight", "turn on torch"}:
        return _action("flashlight", enabled=True)
    if low in {"flashlight off", "torch off", "turn off flashlight", "turn off torch"}:
        return _action("flashlight", enabled=False)
    m = re.match(r"^(?:set\s+)?volume\s+(up|down|mute|unmute|\d{1,3}%?)$", low)
    if m:
        return _action("volume", value=m.group(1))
    m = re.match(r"^(?:set\s+)?brightness\s+(up|down|\d{1,3}%?)$", low)
    if m:
        return _action("brightness", value=m.group(1))
    m = re.match(r"^(?:add|create)\s+(?:calendar\s+)?event\s*[:\-]?\s*(.+)$", text, re.I)
    if m:
        return _action("calendar_insert", title=m.group(1))
    m = re.match(r"^(?:pilot\s+)?click\s+(.+)$", text, re.I)
    if m:
        return _action("pilot_click", text=m.group(1).strip())
    m = re.match(r"^(?:pilot\s+)?type\s+(.+)$", text, re.I)
    if m:
        # Secrets are refused again in the app/accessibility service.
        return _action("pilot_type", text=m.group(1).strip())
    m = re.match(r"^(?:pilot\s+)?scroll\s+(up|down|left|right)$", low)
    if m:
        return _action("pilot_scroll", direction=m.group(1))
    if low in {"go back", "pilot back"}:
        return _action("pilot_global", action="back")
    if low in {"go home", "pilot home"}:
        return _action("pilot_global", action="home")
    if low in {"teach mode on", "start teach mode"}:
        return _action("teach_mode", enabled=True)
    if low in {"teach mode off", "stop teach mode"}:
        return _action("teach_mode", enabled=False)
    if low in {"capture screen", "screen capture", "take screenshot"}:
        return _action("screen_capture")
    m = re.match(r"^(?:highlight|annotate|show overlay)\s+(.+)$", text, re.I)
    if m:
        return _action("show_overlay", text=m.group(1))
    if low in {"hide overlay", "clear overlay"}:
        return _action("hide_overlay")
    if low in {"recent apps", "show recents", "pilot recents"}:
        return _action("pilot_global", action="recents")
    return None


def phone_reply(action: dict) -> str:
    kind = action.get("type")
    labels = {
        "open_app": f"Opening {action.get('app', 'the app')} on your phone.",
        "open_url": "Opening that link on your phone.",
        "open_maps": f"Opening Maps for {action.get('query', 'that place')}.",
        "dial": "Opening the dialer. You confirm the call.",
        "sms_draft": "Opening an SMS draft. You review and send it.",
        "whatsapp_draft": "Opening a WhatsApp draft. You choose the chat and send it.",
        "share_text": "Opening the share sheet.",
        "set_alarm": "Opening the clock to set that alarm.",
        "set_timer": "Opening the clock to set that timer.",
        "flashlight": "Flashlight command sent to your phone.",
        "volume": "Volume command sent to your phone.",
        "brightness": "Brightness command sent to your phone.",
        "calendar_insert": "Opening Calendar with that event draft.",
        "read_screen": "Reading the current screen through Accessibility, with sensitive text redacted.",
        "pilot_click": "Pilot will ask before clicking that.",
        "pilot_type": "Pilot will ask before typing that. Secrets are never typed.",
        "pilot_scroll": "Scrolling on your phone.",
        "pilot_global": "Phone navigation command sent.",
        "pilot_stop": "Pilot stopped.",
        "show_overlay": "Showing Pilot overlay annotation.",
        "hide_overlay": "Overlay hidden.",
        "teach_mode": "Teach mode command sent.",
        "screen_capture": "Screen capture command sent. Android permission is required.",
    }
    return labels.get(kind, "Phone command sent.")


def parse_phone_plan(message: str) -> list[dict] | None:
    """Parse an explicit bounded sequence into allowlisted phone actions.

    Examples: "open YouTube and click Search", "open WhatsApp then scroll down".
    This is intentionally deterministic.  The model does not emit arbitrary
    Android actions; every step must pass parse_phone_action's allowlist.
    """
    text = re.sub(r"\s+", " ", (message or "").strip())
    if not re.search(r"\b(and then|then|and)\b", text, re.I):
        return None
    parts = re.split(r"\s+(?:and then|then|and)\s+", text, flags=re.I)
    if len(parts) < 2 or len(parts) > 5:
        return None
    steps = []
    for part in parts:
        action = parse_phone_action(part.strip())
        if not action:
            return None
        steps.append(action)
    return steps
