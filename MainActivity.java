package com.gm.zero;

import android.Manifest;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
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
        @Permission(alias = "mic", strings = { Manifest.permission.RECORD_AUDIO }),
        @Permission(alias = "contacts", strings = { Manifest.permission.READ_CONTACTS }),
        @Permission(alias = "phone", strings = { Manifest.permission.CALL_PHONE })
    })
    public static class Voice extends Plugin {
        private TextToSpeech tts;
        private boolean ready;
        private SpeechRecognizer ears;
        private PluginCall waiting;
        private String wanted = "";
        private volatile String lastPart = "";
        private int spoken;
        private boolean keyboardOpen;

        // Android reports whether the keyboard is showing, so the screen never has to guess.
        private void watchKeyboard() {
            android.view.View root = getActivity().getWindow().getDecorView();
            root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
                if (insets == null) return;
                boolean open = insets.isVisible(WindowInsetsCompat.Type.ime());
                if (open == keyboardOpen) return;
                keyboardOpen = open;
                JSObject state = new JSObject();
                state.put("open", open);
                notifyListeners("keyboard", state);
            });
        }

        @Override
        public void load() {
            watchKeyboard();
            tts = new TextToSpeech(getContext(), status -> {
                ready = status == TextToSpeech.SUCCESS;
                if (ready) {
                    watchSpeech();
                    if (!apply(wanted)) useLocalVoice();
                }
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

        // Tells the screen when ZERO really starts and stops talking.
        private void watchSpeech() {
            tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                public void onStart(String id) { talking(true); }
                public void onDone(String id) { if (id.equals(lastPart)) talking(false); }
                public void onError(String id) { if (id.equals(lastPart)) talking(false); }
                @Override
                public void onStop(String id, boolean interrupted) { if (id.equals(lastPart)) talking(false); }
            });
        }

        private void talking(boolean on) {
            JSObject state = new JSObject();
            state.put("on", on);
            notifyListeners("talking", state);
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

        // Closing voice mode must also close the microphone.
        @PluginMethod
        public void stopListening(PluginCall call) {
            getActivity().runOnUiThread(() -> {
                release();
                answer("");
                call.resolve();
            });
        }

        @PluginMethod
        public void find(PluginCall call) {
            if (getPermissionState("contacts") != PermissionState.GRANTED) {
                requestPermissionForAlias("contacts", call, "contactsAnswered");
                return;
            }
            com.getcapacitor.JSArray matches = new com.getcapacitor.JSArray();
            android.net.Uri uri = android.net.Uri.withAppendedPath(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
                android.net.Uri.encode(call.getString("name", "")));
            String[] columns = {
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER };
            try (android.database.Cursor c = getContext().getContentResolver().query(uri, columns, null, null, null)) {
                while (c != null && c.moveToNext() && matches.length() < 5) {
                    JSObject item = new JSObject();
                    item.put("name", c.getString(0));
                    item.put("number", c.getString(1));
                    matches.put(item);
                }
            }
            JSObject out = new JSObject();
            out.put("matches", matches);
            call.resolve(out);
        }

        @PermissionCallback
        private void contactsAnswered(PluginCall call) {
            if (getPermissionState("contacts") == PermissionState.GRANTED) find(call);
            else call.reject("Contacts not allowed");
        }

        @PluginMethod
        public void call(PluginCall call) {
            if (getPermissionState("phone") != PermissionState.GRANTED) {
                requestPermissionForAlias("phone", call, "phoneAnswered");
                return;
            }
            try {
                getActivity().startActivity(new Intent(Intent.ACTION_CALL,
                    android.net.Uri.fromParts("tel", call.getString("number", ""), null)));
                call.resolve();
            } catch (RuntimeException e) {
                call.reject("This phone could not place the call");
            }
        }

        @PermissionCallback
        private void phoneAnswered(PluginCall call) {
            if (getPermissionState("phone") == PermissionState.GRANTED) call(call);
            else call.reject("Phone permission not allowed");
        }

        @PluginMethod
        public void speak(PluginCall call) {
            if (!ready) {
                call.reject("Voice not ready");
                return;
            }
            int mode = call.getBoolean("more", false) ? TextToSpeech.QUEUE_ADD : TextToSpeech.QUEUE_FLUSH;
            
            for (String part : call.getString("text", "").split("(?<=[.!?])\\s+")) {
                lastPart = "zero" + spoken++;
                tts.speak(part, mode, null, lastPart);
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
