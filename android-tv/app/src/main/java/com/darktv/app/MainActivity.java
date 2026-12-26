package com.darktv.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import androidx.media3.ui.PlayerView;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.net.NetworkInterface;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/*
 * DarkTV — casca Android TV que carrega exatamente o mesmo
 * app web usado no .ipk da LG (assets/www).
 *
 * Usa Activity pura (sem AppCompat) para não depender de tema
 * AppCompat, e carrega via file:// para o app ter o mesmo
 * comportamento de origem que tem no webOS (sem bloqueio CORS /
 * conteúdo misto ao falar com servidores Xtream em http).
 */
public class MainActivity extends Activity {

    private WebView webView;
    private PlayerView nativePlayerView;
    private NativePlayerController nativePlayer;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN |
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );

        setContentView(R.layout.activity_main);

        nativePlayerView = findViewById(R.id.native_player_view);
        webView = findViewById(R.id.webview);

        webView.setBackgroundColor(Color.TRANSPARENT);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);

        nativePlayer = new NativePlayerController(
            this,
            nativePlayerView,
            webView
        );

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        // Mesma origem "local" do webOS: permite chamar servidores Xtream
        // http/https sem CORS bloquear.
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);

                /*
                 * DARKTV_ANDROID_GLOBAL_FIT_V2
                 *
                 * Aplica o ajuste de safe area apenas no APK Android TV.
                 * O mesmo HTML/CSS continua sendo usado, mas o webOS não
                 * recebe esta classe e permanece com o layout atual.
                 */
                view.evaluateJavascript(
                    "(function(){try{" +
                    "document.documentElement.classList.add('android-tv-fit');" +
                    "}catch(e){}})();",
                    null
                );
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        webView.addJavascriptInterface(new Bridge(), "AndroidTV");

        webView.loadUrl("file:///android_asset/www/index.html");
        webView.requestFocus();
    }

    /* Ponte JS -> Android (window.AndroidTV.exit()). */
    private class Bridge {
        @JavascriptInterface
        public String getDeviceId() {
            return resolveDeviceId();
        }

        @JavascriptInterface
        public void exit() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    finishAndRemoveTask();
                }
            });
        }

        @JavascriptInterface
        public boolean nativePlayerAvailable() {
            return true;
        }

        @JavascriptInterface
        public void nativePlay(
            String url,
            String title,
            double resumeSeconds,
            String kind,
            String profile
        ) {
            if (nativePlayer == null) return;

            runOnUiThread(() ->
                nativePlayer.play(
                    url,
                    title,
                    resumeSeconds,
                    kind,
                    profile
                )
            );
        }

        @JavascriptInterface
        public void nativeStop() {
            if (nativePlayer == null) return;
            runOnUiThread(() -> nativePlayer.stop());
        }

        @JavascriptInterface
        public void nativeToggle() {
            if (nativePlayer == null) return;
            runOnUiThread(() -> nativePlayer.toggle());
        }

        @JavascriptInterface
        public void nativeSeekBy(double seconds) {
            if (nativePlayer == null) return;
            runOnUiThread(() -> nativePlayer.seekBy(seconds));
        }

        @JavascriptInterface
        public void nativeSeekTo(double seconds) {
            if (nativePlayer == null) return;
            runOnUiThread(() -> nativePlayer.seekTo(seconds));
        }

        @JavascriptInterface
        public double nativePosition() {
            return nativePlayer != null
                ? nativePlayer.getPositionSeconds()
                : 0.0;
        }

        @JavascriptInterface
        public double nativeDuration() {
            return nativePlayer != null
                ? nativePlayer.getDurationSeconds()
                : 0.0;
        }

        @JavascriptInterface
        public boolean nativeIsActive() {
            return nativePlayer != null &&
                nativePlayer.isActive();
        }

        @JavascriptInterface
        public void nativeSetAspect(int mode) {
            if (nativePlayer == null) return;
            runOnUiThread(() -> nativePlayer.setAspect(mode));
        }
    }

    private String resolveDeviceId() {
        /*
         * ERICKTV_STABLE_DEVICE_ID_V78
         *
         * O ID mostrado pelo DarkTV é gravado na primeira execução
         * e nunca mais depende do Wi-Fi/Ethernet estar ligado.
         *
         * Assim:
         * - desligar/ligar a internet não troca o MAC/ID;
         * - reiniciar/desligar a TV Box não troca o MAC/ID;
         * - atualizar o APK mantém o mesmo MAC/ID;
         * - o mesmo hash de liberação continua válido.
         */
        SharedPreferences prefs =
            getSharedPreferences(
                "darktv_identity",
                MODE_PRIVATE
            );

        String saved =
            prefs.getString(
                "stable_device_id",
                ""
            );

        if (
            saved != null &&
            saved.matches(
                "(?i)^[0-9A-F]{2}(:[0-9A-F]{2}){5}$"
            )
        ) {
            return saved.toUpperCase(Locale.US);
        }

        String discovered =
            discoverInitialDeviceId();

        prefs.edit()
            .putString(
                "stable_device_id",
                discovered
            )
            .apply();

        return discovered;
    }

    private String discoverInitialDeviceId() {
        /*
         * Na primeira execução ainda tentamos aproveitar o MAC real
         * que a Box expõe. Depois de salvo, ele não é recalculado.
         */
        try {
            List<NetworkInterface> list =
                Collections.list(
                    NetworkInterface
                        .getNetworkInterfaces()
                );

            for (NetworkInterface nif : list) {
                String name =
                    nif.getName();

                if (
                    !"wlan0".equalsIgnoreCase(name) &&
                    !"eth0".equalsIgnoreCase(name)
                ) {
                    continue;
                }

                byte[] mac =
                    nif.getHardwareAddress();

                if (
                    mac != null &&
                    mac.length >= 6
                ) {
                    return formatDeviceBytes(mac);
                }
            }
        } catch (Exception ignored) {}

        /*
         * Se a rede estiver desligada na primeira execução,
         * deriva um ID estável do ANDROID_ID. Esse valor também
         * é salvo e continua o mesmo quando a rede voltar.
         */
        try {
            String androidId =
                Settings.Secure.getString(
                    getContentResolver(),
                    Settings.Secure.ANDROID_ID
                );

            if (
                androidId == null ||
                androidId.trim().isEmpty()
            ) {
                androidId =
                    "darktv-android-tv";
            }

            MessageDigest digest =
                MessageDigest.getInstance(
                    "SHA-256"
                );

            byte[] bytes =
                digest.digest(
                    androidId.getBytes(
                        "UTF-8"
                    )
                );

            bytes[0] =
                (byte) (
                    (bytes[0] | 0x02) &
                    0xFE
                );

            return formatDeviceBytes(bytes);

        } catch (Exception ignored) {
            return "02:00:00:00:00:01";
        }
    }

    private String formatDeviceBytes(byte[] bytes) {
        StringBuilder out = new StringBuilder();

        for (int i = 0; i < 6 && i < bytes.length; i++) {
            if (i > 0) out.append(":");

            out.append(
                String.format(
                    Locale.US,
                    "%02X",
                    bytes[i] & 0xFF
                )
            );
        }

        return out.toString();
    }

    private void sendKey(int keyCode) {
        if (webView == null) return;
        webView.evaluateJavascript(
            "(function(){" +
            "var e=new KeyboardEvent('keydown',{bubbles:true,cancelable:true});" +
            "try{Object.defineProperty(e,'keyCode',{get:function(){return " + keyCode + ";}});" +
            "Object.defineProperty(e,'which',{get:function(){return " + keyCode + ";}});}catch(x){}" +
            "document.dispatchEvent(e);" +
            "})();",
            null
        );
    }

    private void sendBackToWebApp() {
        Log.d("DarkTVBack", "SEND_BACK chamado; webView=" + (webView != null));
        if (webView == null) return;
        webView.post(() -> webView.evaluateJavascript(
            "(function(){" +
            "try{" +
            "if(typeof window.__darktvAndroidBack==='function'){" +
            "return 'CALLBACK_RESULT:' + window.__darktvAndroidBack();" +
            "}" +
            "document.dispatchEvent(new Event('darktv-native-back'));" +
            "return 'EVENT_DISPATCHED; callback_missing';" +
            "}catch(e){return 'JS_EXCEPTION:' + String(e && e.stack || e);}" +
            "})();",
            value -> Log.d("DarkTVBack", "JS_RESULT=" + value)
        ));
    }
    /*
     * BACK do controle vira o keyCode 461 (BACK do webOS) dentro do app web.
     * Assim o mesmo goBack() do .ipk funciona no Android TV.
     */
    @Override
    public void onBackPressed() {
        /*
         * O próprio JS trata o retorno do player e preserva
         * exatamente a categoria/card de origem.
         * destroyPlayer() chama nativeStop().
         */
        sendBackToWebApp();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        /*
         * Captura BACK diretamente no nível da Activity. O PlayerView/
         * ExoPlayer pode receber foco enquanto o vídeo está aberto;
         * por isso não dependemos de onBackPressed() nem do foco da WebView.
         */
        Log.d("DarkTVBack", "KEY action=" + event.getAction()
            + " code=" + event.getKeyCode()
            + " name=" + KeyEvent.keyCodeToString(event.getKeyCode()));
        if (
            event.getKeyCode() == KeyEvent.KEYCODE_BACK ||
            event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE ||
            event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B
        ) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                sendBackToWebApp();
            }
            return true;
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_MEDIA_PLAY:
                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                    sendKey(13);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                    sendKey(39);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                    sendKey(37);
                    return true;
                case KeyEvent.KEYCODE_MEDIA_STOP:
                    sendKey(413);
                    return true;
                default:
                    break;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        if (nativePlayer != null) {
            nativePlayer.release();
            nativePlayer = null;
        }

        if (webView != null) {
            webView.destroy();
            webView = null;
        }

        super.onDestroy();
    }
}
