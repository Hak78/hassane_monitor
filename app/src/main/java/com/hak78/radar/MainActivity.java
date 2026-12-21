package com.hak78.radar;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.ConsumerIrManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.media.AudioManager;
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Radar Explorer: a signal/sensor radar simulation.
 * Honest limits: a phone cannot image objects by sound like sonar, and
 * Wi-Fi/Bluetooth RSSI gives only a rough distance, never a true position
 * or shape. Blip angles are a stable hash of the device id, drawn for
 * visualisation; the strongest signal is highlighted as the "target".
 * The microphone only measures ambient sound level; nothing is recorded.
 */
public class MainActivity extends Activity implements SensorEventListener {

    static class Blip {
        String name; String kind; int rssi; float angle; long seen;
        Blip(String n, String k, int r) { name = n; kind = k; rssi = r; }
    }

    final Map<String, Blip> blips = new HashMap<String, Blip>();
    RadarView radar;
    TextView info, list, status, diag;
    WifiManager wifi;
    BluetoothLeScanner bleScanner;
    SensorManager sensors;
    final float[] accel = new float[3], magnet = new float[3];
    boolean haveAccel, haveMagnet;
    float azimuth = 0f, light = -1f, proximity = -1f, proximityMax = 5f;
    volatile double micDb = -1;
    Thread micThread; volatile boolean micRun;
    ToneGenerator tone;
    boolean beepOn = true;
    boolean running = true;
    Button powerBtn;
    volatile int micGen = 0;
    long lastBeep = 0;
    boolean bleScanning = false;
    long lastWifiScanTry = 0, lastWifiResults = 0;
    int wifiCount = 0, btCount = 0;
    String wifiNote = "", bleNote = "";
    final Handler handler = new Handler();

