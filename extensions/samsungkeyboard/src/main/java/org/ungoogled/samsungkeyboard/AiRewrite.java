package org.ungoogled.samsungkeyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.inputmethodservice.InputMethodService;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gemini API text rewrite helper for Samsung Keyboard (Morphe patch extension).
 * Uses only Android framework classes and standard Java networking to avoid extra dependencies.
 */
public final class AiRewrite {
    private static final String PREFS_NAME = "rocket_ai_rewrite";
    private static final String KEY_API_KEY = "gemini_api_key";
    private static final String KEY_MODEL = "gemini_model";
    private static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final int MAX_CONTEXT_CHARS = 4000;

    private static volatile String defaultApiKey = "";
    private static volatile String defaultModel = DEFAULT_MODEL;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final String API_KEY_URL = "https://aistudio.google.com/apikey";

    private static final String CORRECT_PROMPT =
        "Corrige únicamente la ortografía, acentuación y gramática del siguiente texto. "
            + "Mantén el idioma original y el mismo significado. "
            + "Responde solo con el texto corregido, sin explicaciones ni comillas:\n\n";

    private AiRewrite() {}

    public static boolean handleBeeItem(Object beeItem) {
        try {
            Object bee = fieldValue(beeItem, "bee");
            if (bee == null) return false;
            Object id = callNoArg(bee, "getBeeId");
            if (!"ai_writing".equals(id)) return false;
            InputMethodService service = findService(beeItem, 3);
            if (service == null) service = findService(bee, 3);
            if (service == null) return false;
            InputConnection ic = service.getCurrentInputConnection();
            if (ic == null) return false;
            correctSelectedText(service, ic);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Object fieldValue(Object o, String name) {
        Class<?> c = o.getClass();
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (Throwable ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    private static Object callNoArg(Object o, String name) {
        try {
            java.lang.reflect.Method m = o.getClass().getMethod(name);
            return m.invoke(o);
        } catch (Throwable t) {
            return null;
        }
    }

    private static InputMethodService findService(Object o, int depth) {
        if (o == null || depth < 0) return null;
        if (o instanceof InputMethodService) return (InputMethodService) o;
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(o);
                    if (v == null) continue;
                    if (v instanceof InputMethodService) return (InputMethodService) v;
                    Object lazy = callNoArg(v, "getValue");
                    if (lazy instanceof InputMethodService) return (InputMethodService) lazy;
                    if (depth > 0 && (f.getName().equals("service") || f.getName().equals("bee"))) {
                        InputMethodService s = findService(v, depth - 1);
                        if (s != null) return s;
                    }
                } catch (Throwable ignored) {
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    /**
     * Called by the Morphe patch if an API key / model were supplied at patch time.
     */
    public static void configure(String apiKey, String model) {
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            defaultApiKey = apiKey.trim();
        }
        if (model != null && !model.trim().isEmpty()) {
            defaultModel = model.trim();
        }
    }

    public static String getApiKey(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY_API_KEY, "");
        return (saved != null && !saved.trim().isEmpty()) ? saved.trim() : defaultApiKey;
    }

    public static String getModel(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY_MODEL, "");
        return (saved != null && !saved.trim().isEmpty()) ? saved.trim() : defaultModel;
    }

    public static void saveApiKey(Context context, String apiKey) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_API_KEY, apiKey == null ? "" : apiKey.trim()).apply();
    }

    private static final String AI_BUTTON_TAG = "rocket_ai_btn";

