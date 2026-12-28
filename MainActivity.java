package com.gm.zero;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.ArrayList;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle state) {
        registerPlugin(Voice.class);
        super.onCreate(state);
    }

    @CapacitorPlugin(name = "ZeroVoice", permissions = {
        @Permission(alias = "mic", strings = { Manifest.permission.RECORD_AUDIO })
    })
    public static class Voice extends Plugin {
        private TextToSpeech tts;
        private boolean ready;
        private SpeechRecognizer ears;
        private PluginCall waiting;
        private String wanted = "";

        @Override
        public void load() {
            tts = new TextToSpeech(getContext(), status -> {
                ready = status == TextToSpeech.SUCCESS;
                if (ready && !apply(wanted)) useLocalVoice();
            });
        }

        // Online voices wait for the network, so switch to one stored on the phone if there is one.
        private void useLocalVoice() {
            try {
                android.speech.tts.Voice now = tts.getVoice();
                if (now == null || !now.isNetworkConnectionRequired()) return;
                android.speech.tts.Voice best = null;
                for (android.speech.tts.Voice v : tts.getVoices()) {
                    if (v.isNetworkConnectionRequired()) continue;
                    if (v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                    if (!v.getLocale().getLanguage().equals(now.getLocale().getLanguage())) continue;
                    if (best == null || v.getLocale().equals(now.getLocale())) best = v;
                }
                if (best != null) tts.setVoice(best);
            } catch (RuntimeException e) {
                // Some speech engines cannot list voices; keep the current one.
            }
        }

        private boolean apply(String id) {
            try {
                for (android.speech.tts.Voice v : tts.getVoices()) {
                    if (v.getName().equals(id)) return tts.setVoice(v) == TextToSpeech.SUCCESS;
                }
            } catch (RuntimeException e) {
                return false;
            }
            return false;
        }

        @PluginMethod
        public void voices(PluginCall call) {
            if (!ready) {
                call.reject("Voice not ready");
                return;
            }
            com.getcapacitor.JSArray list = new com.getcapacitor.JSArray();
            try {
                for (android.speech.tts.Voice v : tts.getVoices()) {
                    String country = v.getLocale().getCountry();
                    if (!v.getLocale().getLanguage().startsWith("en")) continue;
                    if (!country.startsWith("US") && !country.startsWith("GB")) continue;
                    if (v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                    JSObject item = new JSObject();
                    item.put("id", v.getName());
                    item.put("accent", country.startsWith("GB") ? "British" : "American");
                    item.put("online", v.isNetworkConnectionRequired());
                    list.put(item);
                }
            } catch (RuntimeException e) {
                call.reject("This phone cannot list voices");
                return;
            }
            JSObject out = new JSObject();
            out.put("voices", list);
            call.resolve(out);
        }

        @PluginMethod
        public void choose(PluginCall call) {
            wanted = call.getString("id", "");
            if (ready) apply(wanted);
            call.resolve();
        }

        @PluginMethod
        public void listen(PluginCall call) {
            if (getPermissionState("mic") != PermissionState.GRANTED) {
                requestPermissionForAlias("mic", call, "micAnswered");
                return;
            }
            start(call);
        }

        @PermissionCallback
        private void micAnswered(PluginCall call) {
            if (getPermissionState("mic") == PermissionState.GRANTED) start(call);
            else call.reject("Microphone not allowed");
        }

        private void start(PluginCall call) {
            getActivity().runOnUiThread(() -> {
                if (tts != null) tts.stop();
                if (!SpeechRecognizer.isRecognitionAvailable(getContext())) {
                    call.reject("No speech service on this phone");
                    return;
                }
                release();
                waiting = call;
                ears = SpeechRecognizer.createSpeechRecognizer(getContext());
                ears.setRecognitionListener(new RecognitionListener() {
                    public void onResults(Bundle results) {
                        ArrayList<String> words = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        answer(words == null || words.isEmpty() ? "" : words.get(0));
                    }
                    public void onError(int code) {
                        if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                            answer("");
                        } else if (waiting != null) {
                            waiting.reject("speech error " + code);
                            waiting = null;
                        }
                    }
                    public void onReadyForSpeech(Bundle b) {}
                    public void onBeginningOfSpeech() {}
                    public void onRmsChanged(float level) {}
                    public void onBufferReceived(byte[] buffer) {}
                    public void onEndOfSpeech() {}
                    public void onPartialResults(Bundle b) {}
                    public void onEvent(int type, Bundle b) {}
                });
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                ears.startListening(i);
            });
        }

        private void answer(String text) {
            if (waiting == null) return;
            JSObject out = new JSObject();
            out.put("text", text);
            waiting.resolve(out);
            waiting = null;
        }

        private void release() {
            if (ears != null) ears.destroy();
            ears = null;
        }

        @PluginMethod
        public void speak(PluginCall call) {
            if (!ready) {
                call.reject("Voice not ready");
                return;
            }
            int mode = TextToSpeech.QUEUE_FLUSH;
            int n = 0;
            for (String part : call.getString("text", "").split("(?<=[.!?])\\s+")) {
                tts.speak(part, mode, null, "zero" + n++);
                mode = TextToSpeech.QUEUE_ADD;
            }
            call.resolve();
        }

        @Override
        protected void handleOnDestroy() {
            release();
            if (tts != null) tts.shutdown();
        }
    }
}
