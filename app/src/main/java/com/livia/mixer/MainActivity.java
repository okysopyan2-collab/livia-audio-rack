package com.livia.mixer;

import android.annotation.SuppressLint;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.media.audiofx.DynamicsProcessing;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {

    private WebView webView;
    private DynamicsProcessing dynamicsProcessing;
    private AudioManager audioManager;
    private int currentSessionId = 0;
    private boolean isPlayingMedia = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        webView = new WebView(this);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);

        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                request.grant(request.getResources());
            }
        });

        webView.addJavascriptInterface(new MixerBridge(), "AndroidMixer");

        if (audioManager != null) {
            currentSessionId = audioManager.generateAudioSessionId();
        }
        initDynamicsProcessing(currentSessionId);

        java.util.Map<String, String> headers = new java.util.HashMap<>();
        headers.put("Referer", "https://" + getPackageName() + ".app/");
        webView.loadUrl("file:///android_asset/index.html", headers);
    }

    private void initDynamicsProcessing(int sessionId) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;

        try {
            if (dynamicsProcessing != null) {
                dynamicsProcessing.release();
                dynamicsProcessing = null;
            }

            int variant = DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION;
            int channelCount = 2;
            int preEqBands = 0;
            int mbcBands = 0;
            int postEqBands = 5;

            DynamicsProcessing.Config.Builder builder = new DynamicsProcessing.Config.Builder(
                    variant,
                    channelCount,
                    false, preEqBands,
                    false, mbcBands,
                    true, postEqBands,
                    true
            );

            float[] freqs = new float[]{60f, 250f, 1000f, 4000f, 12000f};
            DynamicsProcessing.Eq postEq = new DynamicsProcessing.Eq(true, true, postEqBands);
            for (int i = 0; i < postEqBands; i++) {
                DynamicsProcessing.EqBand band = new DynamicsProcessing.EqBand(true, freqs[i], 0f);
                postEq.setBand(i, band);
            }
            builder.setPostEqAllChannelsTo(postEq);

            DynamicsProcessing.Limiter limiter = new DynamicsProcessing.Limiter(
                    true,
                    true,
                    0,
                    2.0f,
                    80.0f,
                    20.0f,
                    -1.0f,
                    0.0f
            );
            builder.setLimiterAllChannelsTo(limiter);

            dynamicsProcessing = new DynamicsProcessing(0, sessionId, builder.build());
            dynamicsProcessing.setEnabled(true);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void masukModePip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build();
            enterPictureInPictureMode(params);
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);

        if (webView != null) {
            webView.evaluateJavascript(
                    "if(window.onAndroidPipChanged) window.onAndroidPipChanged(" + isInPictureInPictureMode + ");",
                    null
            );
        }

        if (!isInPictureInPictureMode) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (dynamicsProcessing == null) {
                    initDynamicsProcessing(currentSessionId);
                } else if (!dynamicsProcessing.getEnabled()) {
                    dynamicsProcessing.setEnabled(true);
                }
            }
            if (webView != null) {
                webView.onResume();
                webView.resumeTimers();
            }
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (isPlayingMedia) {
            masukModePip();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) {
            return;
        }
    }

    @Override
    protected void onDestroy() {
        if (dynamicsProcessing != null) {
            dynamicsProcessing.release();
            dynamicsProcessing = null;
        }
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private class MixerBridge {
        @JavascriptInterface
        public void enterPip() {
            runOnUiThread(() -> masukModePip());
        }

        @JavascriptInterface
        public void setPlayingState(boolean playing) {
            isPlayingMedia = playing;
        }

        @JavascriptInterface
        public void openYoutube(String queryOrUrl) {
            runOnUiThread(() -> {
                try {
                    String trimmed = (queryOrUrl == null) ? "" : queryOrUrl.trim();
                    Uri uri;
                    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                        uri = Uri.parse(trimmed);
                    } else if (!trimmed.isEmpty()) {
                        uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(trimmed));
                    } else {
                        uri = Uri.parse("https://www.youtube.com");
                    }
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
        }

        @JavascriptInterface
        public void setMasterGain(float linearGain) {
            if (audioManager == null) return;
            int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int targetVol = Math.round(Math.max(0f, Math.min(1f, linearGain)) * maxVol);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);
        }

        @JavascriptInterface
        public void setEqBand(int bandIndex, float gainDb) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dynamicsProcessing != null) {
                try {
                    DynamicsProcessing.EqBand band = dynamicsProcessing.getPostEqBandByChannelIndex(0, bandIndex);
                    band.setGain(gainDb);
                    dynamicsProcessing.setPostEqBandAllChannelsTo(bandIndex, band);
                } catch (Exception ignored) {}
            }
        }

        @JavascriptInterface
        public void setLimiter(boolean enabled, float thresholdDb) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dynamicsProcessing != null) {
                try {
                    DynamicsProcessing.Limiter lim = dynamicsProcessing.getLimiterByChannelIndex(0);
                    lim.setEnabled(enabled);
                    lim.setThreshold(thresholdDb);
                    dynamicsProcessing.setLimiterAllChannelsTo(lim);
                } catch (Exception ignored) {}
            }
        }
    }
}
