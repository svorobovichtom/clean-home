package tv.launcher.preview;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Прототип лаунчера в WebView на весь экран. Кнопки пульта превращаются в клавиши, которых ждёт страница:
 *  стрелки и OK — как есть, Назад — Escape, цветные кнопки — T (тема), W (обои), M (музыка), P (PS5). */
public class Main extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // тема и обои запоминаются в localStorage
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        // Страница рассчитана на 1920×1080 CSS px. Окно — 1920×1080 при плотности 320, без этого WebView
        // берёт свой размер окна в CSS px и сцена выходит не того масштаба.
        s.setUseWideViewPort(true);             // уважать <meta viewport width=1920>
        s.setLoadWithOverviewMode(true);        // и вписать эту ширину в экран
        s.setTextZoom(100);                     // системный размер шрифта не должен раздувать текст
        s.setSupportZoom(false);
        WebView.setWebContentsDebuggingEnabled(true);   // прототип: смотреть страницу через adb forward
        web.setWebViewClient(new WebViewClient());
        web.setFocusable(true);
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
        web.requestFocus();
    }

    private static String keyFor(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: return "ArrowUp";
            case KeyEvent.KEYCODE_DPAD_DOWN: return "ArrowDown";
            case KeyEvent.KEYCODE_DPAD_LEFT: return "ArrowLeft";
            case KeyEvent.KEYCODE_DPAD_RIGHT: return "ArrowRight";
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return "Enter";
            case KeyEvent.KEYCODE_BACK: return "Escape";
            case KeyEvent.KEYCODE_PROG_RED: return "t";
            case KeyEvent.KEYCODE_PROG_GREEN: return "w";
            case KeyEvent.KEYCODE_PROG_YELLOW: return "m";
            case KeyEvent.KEYCODE_PROG_BLUE: return "p";
            default: return null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        String key = keyFor(e.getKeyCode());
        if (key == null) return super.dispatchKeyEvent(e);   // Home, громкость, Источник и прочее — телевизору
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            web.evaluateJavascript("document.dispatchEvent(new KeyboardEvent('keydown',{key:'" + key + "'}))", null);
        }
        return true;
    }
}
