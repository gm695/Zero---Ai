package com.gm.zero;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.ArrayList;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle state) {
        registerPlugin(Voice.class);
        super.onCreate(state);
    }

    @CapacitorPlugin(name = "ZeroVoice")
    public static class Voice extends Plugin {
        private TextToSpeech tts;
        private boolean ready;

        @Override
        public void load() {
            tts = new TextToSpeech(getContext(), status -> ready = status == TextToSpeech.SUCCESS);
        }

        @PluginMethod
        public void listen(PluginCall call) {
            if (tts != null) tts.stop();
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to ZERO");
            try {
                startActivityForResult(call, i, "heard");
            } catch (ActivityNotFoundException e) {
                call.reject("No speech service on this phone");
            }
        }

        @ActivityCallback
        private void heard(PluginCall call, ActivityResult result) {
            if (call == null) return;
            String text = "";
            Intent data = result.getData();
            if (data != null) {
                ArrayList<String> words = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (words != null && !words.isEmpty()) text = words.get(0);
            }
            JSObject out = new JSObject();
            out.put("text", text);
            call.resolve(out);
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
            if (tts != null) tts.shutdown();
        }
    }
}
