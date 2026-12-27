package com.kasthuri.jarvis;

import android.app.Service;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.graphics.drawable.GradientDrawable;

/** Optional overlay highlight/annotation. User must grant draw-over-apps. */
public class JarvisOverlayService extends Service {
    public static volatile JarvisOverlayService instance;
    private WindowManager windowManager;
    private View overlayView;
    private TextView labelView;
    private int highlightX = -1, highlightY = -1;
    public static volatile int paletteColor = Color.RED;
    public static void setPalette(String name) {
        if ("cyan".equals(name)) paletteColor = 0xFF22D3EE;
        else if ("gold".equals(name)) paletteColor = 0xFFF5C542;
        else if ("green".equals(name)) paletteColor = 0xFF22C55E;
        else paletteColor = Color.RED;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onCreate() { super.onCreate(); instance = this; }
    @Override public void onDestroy() { hide(); instance = null; super.onDestroy(); }

    public static boolean canDraw(android.content.Context context) {
        return Settings.canDrawOverlays(context);
    }

    public void show(String text, int x, int y) {
        hide();
        highlightX = x; highlightY = y;
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        overlayView = new View(this) {
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (highlightX >= 0 && highlightY >= 0) {
                    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(8f);
                    paint.setColor(paletteColor);
                    canvas.drawCircle(highlightX, highlightY, 90f, paint);
                    paint.setStrokeWidth(3f);
                    canvas.drawCircle(highlightX, highlightY, 112f, paint);
                }
            }
        };
        int type = android.os.Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        windowManager.addView(overlayView, params);
        if (text != null && !text.trim().isEmpty()) {
            labelView = new TextView(this);
            labelView.setText(text);
            labelView.setTextColor(Color.WHITE);
            labelView.setTextSize(17f);
            labelView.setPadding(28, 18, 28, 18);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE6111111);
            bg.setCornerRadius(36f);
            bg.setStroke(3, paletteColor);
            labelView.setBackground(bg);
            labelView.setGravity(Gravity.CENTER);
            WindowManager.LayoutParams labelParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            labelParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            labelParams.y = 140;
            windowManager.addView(labelView, labelParams);
        }
    }

    public void hide() {
        try {
            if (windowManager != null && overlayView != null) windowManager.removeView(overlayView);
            if (windowManager != null && labelView != null) windowManager.removeView(labelView);
        } catch (Exception ignored) { }
        overlayView = null; labelView = null;
    }
}
