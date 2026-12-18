package net.timmcg.couchgoblin.companion;

import android.app.*;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.webkit.*;
import android.widget.*;

import java.io.ByteArrayInputStream;
import java.util.Map;
import java.util.TreeMap;

public final class MainActivity extends Activity {
    private static final int BG = 0xff101113, CARD = 0xff202226, AMBER = 0xffffbd55, MUTED = 0xffbcbec4;
    private SharedPreferences rooms;
    private FrameLayout root;
    private WebView editor;
    private boolean clearing;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        rooms = getSharedPreferences("rooms", MODE_PRIVATE);
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, w) -> {
            v.setPadding(w.getSystemWindowInsetLeft(), w.getSystemWindowInsetTop(),
                    w.getSystemWindowInsetRight(), w.getSystemWindowInsetBottom());
            return w;
        });
        setContentView(root);
        home();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private LinearLayout group(boolean vertical, int padding) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        return l;
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(18));
        return d;
    }

    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(0, dp(4), 0, dp(4));
        if (color != MUTED) v.setTypeface(null, android.graphics.Typeface.BOLD);
        return v;
    }

    private Button button(String title, boolean primary, Runnable action) {
        Button b = new Button(this);
        b.setText(title);
        b.setAllCaps(false);
        b.setMinHeight(dp(52));
        b.setTextColor(primary ? BG : AMBER);
        if (primary) b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33000000), rounded(AMBER), null));
        else b.setBackgroundResource(android.R.drawable.list_selector_background);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void home() {
        root.removeAllViews();
        dispose();
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = group(true, 24);
        scroll.addView(list);
        root.addView(scroll);
        list.addView(label("COUCHGOBLIN   /   COMPANION", 12, AMBER));
        list.addView(label("My TVs", 36, Color.WHITE));
        Map<String, ?> saved = new TreeMap<>(rooms.getAll());
        list.addView(label(saved.isEmpty() ? "Manage your TVs from this phone." :
                "Choose a room to edit its settings.", 16, MUTED));
        if (saved.isEmpty()) {
            LinearLayout guide = group(true, 20);
            guide.setBackground(rounded(CARD));
            guide.addView(label("Connect your first TV", 21, Color.WHITE));
            guide.addView(label("On the TV, enable Remote Control and Web Configuration in CouchGoblin Settings. Copy the pairing link from the QR code on your phone.", 16, MUTED));
            list.addView(guide, spaced());
        }
        for (String origin : saved.keySet()) {
            String name = rooms.getString(origin, "");
            LinearLayout row = group(false, 8);
            row.setBackground(rounded(CARD));
            LinearLayout tile = group(true, 10);
            tile.addView(label(name, 20, Color.WHITE));
            tile.addView(label(origin.substring(7), 14, MUTED));
            tile.addView(label("Open settings  ›", 15, AMBER));
            tile.setFocusable(true);
            tile.setContentDescription("Open " + name + ", " + origin.substring(7));
            tile.setOnClickListener(v -> open(origin, origin + "/", false));
            row.addView(tile, new LinearLayout.LayoutParams(0, -2, 1));
            Button menu = button("•••", false, () -> options(origin, name));
            menu.setContentDescription("Options for " + name);
            row.addView(menu, dp(60), dp(54));
            list.addView(row, spaced());
        }
        list.addView(button("+  Add TV", true, () -> edit(null, "")), spaced());
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(20);
        return p;
    }

    private void options(String origin, String name) {
        new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Rename", "Forget TV"},
            (d, i) -> {
                if (i == 0) edit(origin, name);
                else new AlertDialog.Builder(this).setTitle("Forget " + name + "?")
                    .setMessage("Remove this room and its local pairing from this phone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Forget", (dialog, which) -> open(origin, origin + "/", true)).show();
            }).show();
    }

    private void edit(String existing, String name) {
        LinearLayout form = group(true, 20);
        EditText room = new EditText(this);
        room.setSingleLine();
        room.setHint("Room name");
        room.setText(name);
        form.addView(room);
        EditText link = new EditText(this);
        if (existing == null) {
            link.setSingleLine();
            link.setHint("Paste pairing link");
            link.setSaveEnabled(false);
            link.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            form.addView(link);
            form.addView(label("Use a trusted home network. Reusing a TV address updates its card.", 14, MUTED));
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(existing == null ? "Add TV" : "Rename TV")
                .setView(form).setNegativeButton("Cancel", null)
                .setPositiveButton(existing == null ? "Open" : "Save", null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(v -> {
            String title = room.getText().toString().trim();
            String target = link.getText().toString().trim();
            String origin = existing == null ? Pairing.origin(target) : existing;
            if (title.isEmpty() || title.length() > 60 || title.contains("#t=")) {
                room.setError("Use a room name up to 60 characters");
                return;
            }
            if (origin == null) {
                link.setError("Enter a local TV link with an IP address and port");
                return;
            }
            rooms.edit().putString(origin, title).apply();
            dialog.dismiss();
            if (existing == null) open(origin, target, false);
            else home();
        }));
        dialog.show();
    }

    private void dispose() {
        if (editor != null) {
            ((ViewGroup) editor.getParent()).removeView(editor);
            editor.destroy();
            editor = null;
        }
        clearing = false;
    }

    @Override protected void onDestroy() {
        dispose();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (editor == null) super.onBackPressed();
        else if (!clearing) new AlertDialog.Builder(this).setTitle("Return to My TVs?")
                .setMessage("Unsaved changes will be lost.")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Leave", (d, i) -> home()).show();
    }

    private void open(String origin, String target, boolean forget) {
        root.removeAllViews();
        dispose();
        clearing = forget;
        LinearLayout page = group(true, 0), bar = group(false, 12);
        root.addView(page);
        bar.addView(label(forget ? "Forgetting TV…" : rooms.getString(origin, ""), 19, Color.WHITE),
                new LinearLayout.LayoutParams(0, -2, 1));
        if (!forget) bar.addView(button("Done", false, this::onBackPressed));
        page.addView(bar);
        WebView web = new WebView(this);
        editor = web;
        web.setSaveEnabled(false);
        web.setBackgroundColor(BG);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        WebSettings settings = web.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptEnabled(true);
        settings.setSupportMultipleWindows(true); // Default onCreateWindow refuses popups.
        settings.setGeolocationEnabled(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        page.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        Uri base = Uri.parse(origin);
        web.setWebViewClient(new WebViewClient() {
            private boolean allowed(WebResourceRequest request) {
                Uri u = request.getUrl();
                return "http".equals(u.getScheme()) && base.getHost().equals(u.getHost())
                        && u.getUserInfo() == null && base.getPort() == (u.getPort() == -1 ? 80 : u.getPort())
                        && (!request.isForMainFrame() || "/".equals(u.getPath()) && u.getQuery() == null);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !r.isForMainFrame() || !allowed(r);
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!allowed(r) || forget) {
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override public void onPageFinished(WebView v, String url) {
                if (v != editor || !forget) return;
                // A synthetic same-origin page clears DOM storage even if the TV is offline.
                v.evaluateJavascript("localStorage.clear();sessionStorage.clear();true", ok -> {
                    if (editor != v) return;
                    if ("true".equals(ok)) rooms.edit().remove(origin).apply();
                    else Toast.makeText(MainActivity.this, "Could not forget this TV", Toast.LENGTH_LONG).show();
                    home();
                });
            }

            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError error) {
                if (r.isForMainFrame()) failed(v);
            }

            @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse error) {
                if (r.isForMainFrame()) failed(v);
            }

            private void failed(WebView v) {
                if (v != editor) return;
                v.setVisibility(View.GONE);
                LinearLayout fallback = group(true, 24);
                fallback.addView(label("TV unavailable", 24, Color.WHITE));
                fallback.addView(label("Check the TV is awake, Web Configuration is enabled and both devices are on the same network.", 16, MUTED));
                fallback.addView(button("Try again", true, () -> open(origin, target, forget)), spaced());
                fallback.addView(button("My TVs", false, MainActivity.this::home), spaced());
                page.addView(fallback);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsConfirm(WebView v, String url, String message, JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setTitle(rooms.getString(origin, "TV"))
                        .setMessage(message).setPositiveButton("Continue", (d, i) -> result.confirm())
                        .setNegativeButton("Cancel", (d, i) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }
        });
        web.loadUrl(target);
    }
}
