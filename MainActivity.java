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

        @Override
        public void load() {
            tts = new TextToSpeech(getContext(), status -> ready = status == TextToSpeech.SUCCESS);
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
            tts.speak(call.getString("text", ""), TextToSpeech.QUEUE_FLUSH, null, "zero");
            call.resolve();
        }

        @Override
        protected void handleOnDestroy() {
            release();
            if (tts != null) tts.shutdown();
        }
    }
}
