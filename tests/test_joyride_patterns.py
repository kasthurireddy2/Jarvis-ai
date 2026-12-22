from pathlib import Path
HTML = (Path(__file__).parents[1] / "static" / "index.html").read_text()

def test_pilot_ui_has_mute_steer_and_palette():
    for marker in ["muteBtn", "steerBtn", "overlayColor", "setMicMuted", "steerInterrupt", "setOverlayColor"]:
        assert marker in HTML

def test_session_countdown_shown():
    assert "sessionRemainingMs" in HTML
    assert "left" in HTML