    final BroadcastReceiver wifiReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            boolean updated = i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, true);
            if (!updated) wifiNote = "مسح الواي فاي تخنق (أندرويد يحدد المسح)، نقرا آخر نتائج محفوظة ونعاود بعد شوية.";
            readWifi();
        }
    };
    final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!BluetoothDevice.ACTION_FOUND.equals(i.getAction())) return;
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            short rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
            if (d == null) return;
            String name = null;
            try { name = d.getName(); } catch (SecurityException ignored) {}
            if (name == null || name.isEmpty()) name = d.getAddress();
            putBlip("bt:" + d.getAddress(), name, "BT",
                    rssi == Short.MIN_VALUE ? -85 : rssi);
        }
    };

    final ScanCallback bleCallback = new ScanCallback() {
        @Override public void onScanResult(int type, android.bluetooth.le.ScanResult r) {
            String name = null;
            try { name = r.getDevice().getName(); } catch (SecurityException ignored) {}
            if (name == null && r.getScanRecord() != null) name = r.getScanRecord().getDeviceName();
            if (name == null || name.isEmpty()) name = r.getDevice().getAddress();
            putBlip("bt:" + r.getDevice().getAddress(), name, "BT", r.getRssi());
        }
        @Override public void onScanFailed(int error) {
            bleScanning = false;
            bleNote = "مسح البلوتوث فشل (رمز " + error + ")"
                + (error == 1 ? ": كان شاعل من قبل." :
                   error == 2 ? ": ما قدرش يبدا، طفي وشعل البلوتوث." :
                   error == 6 ? ": صلاحية الموقع/المسح ناقصة." : ".");
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 60);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(4, 26, 18));
        int pad = dp(12); root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("🛰️ رادار المستكشف");
        title.setTextColor(Color.rgb(0, 255, 150)); title.setTextSize(24);
        title.setGravity(android.view.Gravity.CENTER);
        root.addView(title);

        TextView note = new TextView(this);
        note.setText("محاكاة رادار بالإشارات والمستشعرات: الهاتف ما يرسمش أشياء حقيقية بالصوت كيما سونار، والقرب تقريبي من قوة الإشارة برك.");
        note.setTextColor(Color.rgb(180, 230, 200)); note.setTextSize(13);
        note.setGravity(android.view.Gravity.CENTER);
        root.addView(note);

        radar = new RadarView(this);
        root.addView(radar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(340)));

        info = new TextView(this);
        info.setTextColor(Color.WHITE); info.setTextSize(15);
        root.addView(info);

        powerBtn = button("⏹ إطفاء الرادار", Color.rgb(190, 30, 30));
        powerBtn.setTextSize(19);
        powerBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setRunning(!running); }
        });
        root.addView(powerBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));
        Button perms = button("🔐 الأذونات المفيدة (موقع دقيق • أجهزة مجاورة • ميكروفون)", Color.rgb(90, 60, 160));
        perms.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showPermsDialog(); }
        });
        root.addView(perms);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button scan = button("🔍 مسح", Color.rgb(0, 140, 90));
        scan.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startScans(); }
        });
        Button beep = button("🔊 الصوت: يعمل", Color.rgb(0, 110, 160));
        beep.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                beepOn = !beepOn;
                ((Button) v).setText(beepOn ? "🔊 الصوت: يعمل" : "🔇 الصوت: ساكت");
            }
        });
        Button ir = button("📡 نبضة IR", Color.rgb(160, 40, 40));
        ir.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendIrPulse(); }
        });
        row.addView(scan, weight()); row.addView(beep, weight()); row.addView(ir, weight());
        root.addView(row);

        diag = new TextView(this);
        diag.setTextColor(Color.rgb(160, 220, 255)); diag.setTextSize(13);
        root.addView(diag);
        Button fix = button("⚙️ صلح الإعدادات (الموقع/الصلاحيات)", Color.rgb(120, 90, 0));
        fix.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openFixSettings(); }
        });
        root.addView(fix);

        status = new TextView(this);
        status.setTextColor(Color.rgb(255, 220, 120)); status.setTextSize(13);
        root.addView(status);

        list = new TextView(this);
        list.setTextColor(Color.rgb(200, 255, 225)); list.setTextSize(14);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        requestPerms();
        registerReceiver(wifiReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        registerReceiver(btReceiver, new IntentFilter(BluetoothDevice.ACTION_FOUND));
        handler.post(ticker);
    }

    LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(dp(4), dp(6), dp(4), dp(6)); return p;
    }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    Button button(String t, int color) {
        Button b = new Button(this); b.setText(t); b.setTextColor(Color.WHITE);
        b.setBackgroundColor(color); b.setTextSize(15); return b;
    }

    String[] usefulPerms() {
        return Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.RECORD_AUDIO}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.RECORD_AUDIO};
    }
    List<String> missingPerms() {
        List<String> need = new ArrayList<String>();
        for (String p : usefulPerms())
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        return need;
    }
    boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }
    void requestPerms() {
        List<String> need = missingPerms();
        if (!need.isEmpty()) {
            getSharedPreferences("radar", MODE_PRIVATE).edit()
                    .putBoolean("permsRequested", true).apply();
            requestPermissions(need.toArray(new String[0]), 1);
        } else if (running) startScans();
    }
    void showPermsDialog() {
        boolean bt = Build.VERSION.SDK_INT < 31
                || (granted(Manifest.permission.BLUETOOTH_SCAN)
                    && granted(Manifest.permission.BLUETOOTH_CONNECT));
        String msg = (fineLocation() ? "✅" : "❌") + " الموقع الدقيق: أندرويد يفرضو لمسح الواي فاي، والموقع ما يتبعث حتى لبلاصة.\n\n"
            + (bt ? "✅" : "❌") + " الأجهزة المجاورة (بلوتوث): باش يبانو أجهزة البلوتوث القريبة كيما التلفاز.\n\n"
            + (granted(Manifest.permission.RECORD_AUDIO) ? "✅" : "❌")
            + " الميكروفون: قياس مستوى الصوت حولك برك، بلا تسجيل ولا حفظ.\n\n"
            + "الواي فاي والأشعة تحت الحمراء ما يحتاجوش إذن خطير. ما نطلبوش Shizuku ولا دفع Mi ولا رسائل ولا حتى إذن آخر.";
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("🔐 الأذونات المفيدة")
                .setMessage(msg)
                .setNegativeButton("من بعد", null);
        if (!missingPerms().isEmpty())
            b.setPositiveButton("اطلب الأذونات الناقصة", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { requestUsefulPerms(); }
            });
        else b.setPositiveButton("كامل مسموحة ✅", null);
        b.show();
    }
    void requestUsefulPerms() {
        List<String> need = missingPerms();
        if (need.isEmpty()) { status.setText("الأذونات المفيدة كامل مسموحة ✅"); return; }
        SharedPreferences prefs = getSharedPreferences("radar", MODE_PRIVATE);
        boolean askedBefore = prefs.getBoolean("permsRequested", false);
        boolean anyRationale = false;
        for (String p : need) if (shouldShowRequestPermissionRationale(p)) anyRationale = true;
        if (askedBefore && !anyRationale) {
            // Permanently denied: the system dialog will not show again.
            status.setText("الإذن ترفض نهائياً من قبل: فعّلو من إعدادات التطبيق اللي تفتحت.");
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) { status.setText("ما قدرتش نفتح الإعدادات."); }
            return;
        }
        prefs.edit().putBoolean("permsRequested", true).apply();
        requestPermissions(need.toArray(new String[0]), 1);
    }

    void setRunning(boolean on) {
        running = on;
        powerBtn.setText(on ? "⏹ إطفاء الرادار" : "▶ تشغيل الرادار");
        powerBtn.setBackgroundColor(on ? Color.rgb(190, 30, 30) : Color.rgb(0, 150, 70));
        if (on) {
            status.setText("الرادار شاعل: يمسح الواي فاي والبلوتوث…");
            startScans(); startMic();
        } else {
            stopScansAndMic();
            status.setText("⏹ الرادار مطفي: وقف المسح والصوت والميكروفون. اضغط «تشغيل الرادار» باش يعاود.");
        }
        radar.invalidate();
    }
    void stopScansAndMic() {
        micRun = false; micGen++; micDb = -1;
        try { if (bleScanner != null) bleScanner.stopScan(bleCallback); }
        catch (SecurityException ignored) {}
        bleScanning = false;
        try { BluetoothAdapter ad = btAdapter(); if (ad != null) ad.cancelDiscovery(); }
        catch (SecurityException ignored) {}
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        StringBuilder denied = new StringBuilder();
        for (int i = 0; i < perms.length && i < res.length; i++)
            if (res[i] != PackageManager.PERMISSION_GRANTED) {
                if (perms[i].contains("FINE_LOCATION")) denied.append("الموقع الدقيق ");
                else if (perms[i].contains("BLUETOOTH")) denied.append("الأجهزة المجاورة/البلوتوث ");
                else if (perms[i].contains("RECORD_AUDIO")) denied.append("الميكروفون ");
            }
        if (denied.length() > 0)
            status.setText("أذونات مرفوضة: " + denied + "— بلا الموقع الدقيق المسح يرجع فارغ في أندرويد 12. عاود من زر «الأذونات المفيدة».");
        if (running) { startScans(); startMic(); }
    }

    boolean fineLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }
    boolean coarseOnly() {
        return !fineLocation() && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }
    boolean locationServicesOn() {
        try {
            LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            return lm != null && lm.isLocationEnabled();
        } catch (Exception e) { return false; }
    }
    BluetoothAdapter btAdapter() {
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        return bm != null ? bm.getAdapter() : null;
    }
    void openFixSettings() {
        try {
            if (!locationServicesOn())
                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            else {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        } catch (Exception e) { status.setText("ما قدرتش نفتح الإعدادات."); }
    }
    String diagnose() {
        StringBuilder d = new StringBuilder("🔎 التشخيص: الرادار "
                + (running ? "شاعل" : "مطفي") + " • ");
        d.append("واي فاي ").append(wifi != null && wifi.isWifiEnabled() ? "شاعل" : "مطفي!")
         .append(" (").append(wifiCount).append(") • بلوتوث ");
        BluetoothAdapter ad = btAdapter();
        d.append(ad != null && ad.isEnabled() ? "شاعل" : "مطفي!")
         .append(" (").append(btCount).append(") • الموقع ");
        d.append(fineLocation() ? "دقيق مسموح" : coarseOnly() ? "تقريبي برك! لازم الدقيق" : "مرفوض!")
         .append(" • خدمة الموقع ").append(locationServicesOn() ? "شاعلة" : "مطفية!");
        if (!wifiNote.isEmpty()) d.append("\n").append(wifiNote);
        if (!bleNote.isEmpty()) d.append("\n").append(bleNote);
        return d.toString();
    }

    void startScans() {
        if (!running) return;
        if (!fineLocation() || (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
                        != PackageManager.PERMISSION_GRANTED)) {
            status.setText("ناقصة صلاحية: اسمح بالموقع الدقيق ومسح البلوتوث، وإلا المسح يرجع فارغ.");
            requestPerms();
        }
        status.setText("يمسح الواي فاي والبلوتوث…");
        tryWifiScan(true);
        readWifi();
        try {
            BluetoothAdapter ad = btAdapter();
            if (ad == null) bleNote = "هذا الهاتف ما فيهش بلوتوث.";
            else if (!ad.isEnabled()) bleNote = "البلوتوث مطفي، شعلو باش يبانو الأجهزة.";
            else {
                bleNote = "";
                if (!bleScanning) {
                    bleScanner = ad.getBluetoothLeScanner();
                    if (bleScanner != null) { bleScanner.startScan(bleCallback); bleScanning = true; }
                }
                // Classic discovery too: many devices never advertise BLE.
                try { if (!ad.isDiscovering()) ad.startDiscovery(); }
                catch (SecurityException ignored) {}
                // Bonded devices are real neighbours even if silent now.
                try {
                    for (BluetoothDevice d : ad.getBondedDevices()) {
                        String n = null;
                        try { n = d.getName(); } catch (SecurityException ignored) {}
                        if (n == null || n.isEmpty()) n = d.getAddress();
                        if (!blips.containsKey("bt:" + d.getAddress()))
                            putBlip("bt:" + d.getAddress(), n + " (مقترن)", "BT", -85);
                    }
                } catch (SecurityException ignored) {}
            }
        } catch (SecurityException e) {
            bleNote = "ناقصة صلاحية البلوتوث.";
        }
        startMic();
    }

    void tryWifiScan(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastWifiScanTry < 30000) return;
        lastWifiScanTry = now;
        try {
            if (wifi == null) { wifiNote = "ما كانش واي فاي."; return; }
            if (!wifi.isWifiEnabled()) { wifiNote = "الواي فاي مطفي، شعلو."; return; }
            boolean ok = wifi.startScan();
            wifiNote = ok ? "" : "أندرويد رفض مسح الواي فاي دروك (تخنق: 4 مسحات في دقيقتين)، نقرا المحفوظ ونعاود وحدي.";
        } catch (SecurityException e) {
            wifiNote = "صلاحية الموقع ناقصة، مسح الواي فاي يرجع فارغ.";
        }
    }

    void readWifi() {
        try {
            if (wifi == null) return;
            // The connected network itself always counts, even if scan is throttled.
            try {
                WifiInfo ci = wifi.getConnectionInfo();
                if (ci != null && ci.getNetworkId() != -1 && ci.getBSSID() != null) {
                    String ssid = ci.getSSID();
                    if (ssid != null) ssid = ssid.replace("\"", "");
                    if (ssid == null || ssid.isEmpty() || ssid.contains("unknown"))
                        ssid = "الشبكة المتصلة";
                    putBlip("wifi:" + ci.getBSSID(), ssid + " (متصل)", "WiFi", ci.getRssi());
                }
            } catch (SecurityException ignored) {}
            List<android.net.wifi.ScanResult> rs = wifi.getScanResults();
            if (rs == null) return;
            if (!rs.isEmpty()) lastWifiResults = System.currentTimeMillis();
            for (android.net.wifi.ScanResult r : rs) {
                String name = (r.SSID == null || r.SSID.isEmpty()) ? r.BSSID : r.SSID;
                putBlip("wifi:" + r.BSSID, name, "WiFi", r.level);
            }
        } catch (SecurityException ignored) {}
    }

    synchronized void putBlip(String id, String name, String kind, int rssi) {
        Blip b = blips.get(id);
        if (b == null) {
            b = new Blip(name, kind, rssi);
            b.angle = Math.abs(id.hashCode() % 360);
            blips.put(id, b);
        }
        b.name = name; b.rssi = rssi; b.seen = System.currentTimeMillis();
    }

    synchronized List<Blip> sortedBlips() {
        long now = System.currentTimeMillis();
        List<Blip> out = new ArrayList<Blip>();
        for (Blip b : blips.values()) if (now - b.seen < 120000) out.add(b);
        Collections.sort(out, new Comparator<Blip>() {
            public int compare(Blip a, Blip b) { return b.rssi - a.rssi; }
        });
        return out;
    }

    static double roughMeters(int rssi) {
        // Very rough free-space estimate; walls make this unreliable.
        return Math.pow(10, (-59.0 - rssi) / (10 * 2.5));
    }

    void sendIrPulse() {
        ConsumerIrManager ir = (ConsumerIrManager) getSystemService(CONSUMER_IR_SERVICE);
        if (ir == null || !ir.hasIrEmitter()) {
            status.setText("هذا الهاتف ما فيهش مرسل أشعة تحت حمراء.");
            return;
        }
        int[] pattern = new int[20];
        for (int i = 0; i < pattern.length; i++) pattern[i] = 500;
        try {
            ir.transmit(38000, pattern);
            status.setText("تبعثت نبضة IR تجريبية (38kHz).");
        } catch (Exception e) { status.setText("ما قدرتش تبعث نبضة IR."); }
    }

    void startMic() {
        if (!running || micRun || checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) return;
        micRun = true;
        final int gen = ++micGen;
        micThread = new Thread(new Runnable() {
            public void run() {
                int rate = 16000;
                int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT);
                AudioRecord rec = null;
                try {
                    rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                            Math.max(min, rate / 2));
                    if (rec.getState() != AudioRecord.STATE_INITIALIZED) return;
                    rec.startRecording();
                    short[] buf = new short[1600];
                    while (micRun && gen == micGen) {
                        int n = rec.read(buf, 0, buf.length);
                        if (n > 0) {
                            double sum = 0;
                            for (int i = 0; i < n; i++) sum += (double) buf[i] * buf[i];
                            double rms = Math.sqrt(sum / n) / 32768.0;
                            micDb = rms > 0 ? 20 * Math.log10(rms) + 90 : 0; // rough dB
                        }
                    }
                } catch (SecurityException ignored) {
                } finally {
                    if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); }
                }
            }
        });
        micThread.start();
    }

    final Runnable ticker = new Runnable() {
        public void run() {
            radar.invalidate();
            if (running) { tryWifiScan(false); readWifi(); }
            List<Blip> bs = sortedBlips();
            wifiCount = 0; btCount = 0;
            for (Blip b : bs) if (b.kind.equals("WiFi")) wifiCount++; else btCount++;
            diag.setText(diagnose());
            Blip target = bs.isEmpty() ? null : bs.get(0);
            StringBuilder sb = new StringBuilder();
            sb.append("🧭 البوصلة: ").append(Math.round(azimuth)).append("°   ");
            if (light >= 0) sb.append("💡 الإضاءة: ").append(Math.round(light)).append(" lux   ");
            if (proximity >= 0) sb.append("✋ القرب: ")
                    .append(proximity < proximityMax ? "قريب!" : "بعيد").append("   ");
            if (micDb >= 0) sb.append("🎤 الصوت حولك: ").append(Math.round(micDb)).append(" dB تقريباً");
            info.setText(sb.toString());

            if (target != null) {
                StringBuilder lb = new StringBuilder();
                lb.append("🎯 الهدف الأقرب (تقريبي): ").append(target.name)
                  .append(" — ").append(target.kind).append(" ").append(target.rssi)
                  .append(" dBm، حوالي ")
                  .append(String.format("%.1f", roughMeters(target.rssi))).append(" م\n\n");
                for (Blip b : bs) {
                    lb.append(b.kind.equals("WiFi") ? "📶 " : "🔵 ").append(b.name)
                      .append("  ").append(b.rssi).append(" dBm  ~")
                      .append(String.format("%.1f", roughMeters(b.rssi))).append(" م\n");
                }
                list.setText(lb.toString());
                // Beep faster as the strongest signal gets closer.
                if (running && beepOn) {
                    long interval = Math.max(180, Math.min(1600, (long) ((-40 - target.rssi) * 28)));
                    long now = System.currentTimeMillis();
                    if (now - lastBeep >= interval) {
                        lastBeep = now;
                        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 70);
                    }
                }
            } else {
                StringBuilder why = new StringBuilder("ما بان حتى إشارة بعد. السبب المحتمل:\n");
                if (wifi == null || !wifi.isWifiEnabled()) why.append("• الواي فاي مطفي.\n");
                BluetoothAdapter ad2 = btAdapter();
                if (ad2 == null || !ad2.isEnabled()) why.append("• البلوتوث مطفي.\n");
                if (!fineLocation()) why.append(coarseOnly()
                    ? "• الموقع تقريبي برك: في أندرويد 12 لازم تختار «دقيق» وإلا المسح فارغ.\n"
                    : "• صلاحية الموقع الدقيق مرفوضة.\n");
                if (!locationServicesOn())
                    why.append("• خدمة الموقع (GPS) مطفية: أندرويد يخفي نتائج المسح بلا بيها. شعلها من زر الإعدادات.\n");
                if (!wifiNote.isEmpty()) why.append("• ").append(wifiNote).append("\n");
                if (!bleNote.isEmpty()) why.append("• ").append(bleNote).append("\n");
                why.append("اضغط مسح وعاود، وامشِ قريب من روتر ولا جهاز بلوتوث شاعل.");
                list.setText(why.toString());
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        int[] types = {Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD,
                Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY};
        for (int t : types) {
            Sensor s = sensors.getDefaultSensor(t);
            if (s != null) {
                sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_UI);
                if (t == Sensor.TYPE_PROXIMITY) proximityMax = s.getMaximumRange();
            }
        }
        if (running) { startMic(); if (fineLocation()) startScans(); }
    }

    @Override protected void onPause() {
        super.onPause();
        sensors.unregisterListener(this);
        stopScansAndMic();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(ticker);
        try { unregisterReceiver(wifiReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(btReceiver); } catch (Exception ignored) {}
        if (tone != null) tone.release();
    }

    public void onSensorChanged(SensorEvent e) {
        switch (e.sensor.getType()) {
            case Sensor.TYPE_ACCELEROMETER:
                System.arraycopy(e.values, 0, accel, 0, 3); haveAccel = true; break;
            case Sensor.TYPE_MAGNETIC_FIELD:
                System.arraycopy(e.values, 0, magnet, 0, 3); haveMagnet = true; break;
            case Sensor.TYPE_LIGHT: light = e.values[0]; break;
            case Sensor.TYPE_PROXIMITY: proximity = e.values[0]; break;
        }
        if (haveAccel && haveMagnet) {
            float[] r = new float[9], o = new float[3];
            if (SensorManager.getRotationMatrix(r, null, accel, magnet)) {
                SensorManager.getOrientation(r, o);
                azimuth = (float) ((Math.toDegrees(o[0]) + 360) % 360);
            }
        }
    }
    public void onAccuracyChanged(Sensor s, int a) {}

    class RadarView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RadarView(Context c) { super(c); }
        @Override protected void onDraw(Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float radius = Math.min(cx, cy) - dp(8);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(2, 18, 12));
            cv.drawCircle(cx, cy, radius, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2);
            for (int i = 1; i <= 4; i++) {
                p.setColor(Color.argb(160, 0, 220, 130));
                cv.drawCircle(cx, cy, radius * i / 4f, p);
            }
            cv.drawLine(cx - radius, cy, cx + radius, cy, p);
            cv.drawLine(cx, cy - radius, cx, cy + radius, p);
            // North marker rotated by compass so the radar turns with the phone.
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextSize(dp(16));
            double na = Math.toRadians(azimuth - 90);
            cv.drawText("N", cx + (float) (radius * 0.92 * Math.cos(na)) - dp(5),
                    cy + (float) (radius * 0.92 * Math.sin(na)) + dp(5), p);
            // Sweep
            double sweep = running ? (System.currentTimeMillis() % 4000) / 4000.0 * 360 : 0;
            for (int i = 0; i < 40; i++) {
                double a = Math.toRadians(sweep - i * 1.5 - 90);
                p.setColor(Color.argb(120 - i * 3, 0, 255, 150));
                p.setStrokeWidth(3);
                cv.drawLine(cx, cy, cx + (float) (radius * Math.cos(a)),
                        cy + (float) (radius * Math.sin(a)), p);
            }
            List<Blip> bs = sortedBlips();
            for (int idx = bs.size() - 1; idx >= 0; idx--) {
                Blip b = bs.get(idx);
                float frac = Math.max(0.08f, Math.min(0.97f, (-40f - b.rssi) / 55f));
                double a = Math.toRadians(b.angle - azimuth - 90);
                float x = cx + (float) (radius * frac * Math.cos(a));
                float y = cy + (float) (radius * frac * Math.sin(a));
                boolean target = idx == 0;
                p.setStyle(Paint.Style.FILL);
                p.setColor(b.kind.equals("WiFi") ? Color.rgb(0, 220, 255) : Color.rgb(255, 0, 200));
                cv.drawCircle(x, y, target ? dp(9) : dp(6), p);
                if (target) {
                    // Approximate target drawing: reticle + name (not a real shape).
                    p.setStyle(Paint.Style.STROKE); p.setColor(Color.rgb(255, 80, 80));
                    p.setStrokeWidth(3);
                    float rr = dp(20);
                    cv.drawCircle(x, y, rr, p);
                    cv.drawLine(x - rr - dp(6), y, x - rr + dp(6), y, p);
                    cv.drawLine(x + rr - dp(6), y, x + rr + dp(6), y, p);
                    cv.drawLine(x, y - rr - dp(6), x, y - rr + dp(6), p);
                    cv.drawLine(x, y + rr - dp(6), x, y + rr + dp(6), p);
                    p.setStyle(Paint.Style.FILL); p.setTextSize(dp(14));
                    String label = "🎯 " + b.name;
                    if (label.length() > 22) label = label.substring(0, 22) + "…";
                    float tx = Math.max(dp(4), Math.min(x - dp(30), getWidth() - dp(150)));
                    cv.drawText(label, tx, Math.max(dp(16), y - rr - dp(10)), p);
                }
            }
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
            cv.drawCircle(cx, cy, dp(5), p);
            if (!running) {
                p.setColor(Color.rgb(255, 120, 120)); p.setTextSize(dp(20));
                String off = "⏹ مطفي";
                cv.drawText(off, cx - p.measureText(off) / 2, cy + radius * 0.55f, p);
            }
            postInvalidateDelayed(50);
        }
    }
}
