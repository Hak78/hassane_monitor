package com.hak78.starremote;
import android.app.Activity;
import android.content.Context;
import android.hardware.ConsumerIrManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

// v0.17: clean final remote, codes hassane confirmed (NEC 0x00).
// Single: Power=24, EPG=1, FAV=3, Vol+=5, List=6, Vol-=7, SAT=11,
// Recall=12, digits 1=23,2=22,3=21,4=20,5=19,6=18,7=17,8=16,9=15,
// 0=14, TV/RADIO=25, Zoom=26, Mute=27, Menu=29, Cursor=31,
// Teletext=81, Audio=89, USB/REC=93.
// Double-send: 2=Up, 10=Down. Repeat-frame: 2=move up, 4=Exit from
// menus, 10=channel down. Long (full+8 repeats): 2=fast up, 10=fast
// down, 6=lists edit/search/sort, 31=cursor then disappears,
// 29=settings toggle, 12=Recall.
// OK = double-send 6 (also long 6) confirmed 2026-12-26.
// Still unconfirmed trials: Left = repeat 7, Right = repeat 5,
// CH+ = long 2. LTR forced, large buttons.
public class MainActivity extends Activity {
    private ConsumerIrManager ir;
    private TextView status;
    private static final int ADDR = 0x00;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ir = (ConsumerIrManager) getSystemService(Context.CONSUMER_IR_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.setBackgroundColor(0xFF111111);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

        TextView title = new TextView(this);
        title.setText("\u200E7 STAR 8080 HD v0.17\u200E");
        title.setTextSize(26); title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.addView(title);

        status = new TextView(this);
        status.setText(ir != null && ir.hasIrEmitter() ? "وجه الهاتف للديمو واضغط" :
            "ما كاش مرسل أشعة تحت الحمراء في هذا الهاتف");
        status.setTextSize(30); status.setTextColor(Color.YELLOW);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER);
        status.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        status.setPadding(0, dp(4), 0, dp(8));
        root.addView(status);

        // ---- Main remote, laid out like a real remote ----
        // Mute | Power (Power top-right like the original)
        root.addView(row(btn("MUTE كتم", 27, 0xFF444444, 21, 72),
                         btn("POWER طفا/شعل", 24, 0xFFD32F2F, 21, 72)));
        root.addView(row(btn("EPG الدليل", 1, 0xFF37474F, 20, 64),
                         btn("FAV المفضلة", 3, 0xFF37474F, 20, 64)));
        root.addView(row(btn("MENU الإعدادات", 29, 0xFFEF6C00, 20, 68),
                         repMainBtn("EXIT خروج", 4, 0xFF6D4C41, 20, 68)));
        root.addView(row(btn("RECALL القناة اللي قبل", 12, 0xFF546E7A, 19, 64),
                         btn("المؤشر [31]", 31, 0xFF37474F, 20, 64)));
        root.addView(row(btn("SAT القمر", 11, 0xFF37474F, 20, 64),
                         btn("TV/RADIO", 25, 0xFF37474F, 20, 64)));
        root.addView(row(btn("ZOOM تكبير", 26, 0xFF37474F, 20, 64),
                         btn("نصوص [81]", 81, 0xFF37474F, 20, 64)));
        root.addView(row(btn("سمعي [89]", 89, 0xFF37474F, 20, 64),
                         btn("USB/تسجيل [93]", 93, 0xFFB71C1C, 20, 64)));
        root.addView(row(btn("القنوات [6]", 6, 0xFF6A1B9A, 20, 64)));
        root.addView(row(btn("VOL - الصوت نقص", 7, 0xFF1565C0, 20, 68),
                         btn("VOL + الصوت زاد", 5, 0xFF1565C0, 20, 68)));

        // ---- Navigation cluster ----
        // Up = double-send 2, Down = double-send 10 (v0.14 test).
        // CH- = repeat-frame 10 (v0.14: channel 10->9->8).
        // OK = double-send 6 confirmed 2026-12-26 (long 6 also works).
        // Trials: Left = repeat 7, Right = repeat 5, CH+ = long 2.
        // Exit = repeat 4 confirmed in v0.15 test.
        root.addView(row(spacer(),
                         dblMainBtn("\u25B2 سهم فوق", 2, 0xFF263238, 20, 68),
                         spacer()));
        root.addView(row(repMainBtn("\u25C0 يسار [تجربة]", 7, 0xFF455A64, 18, 68),
                         dblMainBtn("OK", 6, 0xFF2E7D32, 24, 68),
                         repMainBtn("يمين [تجربة] \u25B6", 5, 0xFF455A64, 18, 68)));
        root.addView(row(spacer(),
                         dblMainBtn("\u25BC سهم تحت", 10, 0xFF263238, 20, 68),
                         spacer()));
        root.addView(row(repMainBtn("قناة -", 10, 0xFF1565C0, 20, 68),
                         longMainBtn("قناة + [تجربة]", 2, 0xFF455A64, 18, 68)));
        root.addView(sectionNote("يسار/يمين/قناة + ما زال تجربة"));