    /**
     * Inserts the visible "IA" button into the Samsung Keyboard top toolbar view hierarchy.
     * Safe to call repeatedly from HoneyBoardService.onStartInputViewInternal: avoids duplicates
     * by checking AI_BUTTON_TAG.
     */
    public static void attachToInputView(final Context context, final View rootView, final InputConnection ic) {
        if (context == null || rootView == null || ic == null) return;
        MAIN_HANDLER.post(() -> {
            try {
                if (rootView.findViewWithTag(AI_BUTTON_TAG) != null) return;
                if (!(rootView instanceof ViewGroup)) return;

                ViewGroup root = (ViewGroup) rootView;
                ViewGroup targetBar = findTopBarContainer(root);
                if (targetBar == null) {
                    targetBar = root;
                }

                TextView btn = new TextView(context);
                btn.setTag(AI_BUTTON_TAG);
                btn.setText("IA");
                btn.setTextColor(Color.WHITE);
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                btn.setTypeface(null, android.graphics.Typeface.BOLD);
                btn.setGravity(Gravity.CENTER);
                btn.setContentDescription("Corregir texto seleccionado con IA (Gemini)");

                float density = context.getResources().getDisplayMetrics().density;
                int padH = (int) (10 * density);
                int padV = (int) (4 * density);
                btn.setPadding(padH, padV, padH, padV);

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xFF3E91FF);
                bg.setCornerRadius(14 * density);
                btn.setBackground(bg);

                btn.setOnClickListener(v -> correctSelectedText(context, ic));
                btn.setOnLongClickListener(v -> {
                    showApiKeyDialog(context);
                    return true;
                });

                if (targetBar instanceof LinearLayout) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    );
                    lp.gravity = Gravity.CENTER_VERTICAL;
                    int margin = (int) (4 * density);
                    lp.setMargins(margin, margin, margin, margin);
                    targetBar.addView(btn, lp);
                } else {
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.END
                    );
                    int margin = (int) (6 * density);
                    lp.setMargins(margin, margin, margin, margin);
                    targetBar.addView(btn, lp);
                }
            } catch (Throwable ignored) {
                // Never crash the keyboard if a layout variant cannot accept the button.
            }
        });
    }

    private static ViewGroup findTopBarContainer(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof LinearLayout) {
                LinearLayout ll = (LinearLayout) child;
                if (ll.getOrientation() == LinearLayout.HORIZONTAL && ll.getChildCount() >= 2) {
                    return ll;
                }
            }
            if (child instanceof ViewGroup) {
                ViewGroup nested = findTopBarContainer((ViewGroup) child);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    /**
     * Single-tap entry point: directly corrects the currently selected text using Gemini.
     * If no API key is configured, opens the API key dialog with a link to Google AI Studio.
     */
    private static InputConnection resolveIc(Context context, InputConnection captured) {
        try {
            if (context instanceof InputMethodService) {
                InputConnection cur = ((InputMethodService) context).getCurrentInputConnection();
                if (cur != null) return cur;
            }
        } catch (Throwable ignored) {}
        return captured;
    }

    public static void correctSelectedText(final Context context, final InputConnection capturedIc) {
        if (context == null) return;
        try {
            InputConnection ic = resolveIc(context, capturedIc);
            if (ic == null) { toast(context, "Sin conexi\u00f3n de entrada"); return; }
            correctSelectedTextInternal(context, ic);
        } catch (Throwable t) {
            toast(context, "IA: error (teclado intacto)");
        }
    }

    private static void correctSelectedTextInternal(final Context context, final InputConnection ic) {
        String apiKey = getApiKey(context);
        if (apiKey.isEmpty()) {
            showApiKeyDialog(context);
            return;
        }
        final CharSequence selected = ic.getSelectedText(0);
        if (selected == null || selected.toString().trim().isEmpty()) {
            toast(context, "Selecciona el texto que quieres corregir");
            return;
        }
        rewrite(context, ic, CORRECT_PROMPT);
    }

    /**
     * Prompts the user to enter or update their free Google AI Studio Gemini API key,
     * including a clickable link to where they can obtain one.
     */
    public static void showApiKeyDialog(final Context context) {
        MAIN_HANDLER.post(() -> {
            try {
                if (!(context instanceof InputMethodService)) {
                    toast(context, "Obt\u00e9n tu clave en: " + API_KEY_URL);
                    return;
                }
                InputMethodService ime = (InputMethodService) context;
                if (ime.getWindow() == null || ime.getWindow().getDecorView() == null) {
                    toast(context, "Obt\u00e9n tu clave en: " + API_KEY_URL);
                    return;
                }
                ViewGroup decor = (ViewGroup) ime.getWindow().getDecorView();
                if (decor.findViewWithTag("rocket_ai_key_panel") != null) return;

                float d = context.getResources().getDisplayMetrics().density;
                LinearLayout panel = new LinearLayout(context);
                panel.setTag("rocket_ai_key_panel");
                panel.setOrientation(LinearLayout.VERTICAL);
                panel.setPadding((int)(16*d), (int)(16*d), (int)(16*d), (int)(16*d));
                panel.setBackgroundColor(0xFF202124);

                TextView title = new TextView(context);
                title.setText("Clave IA (runtime, nunca en el APK):\nGemini: AI Studio | Groq: console.groq.com/keys | OpenRouter: openrouter.ai/keys");
                title.setTextColor(Color.WHITE);
                panel.addView(title);

                final EditText input = new EditText(context);
                input.setHint("AIza...");
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                String current = getApiKey(context);
                if (!current.isEmpty()) input.setText(current);
                panel.addView(input);

                LinearLayout row = new LinearLayout(context);
                TextView save = new TextView(context);
                save.setText("Guardar");
                save.setTextColor(Color.WHITE);
                save.setPadding((int)(12*d), (int)(8*d), (int)(12*d), (int)(8*d));
                save.setOnClickListener(v -> {
                    saveApiKey(context, input.getText().toString());
                    decor.removeView(panel);
                    toast(context, "API Key guardada");
                });
                TextView open = new TextView(context);
                open.setText("Abrir link");
                open.setTextColor(Color.WHITE);
                open.setPadding((int)(12*d), (int)(8*d), (int)(12*d), (int)(8*d));
                open.setOnClickListener(v -> {
                    try {
                        android.content.Intent intent = new android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(API_KEY_URL));
                        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(intent);
                    } catch (Exception e) {
                        toast(context, API_KEY_URL);
                    }
                    decor.removeView(panel);
                });
                TextView cancel = new TextView(context);
                cancel.setText("Cerrar");
                cancel.setTextColor(Color.WHITE);
                cancel.setPadding((int)(12*d), (int)(8*d), (int)(12*d), (int)(8*d));
                cancel.setOnClickListener(v -> decor.removeView(panel));
                row.addView(save); row.addView(open); row.addView(cancel);
                panel.addView(row);

                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
                decor.addView(panel, lp);
            } catch (Throwable t) {
                toast(context, "No se pudo abrir el ajuste de clave");
            }
        });
    }

    /**
     * Rewrites the currently selected text (or the full field text around the cursor).
     */
    public static void rewrite(final Context context, final InputConnection capturedIc, final String promptPrefix) {
        if (context == null) return;
        final InputConnection ic = resolveIc(context, capturedIc);
        if (ic == null) return;
        final String apiKey = getApiKey(context);
        if (apiKey.isEmpty()) {
            toast(context, "Configura tu API Key de Gemini");
            showApiKeyDialog(context);
            return;
        }

        final CharSequence selected = ic.getSelectedText(0);
        final boolean hasSelection = selected != null && selected.length() > 0;

        final CharSequence before;
        final CharSequence after;
        final String original;
        if (hasSelection) {
            before = "";
            after = "";
            original = selected.toString();
        } else {
            CharSequence b = ic.getTextBeforeCursor(MAX_CONTEXT_CHARS, 0);
            CharSequence a = ic.getTextAfterCursor(MAX_CONTEXT_CHARS, 0);
            before = b != null ? b : "";
            after = a != null ? a : "";
            original = before.toString() + after.toString();
        }

        if (original.trim().isEmpty()) {
            toast(context, "Escribe o selecciona texto primero");
            return;
        }

        final String model = getModel(context);
        toast(context, "Reescribiendo con Gemini...");

        EXECUTOR.execute(() -> {
            try {
                String rewritten = callChat(apiKey, model, promptPrefix + original);
                if (rewritten == null || rewritten.trim().isEmpty()) {
                    toast(context, "Gemini devolvió una respuesta vacía");
                    return;
                }
                final String result = rewritten.trim();
                MAIN_HANDLER.post(() -> {
                    ic.beginBatchEdit();
                    try {
                        if (!hasSelection) {
                            ic.deleteSurroundingText(before.length(), after.length());
                        }
                        ic.commitText(result, 1);
                    } finally {
                        ic.endBatchEdit();
                    }
                });
            } catch (Exception e) {
                String msg = e.getMessage();
                toast(context, "Error IA: " + (msg != null ? msg : e.getClass().getSimpleName()));
            }
        });
    }

    private static String callChat(String apiKey, String model, String prompt) throws Exception {
        // Provider by key prefix (all free tiers, all rate-limited per project):
        //  gsk_...    -> Groq          (openai/gpt-oss-20b on free plan)
        //  sk-or-...  -> OpenRouter    (openrouter/free auto-router)
        //  otherwise  -> Gemini        (configured model, default gemini-3.5-flash-lite)
        if (apiKey.startsWith("gsk_")) {
            return callOpenAiCompatible(
                "https://api.groq.com/openai/v1/chat/completions",
                apiKey, "openai/gpt-oss-20b", prompt, null);
        }
        if (apiKey.startsWith("sk-or-")) {
            return callOpenAiCompatible(
                "https://openrouter.net/api/v1/chat/completions",
                apiKey, "openrouter/free", prompt, "https://github.com/Rocket-Space/rocket-morphe-patches");
        }
        return callGemini(apiKey, model, prompt);
    }

    private static String callOpenAiCompatible(String urlStr, String apiKey, String model,
                                               String prompt, String referer) throws Exception {
        URL url = new URL(urlStr);
        JSONObject system = new JSONObject().put("role", "system")
            .put("content", "Eres un corrector de textos. Respondes solo con el texto corregido.");
        JSONObject user = new JSONObject().put("role", "user").put("content", prompt);
        JSONArray messages = new JSONArray().put(system).put(user);
        JSONObject body = new JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        if (referer != null) conn.setRequestProperty("HTTP-Referer", referer);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) { os.write(payload); }
        int code = conn.getResponseCode();
        InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String response = readStream(stream);
        conn.disconnect();
        if (code < 200 || code >= 300) throw new RuntimeException("HTTP " + code);
        JSONObject json = new JSONObject(response);
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        if (message == null) return "";
        return message.optString("content", "");
    }

    private static String callGemini(String apiKey, String model, String prompt) throws Exception {
        String encodedModel = URLEncoder.encode(model, "UTF-8");
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/"
            + encodedModel + ":generateContent");

        JSONObject textPart = new JSONObject().put("text", prompt);
        JSONArray parts = new JSONArray().put(textPart);
        JSONObject content = new JSONObject().put("parts", parts);
        JSONArray contents = new JSONArray().put(content);
        JSONObject body = new JSONObject().put("contents", contents);

        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        conn.setRequestProperty("x-goog-api-key", apiKey);

        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload);
        }

        int code = conn.getResponseCode();
        InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String response = readStream(stream);
        conn.disconnect();

        if (code < 200 || code >= 300) {
            throw new RuntimeException("HTTP " + code);
        }

        JSONObject json = new JSONObject(response);
        JSONArray candidates = json.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            return "";
        }
        JSONObject first = candidates.getJSONObject(0);
        JSONObject respContent = first.optJSONObject("content");
        if (respContent == null) return "";
        JSONArray respParts = respContent.optJSONArray("parts");
        if (respParts == null || respParts.length() == 0) return "";
        return respParts.getJSONObject(0).optString("text", "");
    }

    private static String readStream(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }


    private static void toast(final Context context, final String message) {
        MAIN_HANDLER.post(() -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show());
    }
}
