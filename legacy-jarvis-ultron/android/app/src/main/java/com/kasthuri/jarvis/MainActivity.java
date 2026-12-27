package com.kasthuri.jarvis;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.pm.ResolveInfo;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    public static final String DEFAULT_URL = "https://jarvis-ai-rhma.onrender.com";
    public static final String EXTRA_OPEN_PILOT = "open_ultron_pilot";
    private static volatile MainActivity instance;
    private boolean pendingOpenPilot = false;
    private int planGeneration = 0;

    /** Called when mic mute changes from notification or UI. */
    public static void onMicMuteChanged(boolean muted) {
        MainActivity activity = instance;
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (muted && activity.speechRecognizer != null && activity.listening) {
                try { activity.speechRecognizer.cancel(); } catch (Exception ignored) { }
                activity.listening = false;
            }
            if (activity.webView != null) {
                activity.webView.evaluateJavascript(
                        "window.onMicMuteChanged && window.onMicMuteChanged(" + muted + ")", null);
            }
        });
    }
    private static final String TRUSTED_HOST = "jarvis-ai-rhma.onrender.com";
    private static final String PREFS = "jarvis";
    private static final String KEY_URL = "server_url";
    private static final String KEY_CONFIGURED = "configured";
    private static final int PERMISSION_REQUEST_CODE = 100;
    private static final int FILE_CHOOSER_REQUEST_CODE = 101;
    private static final int SPEECH_PERMISSION_REQUEST_CODE = 102;
    private static final int SCREEN_CAPTURE_REQUEST_CODE = 103;

    private WebView webView;
    // Updated only on the UI thread. JavaScript bridge calls run on a
    // background thread, where WebView.getUrl() is not safe to call.
    private volatile boolean trustedPage = false;
    private LinearLayout setupView;
    private EditText urlInput;
    private ValueCallback<Uri[]> filePathCallback;
    private SpeechRecognizer speechRecognizer;
    private boolean listening = false;
    private boolean pendingListenAfterPermission = false;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private String pendingSpeakText = null;
    private float pendingSpeakRate = 1.0f;
    private float pendingSpeakPitch = 1.0f;
    private String pendingSpeakLang = "en-IN";
    private String pendingListenLang = "en-IN";
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        instance = this;
        pendingOpenPilot = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_OPEN_PILOT, false);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webview);
        setupView = findViewById(R.id.setup_view);
        urlInput = findViewById(R.id.url_input);
        Button connectButton = findViewById(R.id.connect_button);

        setupWebView();
        initTextToSpeech();
        // Mic permission is requested just in time from the voice bridge.

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String savedUrl = prefs.getString(KEY_URL, DEFAULT_URL);
        boolean configured = prefs.getBoolean(KEY_CONFIGURED, false);

        urlInput.setText(savedUrl);

        connectButton.setOnClickListener(v -> {
            String url = urlInput.getText().toString().trim();
            if (url.isEmpty()) url = DEFAULT_URL;
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://" + url;
            }
            prefs.edit()
                    .putString(KEY_URL, url)
                    .putBoolean(KEY_CONFIGURED, true)
                    .apply();
            loadJarvis(url);
        });

        // Security: this private app only loads the trusted Jarvis origin.
        // Older installs may have a custom URL saved; ignore anything else.
        loadJarvis(pendingOpenPilot ? DEFAULT_URL + "/ultron"
                : (isTrustedUrl(savedUrl) ? savedUrl : DEFAULT_URL));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_PILOT, false)) {
            pendingOpenPilot = true;
            loadJarvis(DEFAULT_URL + "/ultron");
        }
    }

    /** Native spoken replies: the web UI calls JarvisAndroid.speak(text) when the
     *  bridge exists, because Android WebView's speechSynthesis is unreliable. */
    private void initTextToSpeech() {
        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) {
                ttsReady = false;
                return;
            }
            int result = tts.setLanguage(new Locale("en", "IN"));
            if (result == TextToSpeech.LANG_MISSING_DATA
                    || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.US);
            }
            tts.setSpeechRate(1.0f);
            tts.setPitch(1.0f);
            ttsReady = true;
            if (pendingSpeakText != null) {
                String text = pendingSpeakText;
                pendingSpeakText = null;
                speakOnMainThread(text, pendingSpeakRate, pendingSpeakPitch, pendingSpeakLang);
            }
        });
    }

    private void speakOnMainThread(String text) {
        speakOnMainThread(text, 1.0f, 1.0f, "en-IN");
    }

    private void speakOnMainThread(String text, float rate, float pitch, String lang) {
        if (text == null || text.trim().isEmpty()) return;
        if (tts == null) return;
        pendingSpeakRate = Math.max(0.6f, Math.min(1.4f, rate));
        pendingSpeakPitch = Math.max(0.5f, Math.min(1.5f, pitch));
        pendingSpeakLang = normaliseLang(lang);
        if (!ttsReady) {
            pendingSpeakText = text;
            return;
        }
        try {
            Locale locale = Locale.forLanguageTag(pendingSpeakLang);
            int result = tts.setLanguage(locale);
            if (result == TextToSpeech.LANG_MISSING_DATA
                    || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(new Locale("en", "IN"));
            }
            tts.setSpeechRate(pendingSpeakRate);
            tts.setPitch(pendingSpeakPitch);
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-reply");
        } catch (Exception ignored) {
        }
    }

    private String normaliseLang(String lang) {
        if ("te-IN".equals(lang) || "hi-IN".equals(lang) || "en-US".equals(lang)) return lang;
        return "en-IN";
    }

    private boolean isTrustedUrl(String url) {
        try {
            Uri uri = Uri.parse(url == null ? "" : url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && TRUSTED_HOST.equalsIgnoreCase(uri.getHost());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isTrustedPage() {
        return trustedPage;
    }

    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) settings.setSafeBrowsingEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);

        // Native speech bridge: the web UI calls JarvisAndroid.startListening()
        // because Android WebView does not implement SpeechRecognition.
        webView.addJavascriptInterface(new JarvisBridge(), "JarvisAndroid");

        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                trustedPage = isTrustedUrl(url);
            }
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                trustedPage = isTrustedUrl(url);
                if (pendingOpenPilot && isTrustedUrl(url)) {
                    pendingOpenPilot = false;
                    view.postDelayed(() -> view.evaluateJavascript(
                            "var p=document.getElementById('pilotPanel');"
                            + "if(p){p.open=true;p.scrollIntoView({behavior:'smooth'});}"
                            + "var b=document.getElementById('pilotStatusBtn');if(b)b.click();",
                            null), 600);
                }
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (isTrustedUrl(url)) {
                    view.loadUrl(url);
                    return true;
                }
                // External web links leave the trusted app WebView.
                try {
                    Uri uri = Uri.parse(url);
                    if ("https".equalsIgnoreCase(uri.getScheme())
                            || "http".equalsIgnoreCase(uri.getScheme())) {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    }
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = filePathCallback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                startActivityForResult(Intent.createChooser(intent, "Choose image"),
                        FILE_CHOOSER_REQUEST_CODE);
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // Native bridge handles mic; web content gets no device access.
                request.deny();
            }
        });
    }

    /** Bridge exposed to the Jarvis web UI as window.JarvisAndroid. */
    public class JarvisBridge {
        @JavascriptInterface
        public String getAppToken() {
            return isTrustedPage() ? AppConfig.APP_TOKEN : "";
        }

        @JavascriptInterface
        public void startListening() {
            startListening("en-IN");
        }

        @JavascriptInterface
        public void startListening(String lang) {
            if (!isTrustedPage()) return;
            pendingListenLang = normaliseLang(lang);
            webView.post(() -> startListeningOnMainThread());
        }

        @JavascriptInterface
        public void stopListening() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                if (speechRecognizer != null && listening) {
                    try {
                        speechRecognizer.stopListening();
                    } catch (Exception ignored) {
                    }
                    listening = false;
                }
            });
        }

        @JavascriptInterface
        public void speak(String text) {
            speak(text, 1.0, 1.0, "en-IN");
        }

        @JavascriptInterface
        public void speak(String text, double rate, double pitch) {
            speak(text, rate, pitch, "en-IN");
        }

        @JavascriptInterface
        public void speak(String text, double rate, double pitch, String lang) {
            if (!isTrustedPage()) return;
            webView.post(() -> speakOnMainThread(text, (float) rate, (float) pitch, lang));
        }


        @JavascriptInterface
        public String pilotStatus() {
            if (!isTrustedPage()) return "{}";
            JSONObject out = new JSONObject();
            try {
                out.put("accessibility", JarvisAccessibilityService.isEnabled());
                out.put("pilotStopped", JarvisAccessibilityService.stopped);
                out.put("mic", checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED);
                out.put("notifications", Build.VERSION.SDK_INT < 33
                        || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED);
                out.put("canWriteSettings", Settings.System.canWrite(MainActivity.this));
                out.put("overlay", JarvisOverlayService.canDraw(MainActivity.this));
                out.put("session", PilotSessionService.running);
                out.put("sessionElapsedMs", PilotSessionService.running
                        ? System.currentTimeMillis() - PilotSessionService.startedAt : 0);
                out.put("sessionLimitMs", PilotSessionService.LIMIT_MS);
                out.put("sessionRemainingMs", PilotSessionService.remainingMs());
                out.put("micMuted", PilotSessionService.micMuted);
                out.put("listening", listening);
                out.put("teachMode", JarvisAccessibilityService.teachMode);
                out.put("screenCapture", mediaProjection != null);
                out.put("currentPackage", JarvisAccessibilityService.lastPackage);
            } catch (Exception ignored) { }
            return out.toString();
        }

        @JavascriptInterface
        public void openAccessibilitySettings() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void requestPilotPermissions() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                ArrayList<String> wanted = new ArrayList<>();
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) wanted.add(Manifest.permission.RECORD_AUDIO);
                if (Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) wanted.add(Manifest.permission.POST_NOTIFICATIONS);
                if (!wanted.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    requestPermissions(wanted.toArray(new String[0]), PERMISSION_REQUEST_CODE);
                }
            });
        }

        @JavascriptInterface
        public String readScreen() {
            if (!isTrustedPage()) return "Pilot is only available in Jarvis.";
            JarvisAccessibilityService service = JarvisAccessibilityService.instance;
            if (service == null) return "Accessibility is off. Open Phone Pilot settings in Jarvis and enable Jarvis Pilot in Android Settings.";
            String text = service.readScreenText();
            logPilot("read_screen");
            return text;
        }

        @JavascriptInterface
        public void stopPilot() {
            if (!isTrustedPage()) return;
            JarvisAccessibilityService.stopPilot();
            logPilot("pilot_stop");
        }

        @JavascriptInterface
        public void resumePilot() {
            if (!isTrustedPage()) return;
            JarvisAccessibilityService.resumePilot();
            logPilot("pilot_resume");
        }

        @JavascriptInterface
        public String pilotLog() {
            if (!isTrustedPage()) return "";
            return getSharedPreferences(PREFS, MODE_PRIVATE).getString("pilot_log", "");
        }

        @JavascriptInterface
        public void executePhoneAction(String json) {
            if (!isTrustedPage()) return;
            webView.post(() -> handlePhoneAction(json));
        }

        @JavascriptInterface
        public void executePhonePlan(String json) {
            if (!isTrustedPage()) return;
            webView.post(() -> handlePhonePlan(json));
        }


        @JavascriptInterface public void startPilotSession() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                Intent intent = new Intent(MainActivity.this, PilotSessionService.class);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
                logPilot("session_start"); pilotToast("Pilot session started. Notification has mute and Stop. Auto stops in 10 minutes.");
            });
        }
        @JavascriptInterface public void stopPilotSession() {
            if (!isTrustedPage()) return;
            JarvisAccessibilityService.stopPilot();
            stopService(new Intent(MainActivity.this, PilotSessionService.class));
            logPilot("session_stop"); webView.post(() -> pilotToast("Pilot session stopped."));
        }
        @JavascriptInterface public void interruptSpeakingAndListen(String lang) {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                if (tts != null) tts.stop();
                pendingListenLang = normaliseLang(lang);
                startListeningOnMainThread();
            });
        }
        @JavascriptInterface public void setMicMuted(boolean muted) {
            if (!isTrustedPage()) return;
            PilotSessionService.setMicMuted(muted);
            logPilot(muted ? "mic_mute" : "mic_unmute");
            webView.post(() -> pilotToast(muted ? "Mic muted." : "Mic unmuted."));
        }
        @JavascriptInterface public void steerInterrupt(String lang) {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                planGeneration++;
                JarvisAccessibilityService.resumePilot();
                if (tts != null) tts.stop();
                PilotSessionService.setMicMuted(false);
                logPilot("steer_interrupt");
                pilotToast("Old Pilot plan cancelled. Speak the new direction.");
                pendingListenLang = normaliseLang(lang);
                startListeningOnMainThread();
            });
        }
        @JavascriptInterface public void setOverlayColor(String name) {
            if (!isTrustedPage()) return;
            JarvisOverlayService.setPalette(name == null ? "red" : name);
            logPilot("overlay_color");
        }
        @JavascriptInterface public void requestOverlayPermission() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                if (!JarvisOverlayService.canDraw(MainActivity.this)) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } else pilotToast("Overlay permission already allowed.");
            });
        }
        @JavascriptInterface public void showOverlay(String text, double x, double y) {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                if (!JarvisOverlayService.canDraw(MainActivity.this)) {
                    pilotToast("Overlay needs draw over apps permission.");
                    return;
                }
                startService(new Intent(MainActivity.this, JarvisOverlayService.class));
                webView.postDelayed(() -> {
                    if (JarvisOverlayService.instance != null) {
                        JarvisOverlayService.instance.show(text, (int) x, (int) y);
                        logPilot("overlay_show");
                    }
                }, 250);
            });
        }
        @JavascriptInterface public void hideOverlay() {
            if (!isTrustedPage()) return;
            if (JarvisOverlayService.instance != null) JarvisOverlayService.instance.hide();
            stopService(new Intent(MainActivity.this, JarvisOverlayService.class));
        }
        @JavascriptInterface public void setTeachMode(boolean enabled) {
            if (!isTrustedPage()) return;
            JarvisAccessibilityService.teachMode = enabled;
            if (enabled) JarvisAccessibilityService.teachLog.clear();
            logPilot(enabled ? "teach_start" : "teach_stop");
            webView.post(() -> pilotToast(enabled
                    ? "Teach mode on. Use the phone normally; Jarvis records redacted steps locally."
                    : "Teach mode off."));
        }
        @JavascriptInterface public String teachLog() {
            if (!isTrustedPage()) return "";
            synchronized (JarvisAccessibilityService.teachLog) {
                return String.join("\n", JarvisAccessibilityService.teachLog);
            }
        }
        @JavascriptInterface public void requestScreenCapture() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                MediaProjectionManager manager = (MediaProjectionManager)
                        getSystemService(MEDIA_PROJECTION_SERVICE);
                startActivityForResult(manager.createScreenCaptureIntent(), SCREEN_CAPTURE_REQUEST_CODE);
            });
        }
        @JavascriptInterface public void captureScreenOnce() {
            if (!isTrustedPage()) return;
            webView.post(() -> captureScreenFrame());
        }

        @JavascriptInterface
        public void stopSpeaking() {
            if (!isTrustedPage()) return;
            webView.post(() -> {
                pendingSpeakText = null;
                if (tts != null) {
                    try {
                        tts.stop();
                    } catch (Exception ignored) {
                    }
                }
            });
        }
    }


    private void logPilot(String action) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String old = prefs.getString("pilot_log", "");
        String line = System.currentTimeMillis() + " " + action;
        String next = old.isEmpty() ? line : old + "\n" + line;
        String[] lines = next.split("\n");
        if (lines.length > 80) {
            StringBuilder kept = new StringBuilder();
            for (int i = lines.length - 80; i < lines.length; i++) {
                if (kept.length() > 0) kept.append("\n");
                kept.append(lines[i]);
            }
            next = kept.toString();
        }
        prefs.edit().putString("pilot_log", next).apply();
    }

    private void pilotToast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        webView.evaluateJavascript("window.onPilotResult && window.onPilotResult("
                + JSONObject.quote(text) + ")", null);
    }

    private void confirmPilot(String title, String message, Runnable action) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Yes, do it", (dialog, which) -> action.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void handlePhoneAction(String json) {
        try {
            JSONObject data = new JSONObject(json == null ? "{}" : json);
            String type = data.optString("type", "");
            String risk = data.optString("risk", "read");
            Runnable run = () -> executePhoneActionNow(data);
            if ("confirm".equals(risk)) {
                confirmPilot("Jarvis Pilot", "Allow this phone action?\n\n"
                        + type.replace('_', ' ') + "\n"
                        + data.optString("text", data.optString("app", "")), run);
            } else {
                run.run();
            }
        } catch (Exception e) {
            pilotToast("Phone action was not valid.");
        }
    }


    private void handlePhonePlan(String json) {
        try {
            JSONArray steps = new JSONArray(json == null ? "[]" : json);
            if (steps.length() == 0 || steps.length() > 5) {
                pilotToast("Pilot plan must have 1 to 5 bounded steps.");
                return;
            }
            JarvisAccessibilityService.resumePilot();
            int generation = ++planGeneration;
            pilotToast("Pilot plan started: " + steps.length() + " steps. Steer or Stop anytime.");
            runPlanStep(steps, 0, generation);
        } catch (Exception e) {
            pilotToast("Pilot plan was not valid.");
        }
    }

    private void runPlanStep(JSONArray steps, int index, int generation) {
        if (generation != planGeneration) return;
        if (JarvisAccessibilityService.stopped) {
            pilotToast("Pilot plan stopped.");
            return;
        }
        if (index >= steps.length()) {
            JarvisAccessibilityService service = JarvisAccessibilityService.instance;
            String screen = service == null ? "" : service.readScreenText();
            pilotToast("Pilot plan finished." + (screen.isEmpty() ? "" : "\n\nCurrent screen:\n" + screen));
            return;
        }
        JSONObject step = steps.optJSONObject(index);
        if (step == null) { runPlanStep(steps, index + 1, generation); return; }
        Runnable next = () -> {
            executePhoneActionNow(step);
            webView.postDelayed(() -> runPlanStep(steps, index + 1, generation), 1400);
        };
        if ("confirm".equals(step.optString("risk", "read"))) {
            confirmPilot("Jarvis Pilot step " + (index + 1) + " of " + steps.length(),
                    "Allow this step?\n\n" + step.optString("type", "").replace('_', ' ')
                            + "\n" + step.optString("text", step.optString("app", "")),
                    next);
        } else {
            next.run();
        }
    }

    private void executePhoneActionNow(JSONObject data) {
        String type = data.optString("type", "");
        logPilot(type);
        try {
            switch (type) {
                case "open_app": openAppByName(data.optString("app", "")); break;
                case "open_url": startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(data.optString("url", "")))); break;
                case "open_maps": startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("geo:0,0?q=" + Uri.encode(data.optString("query", ""))))); break;
                case "dial": startActivity(new Intent(Intent.ACTION_DIAL,
                        Uri.parse("tel:" + data.optString("number", "")))); break;
                case "sms_draft": {
                    Intent intent = new Intent(Intent.ACTION_SENDTO,
                            Uri.parse("smsto:" + data.optString("number", "")));
                    intent.putExtra("sms_body", data.optString("text", ""));
                    startActivity(intent); break;
                }
                case "whatsapp_draft": {
                    Intent intent = new Intent(Intent.ACTION_SEND);
                    intent.setType("text/plain");
                    intent.setPackage("com.whatsapp");
                    intent.putExtra(Intent.EXTRA_TEXT, data.optString("text", ""));
                    try { startActivity(intent); }
                    catch (Exception e) { shareText(data.optString("text", "")); }
                    break;
                }
                case "share_text": shareText(data.optString("text", "")); break;
                case "set_alarm": {
                    Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM);
                    intent.putExtra(AlarmClock.EXTRA_HOUR, data.optInt("hour", 7));
                    intent.putExtra(AlarmClock.EXTRA_MINUTES, data.optInt("minute", 0));
                    intent.putExtra(AlarmClock.EXTRA_MESSAGE, data.optString("label", "Jarvis alarm"));
                    intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                    startActivity(intent); break;
                }
                case "set_timer": {
                    Intent intent = new Intent(AlarmClock.ACTION_SET_TIMER);
                    intent.putExtra(AlarmClock.EXTRA_LENGTH, data.optInt("seconds", 60));
                    intent.putExtra(AlarmClock.EXTRA_MESSAGE, data.optString("label", "Jarvis timer"));
                    intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false);
                    startActivity(intent); break;
                }
                case "flashlight": setFlashlight(data.optBoolean("enabled", true)); break;
                case "volume": setVolume(data.optString("value", "up")); break;
                case "brightness": setBrightness(data.optString("value", "up")); break;
                case "calendar_insert": {
                    Intent intent = new Intent(Intent.ACTION_INSERT)
                            .setData(CalendarContract.Events.CONTENT_URI)
                            .putExtra(CalendarContract.Events.TITLE, data.optString("title", "Jarvis event"));
                    startActivity(intent); break;
                }
                case "read_screen": {
                    JarvisAccessibilityService service = JarvisAccessibilityService.instance;
                    pilotToast(service == null
                            ? "Accessibility is off. Enable Jarvis Pilot in Android Settings."
                            : service.readScreenText());
                    break;
                }
                case "pilot_click": {
                    JarvisAccessibilityService service = JarvisAccessibilityService.instance;
                    boolean ok = service != null && service.clickByText(data.optString("text", ""));
                    if (!ok && service != null && !JarvisAccessibilityService.stopped) {
                        // Recovery from wrong/off-screen state: scroll once, retry once.
                        service.scroll("down");
                        try { Thread.sleep(450); } catch (Exception ignored) { }
                        ok = service.clickByText(data.optString("text", ""));
                    }
                    pilotToast(ok ? "Clicked." : "Could not click that after one recovery scroll. Current screen may be different; ask me to read screen.");
                    break;
                }
                case "pilot_type": {
                    String text = data.optString("text", "");
                    if (JarvisAccessibilityService.looksSecret(text)) {
                        pilotToast("Pilot never types passwords, OTPs, PINs, or codes.");
                        break;
                    }
                    JarvisAccessibilityService service = JarvisAccessibilityService.instance;
                    boolean ok = service != null && service.typeIntoFocused(text);
                    pilotToast(ok ? "Typed." : "Could not type. Tap a text field first and check Accessibility is on.");
                    break;
                }
                case "pilot_scroll": {
                    JarvisAccessibilityService service = JarvisAccessibilityService.instance;
                    boolean ok = service != null && service.scroll(data.optString("direction", "down"));
                    pilotToast(ok ? "Scrolled." : "Could not scroll. Check Accessibility is on.");
                    break;
                }
                case "pilot_global": {
                    JarvisAccessibilityService service = JarvisAccessibilityService.instance;
                    boolean ok = service != null && service.global(data.optString("action", "back"));
                    pilotToast(ok ? "Done." : "Could not do that. Check Accessibility is on.");
                    break;
                }
                case "pilot_stop":
                    JarvisAccessibilityService.stopPilot();
                    pilotToast("Pilot stopped.");
                    break;
                case "show_overlay": {
                    if (!JarvisOverlayService.canDraw(this)) {
                        pilotToast("Overlay needs draw over apps permission.");
                        break;
                    }
                    startService(new Intent(this, JarvisOverlayService.class));
                    webView.postDelayed(() -> {
                        if (JarvisOverlayService.instance != null) {
                            JarvisOverlayService.instance.show(data.optString("text", "Jarvis Pilot"),
                                    data.optInt("x", -1), data.optInt("y", -1));
                        }
                    }, 250);
                    break;
                }
                case "hide_overlay":
                    if (JarvisOverlayService.instance != null) JarvisOverlayService.instance.hide();
                    stopService(new Intent(this, JarvisOverlayService.class));
                    break;
                case "teach_mode":
                    JarvisAccessibilityService.teachMode = data.optBoolean("enabled", true);
                    pilotToast(JarvisAccessibilityService.teachMode ? "Teach mode on." : "Teach mode off.");
                    break;
                case "screen_capture":
                    captureScreenFrame();
                    break;
                default:
                    pilotToast("That phone action is not allowed.");
            }
        } catch (Exception e) {
            pilotToast("Phone action failed. The app may not be installed or permission is missing.");
        }
    }

    private void shareText(String text) {
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Share with Jarvis"));
    }

    private void openAppByName(String wanted) {
        String query = (wanted == null ? "" : wanted.trim().toLowerCase(Locale.US));
        if (query.isEmpty()) { pilotToast("Which app should I open?"); return; }
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = getPackageManager().queryIntentActivities(main, 0);
        ResolveInfo best = null;
        for (ResolveInfo info : apps) {
            String label = info.loadLabel(getPackageManager()).toString().toLowerCase(Locale.US);
            String pkg = info.activityInfo.packageName.toLowerCase(Locale.US);
            if (label.equals(query) || pkg.equals(query)) { best = info; break; }
            if (best == null && (label.contains(query) || query.contains(label))) best = info;
        }
        if (best == null) { pilotToast("I could not find that app on this phone."); return; }
        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        launch.setComponent(new ComponentName(best.activityInfo.packageName, best.activityInfo.name));
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(launch);
    }

    private void setFlashlight(boolean enabled) {
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            for (String id : manager.getCameraIdList()) {
                Boolean flash = manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (flash != null && flash) {
                    manager.setTorchMode(id, enabled);
                    pilotToast(enabled ? "Flashlight on." : "Flashlight off.");
                    return;
                }
            }
            pilotToast("No flashlight found on this phone.");
        } catch (CameraAccessException e) {
            pilotToast("Flashlight is busy or unavailable.");
        }
    }

    private void setVolume(String value) {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int next = current;
        if ("up".equals(value)) next = Math.min(max, current + 1);
        else if ("down".equals(value)) next = Math.max(0, current - 1);
        else if ("mute".equals(value)) next = 0;
        else if ("unmute".equals(value)) next = Math.max(1, max / 2);
        else {
            try { next = Math.round(max * Integer.parseInt(value.replace("%", "")) / 100f); }
            catch (Exception ignored) { }
        }
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, AudioManager.FLAG_SHOW_UI);
    }

    private void setBrightness(String value) {
        if (!Settings.System.canWrite(this)) {
            pilotToast("Brightness needs Android modify-settings permission. Opening settings.");
            Intent intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            return;
        }
        try {
            int current = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, 128);
            int next = current;
            if ("up".equals(value)) next = Math.min(255, current + 32);
            else if ("down".equals(value)) next = Math.max(10, current - 32);
            else next = Math.round(255 * Integer.parseInt(value.replace("%", "")) / 100f);
            Settings.System.putInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, Math.max(10, Math.min(255, next)));
            pilotToast("Brightness updated.");
        } catch (Exception e) {
            pilotToast("Brightness could not be changed.");
        }
    }


    private void captureScreenFrame() {
        if (mediaProjection == null) {
            pilotToast("Screen capture permission needed first.");
            return;
        }
        try {
            int width = getResources().getDisplayMetrics().widthPixels;
            int height = getResources().getDisplayMetrics().heightPixels;
            int density = getResources().getDisplayMetrics().densityDpi;
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
            virtualDisplay = mediaProjection.createVirtualDisplay("JarvisPilot", width, height,
                    density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(), null, null);
            webView.postDelayed(() -> {
                try {
                    Image image = imageReader.acquireLatestImage();
                    if (image == null) { pilotToast("Screen capture frame was empty."); return; }
                    int w = image.getWidth(), h = image.getHeight();
                    image.close();
                    logPilot("screen_capture_frame");
                    pilotToast("Screen frame captured in memory: " + w + "x" + h
                            + ". Not stored. Accessibility text remains the private read route.");
                } catch (Exception e) {
                    pilotToast("Screen capture failed on this device.");
                } finally {
                    if (virtualDisplay != null) virtualDisplay.release();
                    if (imageReader != null) imageReader.close();
                    virtualDisplay = null; imageReader = null;
                }
            }, 700);
        } catch (Exception e) {
            pilotToast("Screen capture is blocked on this device or Android version.");
        }
    }

    private void startListeningOnMainThread() {
        if (PilotSessionService.micMuted) {
            sendSpeechError("Mic is muted. Tap Unmute mic first.");
            return;
        }
        if (listening) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            sendSpeechError("Speech recognition is not available on this device.");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
            pendingListenAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},
                    SPEECH_PERMISSION_REQUEST_CODE);
            return;
        }
        startRecognizer();
    }

    private void startRecognizer() {
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override
                    public void onReadyForSpeech(Bundle params) {
                    }

                    @Override
                    public void onBeginningOfSpeech() {
                    }

                    @Override
                    public void onRmsChanged(float rmsdB) {
                    }

                    @Override
                    public void onBufferReceived(byte[] buffer) {
                    }

                    @Override
                    public void onEndOfSpeech() {
                        listening = false;
                    }

                    @Override
                    public void onError(int error) {
                        listening = false;
                        sendSpeechError(errorMessageFor(error));
                    }

                    @Override
                    public void onResults(Bundle results) {
                        listening = false;
                        ArrayList<String> matches =
                                results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            sendSpeechResult(matches.get(0));
                        } else {
                            sendSpeechError("I couldn't hear that clearly — please try again.");
                        }
                    }

                    @Override
                    public void onPartialResults(Bundle partialResults) {
                        ArrayList<String> matches = partialResults.getStringArrayList(
                                SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            sendSpeechPartial(matches.get(0));
                        }
                    }

                    @Override
                    public void onEvent(int eventType, Bundle params) {
                    }
                });
            }
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, pendingListenLang);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, pendingListenLang);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            listening = true;
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            listening = false;
            sendSpeechError("Voice input failed to start. Please try again.");
        }
    }

    private String errorMessageFor(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
                return "I couldn't hear that clearly — please try again, a little louder.";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "I didn't hear anything — tap the mic and speak.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "Speech recognition needs an internet connection — please check yours and try again.";
            case SpeechRecognizer.ERROR_AUDIO:
                return "There was a problem with the microphone — please try again.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "Microphone permission is needed for voice input — please allow it and try again.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "Voice input is busy — please wait a moment and try again.";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
                return "That speech language is not supported on this device. Try English (India).";
            case SpeechRecognizer.ERROR_CLIENT:
            default:
                return "Voice input stopped — please tap the mic and try again.";
        }
    }

    private void sendSpeechResult(String transcript) {
        runOnUiThread(() -> webView.evaluateJavascript(
                "window.onAndroidSpeechResult(" + JSONObject.quote(transcript) + ")",
                null));
    }

    private void sendSpeechPartial(String transcript) {
        runOnUiThread(() -> webView.evaluateJavascript(
                "window.onAndroidSpeechPartial && window.onAndroidSpeechPartial("
                        + JSONObject.quote(transcript) + ")",
                null));
    }

    private void sendSpeechError(String message) {
        runOnUiThread(() -> webView.evaluateJavascript(
                "window.onAndroidSpeechError(" + JSONObject.quote(message) + ")",
                null));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SCREEN_CAPTURE_REQUEST_CODE) {
            if (resultCode == RESULT_OK && data != null) {
                MediaProjectionManager manager = (MediaProjectionManager)
                        getSystemService(MEDIA_PROJECTION_SERVICE);
                mediaProjection = manager.getMediaProjection(resultCode, data);
                logPilot("screen_capture_allowed");
                pilotToast("Screen capture allowed for this session. Capture is in memory only, not stored.");
            } else {
                pilotToast("Screen capture was not allowed.");
            }
            return;
        }
        if (requestCode == FILE_CHOOSER_REQUEST_CODE && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    private void loadJarvis(String url) {
        trustedPage = isTrustedUrl(url);
        setupView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        webView.loadUrl(url);
    }

    private void showSetup() {
        webView.setVisibility(View.GONE);
        setupView.setVisibility(View.VISIBLE);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        urlInput.setText(prefs.getString(KEY_URL, DEFAULT_URL));
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(Menu.NONE, 2, Menu.NONE, "Reload Jarvis");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 2) {
            webView.reload();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        if (webView.getVisibility() == View.VISIBLE && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (speechRecognizer != null) {
            try {
                speechRecognizer.destroy();
            } catch (Exception ignored) {
            }
            speechRecognizer = null;
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
            ttsReady = false;
        }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == SPEECH_PERMISSION_REQUEST_CODE) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (pendingListenAfterPermission) {
                pendingListenAfterPermission = false;
                if (granted) {
                    startRecognizer();
                } else {
                    sendSpeechError("Microphone permission is needed for voice input — please allow it and try again.");
                }
            }
            return;
        }
        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean denied = false;
            for (int r : grantResults) {
                if (r != PackageManager.PERMISSION_GRANTED) denied = true;
            }
            if (denied) {
                Toast.makeText(this,
                        "Mic/camera permission denied — voice input may not work.",
                        Toast.LENGTH_LONG).show();
            }
        }
    }
}