        // Digits confirmed: 1=23 2=22 3=21 / 4=20 5=19 6=18 /
        // 7=17 8=16 9=15 / 0=14, normal LTR order
        root.addView(row(btn("1", 23, 0xFF333333, 28, 66),
                         btn("2", 22, 0xFF333333, 28, 66),
                         btn("3", 21, 0xFF333333, 28, 66)));
        root.addView(row(btn("4", 20, 0xFF333333, 28, 66),
                         btn("5", 19, 0xFF333333, 28, 66),
                         btn("6", 18, 0xFF333333, 28, 66)));
        root.addView(row(btn("7", 17, 0xFF333333, 28, 66),
                         btn("8", 16, 0xFF333333, 28, 66),
                         btn("9", 15, 0xFF333333, 28, 66)));
        root.addView(row(spacer(),
                         btn("0", 14, 0xFF333333, 28, 66),
                         spacer()));

        ScrollView sv = new ScrollView(this);
        sv.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        sv.addView(root);
        setContentView(sv);
    }

    private TextView sectionTitle(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(24); t.setTextColor(0xFFFFC107);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        t.setPadding(0, dp(10), 0, dp(2));
        return t;
    }

    private TextView sectionNote(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(19); t.setTextColor(0xFFDDDDDD);
        t.setGravity(Gravity.CENTER);
        t.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        t.setPadding(0, dp(4), 0, dp(8));
        return t;
    }

    private LinearLayout row(View... views) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        for (View v : views) r.addView(v);
        return r;
    }

    private View spacer() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, dp(66), 1f));
        return v;
    }

    private Button baseBtn(String label, int color, int textSize, int heightDp) {
        Button b = new Button(this);
        b.setText(label);
        b.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        b.setTextSize(textSize);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color); bg.setCornerRadius(dp(18));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(heightDp), 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    // Main-remote button: label plus small [code], status shows name = code.
    private Button btn(String label, final int code, int color, int textSize, int heightDp) {
        Button b = baseBtn(label, color, textSize, heightDp);
        if (!label.contains("[" + code + "]")) {
            String codeText = "\n[" + code + "]";
            android.text.SpannableString span =
                new android.text.SpannableString(label + codeText);
            span.setSpan(new android.text.style.RelativeSizeSpan(0.55f),
                label.length(), label.length() + codeText.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setText(span);
        }
        b.setOnClickListener(v -> send(code, "بعثت: " + label + " = " + code));
        return b;
    }

    // Main-remote double-send button: same code twice, 100 ms apart.
    // Up=2 and Down=10 only worked this way in the v0.14 test.
    private Button dblMainBtn(String label, final int code, int color,
                              int textSize, int heightDp) {
        Button b = baseBtn(label, color, textSize, heightDp);
        b.setOnClickListener(v -> {
            send(code, "بعثت: " + label + " = " + code + " (مرتين)");
            v.postDelayed(() -> send(code,
                "بعثت: " + label + " = " + code + " (مرتين)"), 100);
        });
        return b;
    }

    // Main-remote repeat-frame button: full frame + 2 NEC repeat frames.
    // CH- = repeat 10 and Exit = repeat 4 confirmed; Left/Right trials.
    private Button repMainBtn(String label, final int code, int color,
                              int textSize, int heightDp) {
        Button b = baseBtn(label, color, textSize, heightDp);
        b.setOnClickListener(v -> {
            String msg = "بعثت: " + label + " = تكرار " + code;
            send(code, msg);
            v.postDelayed(() -> sendRepeat(code, msg), 100);
            v.postDelayed(() -> sendRepeat(code, msg), 200);
        });
        return b;
    }

    // Main-remote long-press button: full frame + 8 NEC repeat frames.
    // Trial in v0.17: CH+ = long 2.
    private Button longMainBtn(String label, final int code, int color,
                               int textSize, int heightDp) {
        Button b = baseBtn(label, color, textSize, heightDp);
        b.setOnClickListener(v -> {
            String msg = "بعثت: " + label + " = طويل " + code;
            send(code, msg);
            for (int i = 1; i <= 8; i++) {
                v.postDelayed(() -> sendRepeat(code, msg), i * 100L);
            }
        });
        return b;
    }

    private void sendRepeat(int code, String statusText) {
        if (ir == null || !ir.hasIrEmitter()) return;
        try {
            ir.transmit(NecPattern.CARRIER_HZ, NecPattern.buildRepeat());
            status.setText(statusText);
        } catch (Exception e) {
            status.setText("غلطة: " + e.getMessage());
        }
    }

    private void send(int code, String statusText) {
        if (ir == null || !ir.hasIrEmitter()) {
            Toast.makeText(this, "ما كاش أشعة تحت الحمراء", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ir.transmit(NecPattern.CARRIER_HZ, NecPattern.build(ADDR, code));
            status.setText(statusText);
        } catch (Exception e) {
            status.setText("غلطة: " + e.getMessage());
        }
    }
}
