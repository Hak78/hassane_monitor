package com.hak78.fmradiodz;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.nfc.NfcAdapter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * صائد الذبذبات v0.5 — رادار واحد بإمكانيات الهاتف برك، بلا إنترنت.
 *
 * يجمع في شاشة واحدة:
 *  - راديو FM 87.5–108 (Shizuku بلا سماعات / الراديو الأصلي بالسماعات)
 *  - شبكات الوايفاي وقوة الإشارة والتردد والقناة
 *  - أجهزة البلوتوث القريبة (كلاسيك + LE) وقوة الإشارة
 *  - شبكة الهاتف: المشغّل، نوع الشبكة، الأبراج وقوة الإشارة
 *  - GPS والأقمار، البوصلة، الحساسات (ضوء، قرب، ضغط، مغناطيس…)
 * ما كاش صلاحية INTERNET في التطبيق أصلاً: كلش رصد محلي.
 */
public class MainActivity extends Activity implements SensorEventListener {

    private static final String[] STATION_NAMES = {
            "إذاعة بومرداس", "القناة الأولى", "القناة الثانية", "القناة الثالثة",
            "جيل FM", "إذاعة البهجة", "إذاعة القرآن الكريم",
            "الإذاعة الثقافية", "الجزائر الدولية"
    };
    private static final double[] STATION_FREQ = {
            92.6, 91.0, 96.5, 89.2, 94.7, 94.2, 93.6, 101.5, 95.6
    };
    private static final String[] FM_PACKAGES = {
            "com.miui.fm", "com.caf.fmradio", "com.android.fmradio"
    };

    private TextView freqView, stationView, shizukuView, fmStatusView;
    private TextView wifiView, btView, cellView, gpsView, sensorView, extraView;
    private SeekBar dial;
    private RadarView radar;
    private double freq = 92.6;
    private Object tuner;
    private IBinder fmService;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // نقاط الرادار: [زاوية، قرب 0..1] + لون
    private final List<float[]> radarDots = new ArrayList<>();
    private final List<Integer> radarColors = new ArrayList<>();

    private final Map<String, String> btFound = new LinkedHashMap<>();
    private BluetoothLeScanner leScanner;
    private boolean leScanning = false;

    private SensorManager sensorManager;
    private final float[] rotationMatrix = new float[9];
    private final float[] orientation = new float[3];
    private double azimuth = -1;
    private final Map<Integer, float[]> sensorValues = new LinkedHashMap<>();
    private long lastSensorUi = 0;

    private LocationManager locationManager;
    private Location lastLocation;
    private int satsTotal = 0, satsUsed = 0;

    private final ServiceConnection fmConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder service) {
            fmService = service;
            appendShizuku("✅ خدمة Shizuku تربطت.");
            callFmService(FmUserService.TX_PROBE, 0);
        }
        public void onServiceDisconnected(ComponentName name) {
            fmService = null;
            appendShizuku("خدمة Shizuku تقطعت.");
        }
    };

    private final BroadcastReceiver wifiReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { showWifi(); }
    };

    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            if (BluetoothDevice.ACTION_FOUND.equals(i.getAction())) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                short rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                if (d != null) {
                    btFound.put(d.getAddress(),
                            btName(d) + "  •  " + rssi + " dBm  •  " + d.getAddress());
                    showBt();
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(i.getAction())) {
                showBt();
            }
        }
    };

    private final ScanCallback leCallback = new ScanCallback() {
        public void onScanResult(int type, android.bluetooth.le.ScanResult r) {
            BluetoothDevice d = r.getDevice();
            String name = null;
            try {
                if (r.getScanRecord() != null) name = r.getScanRecord().getDeviceName();
            } catch (Exception ignored) {}
            if (name == null) name = btName(d);
            btFound.put(d.getAddress(),
                    name + "  •  " + r.getRssi() + " dBm  •  BLE  •  " + d.getAddress());
            showBt();
        }
    };

    private final LocationListener gpsListener = new LocationListener() {
        public void onLocationChanged(Location loc) { lastLocation = loc; showGps(); }
        public void onProviderEnabled(String p) { showGps(); }
        public void onProviderDisabled(String p) { showGps(); }
        public void onStatusChanged(String p, int s, Bundle b) {}
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = getSharedPreferences("fm", MODE_PRIVATE);
        freq = prefs.getFloat("freq", 92.6f);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(28, 24, 28, 12);
        outer.setBackgroundColor(Color.rgb(10, 18, 14));
        outer.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        outer.addView(text("🎯 صائد الذبذبات  (v0.5)", 28, Color.WHITE));
        outer.addView(text("كل ذبذبات تلفونك في شاشة واحدة — بلا إنترنت",
                16, Color.rgb(165, 214, 167)));

        Button hunt = bigButton("🎯  اصطد كل شيء — مسح شامل", v -> huntAll());
        hunt.setTextSize(24);
        hunt.setMinHeight(170);
        hunt.setBackgroundColor(Color.rgb(230, 81, 0));
        hunt.setTextColor(Color.WHITE);
        outer.addView(hunt);

        radar = new RadarView(this);
        outer.addView(radar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 560));
        TextView legend = text("🔵 وايفاي   🟣 بلوتوث   🟠 برج الهاتف   •   "
                + "كل ما النقطة قربت للوسط الإشارة أقوى", 15, Color.rgb(200, 200, 200));
        legend.setGravity(Gravity.CENTER);
        outer.addView(legend);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        // ---- FM ----
        root.addView(section("📻 راديو FM  ‏87.5–108 MHz"));
        freqView = text("", 44, Color.rgb(255, 213, 79));
        freqView.setGravity(Gravity.CENTER);
        root.addView(freqView);
        stationView = text("", 20, Color.WHITE);
        stationView.setGravity(Gravity.CENTER);
        root.addView(stationView);

        Button shizukuPlay = bigButton("📡  شغّل FM بلا سماعات عبر Shizuku",
                v -> startViaShizuku());
        shizukuPlay.setTextSize(22);
        shizukuPlay.setMinHeight(150);
        shizukuPlay.setBackgroundColor(Color.rgb(21, 101, 192));
        shizukuPlay.setTextColor(Color.WHITE);
        root.addView(shizukuPlay);

        Button play = bigButton("▶  افتح راديو FM تاع الهاتف (بالسماعات)",
                v -> openBuiltInFm());
        play.setBackgroundColor(Color.rgb(46, 125, 50));
        play.setTextColor(Color.WHITE);
        root.addView(play);

        dial = new SeekBar(this);
        dial.setMax(205);
        dial.setProgress((int) Math.round((freq - 87.5) * 10));
        dial.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                freq = 87.5 + p / 10.0;
                showFreq();
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) { saveFreq(); tryTune(); }
        });
        root.addView(dial);

        LinearLayout tuneRow = row();
        tuneRow.addView(halfButton("− 0.1", v -> step(-0.1)));
        tuneRow.addView(halfButton("+ 0.1", v -> step(0.1)));
        tuneRow.addView(halfButton("⏹ وقّف", v -> stopViaShizuku()));
        root.addView(tuneRow);

        for (int i = 0; i < STATION_NAMES.length; i += 2) {
            LinearLayout r = row();
            r.addView(stationButton(i));
            if (i + 1 < STATION_NAMES.length) r.addView(stationButton(i + 1));
            root.addView(r);
        }
        shizukuView = text("", 15, Color.rgb(187, 222, 251));
        root.addView(shizukuView);
        fmStatusView = text("", 15, Color.rgb(190, 190, 190));
        root.addView(fmStatusView);

        // ---- الوايفاي ----
        root.addView(section("📶 شبكات الوايفاي  ‏2.4 / 5 GHz"));
        wifiView = bodyText();
        root.addView(wifiView);

        // ---- البلوتوث ----
        root.addView(section("🟣 أجهزة البلوتوث القريبة"));
        btView = bodyText();
        root.addView(btView);

        // ---- شبكة الهاتف ----
        root.addView(section("🗼 شبكة الهاتف والأبراج"));
        cellView = bodyText();
        root.addView(cellView);

        // ---- GPS والبوصلة ----
        root.addView(section("🛰 GPS والبوصلة"));
        gpsView = bodyText();
        root.addView(gpsView);

        // ---- الحساسات ----
        root.addView(section("🧲 الحساسات"));
        sensorView = bodyText();
        root.addView(sensorView);

        // ---- إضافات ----
        root.addView(section("🔦 إمكانيات أخرى في الهاتف"));
        extraView = bodyText();
        root.addView(extraView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(outer);

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

        registerReceiver(wifiReceiver,
                new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        IntentFilter btFilter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        btFilter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        registerReceiver(btReceiver, btFilter);

        showFreq();
        probeChip();
        initShizuku();
        showExtra();
        requestNeededPermissions();
    }

    private Button stationButton(int idx) {
        Button b = halfButton(STATION_NAMES[idx] + "\n"
                + String.format(Locale.US, "%.1f", STATION_FREQ[idx]), v -> {
            freq = STATION_FREQ[idx];
            dial.setProgress((int) Math.round((freq - 87.5) * 10));
            showFreq(); saveFreq(); tryTune();
        });
        b.setTextSize(16);
        return b;
    }

    // ================= الصلاحيات والمسح الشامل =================

    private void requestNeededPermissions() {
        List<String> need = new ArrayList<>();
        String[] perms = {
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.READ_PHONE_STATE
        };
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            String[] bt = {Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT};
            for (String p : bt) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
            }
        }
        if (!need.isEmpty()) {
            Toast.makeText(this, "الصلاحيات للرصد المحلي برك: الموقع للوايفاي "
                    + "والبلوتوث والأبراج، بلا إنترنت", Toast.LENGTH_LONG).show();
            requestPermissions(need.toArray(new String[0]), 200);
        } else {
            huntAll();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        huntAll();
    }

    private boolean hasPerm(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void huntAll() {
        startWifiScan();
        startBtScan();
        showCell();
        startGps();
        showExtra();
        Toast.makeText(this, "🎯 المسح بدا… النتائج تبان تحت الرادار",
                Toast.LENGTH_SHORT).show();
    }

    private void refreshRadar() {
        radar.setDots(radarDots, radarColors);
    }

    private void addDot(String seed, int dbm, int color) {
        // القرب: -30 قوي بزاف (قريب للوسط)، -100 ضعيف (الحافة)
        float closeness = Math.max(0.08f, Math.min(0.95f, (dbm + 100) / 70f));
        float angle = (Math.abs(seed.hashCode()) % 360) * (float) Math.PI / 180f;
        radarDots.add(new float[]{angle, 1f - closeness});
        radarColors.add(color);
    }

    // ================= الوايفاي =================

    private void startWifiScan() {
        WifiManager wm = (WifiManager) getApplicationContext()
                .getSystemService(WIFI_SERVICE);
        if (wm == null) { wifiView.setText("ما كاش وايفاي في هذا الهاتف."); return; }
        if (!wm.isWifiEnabled()) {
            wifiView.setText("الوايفاي طافي: شغّلو باش نصطادو الشبكات.");
            return;
        }
        wifiView.setText("نمصطادو شبكات الوايفاي…");
        try {
            boolean started = wm.startScan();
            if (!started) {
                wifiView.setText("أندرويد حدّد عدد المسحات (4 في دقيقتين): "
                        + "هذي آخر نتائج معروفة:");
                showWifi();
            }
        } catch (SecurityException e) {
            wifiView.setText("لازم صلاحية الموقع وتشغيل الموقع (GPS) "
                    + "باش أندرويد يبين شبكات الوايفاي.");
        }
    }

    private void showWifi() {
        WifiManager wm = (WifiManager) getApplicationContext()
                .getSystemService(WIFI_SERVICE);
        if (wm == null) return;
        List<android.net.wifi.ScanResult> results;
        try {
            results = wm.getScanResults();
        } catch (SecurityException e) {
            wifiView.setText("لازم صلاحية الموقع + الموقع مشغّل في الهاتف.");
            return;
        }
        if (results == null || results.isEmpty()) {
            wifiView.setText("ما بانت حتى شبكة. تأكد الموقع (GPS) مشغّل، "
                    + "لأن أندرويد يخبي الشبكات بلا بيه.");
            return;
        }
        Collections.sort(results, (a, b) -> b.level - a.level);
        StringBuilder sb = new StringBuilder();
        sb.append("لقينا ").append(results.size()).append(" شبكة:\n");
        // نمسحو نقاط الوايفاي القديمة من الرادار
        for (int i = radarColors.size() - 1; i >= 0; i--) {
            if (radarColors.get(i) == Color.rgb(33, 150, 243)) {
                radarColors.remove(i); radarDots.remove(i);
            }
        }
        for (android.net.wifi.ScanResult r : results) {
            String ssid = (r.SSID == null || r.SSID.isEmpty()) ? "(مخفية)" : r.SSID;
            String band = r.frequency >= 4900 ? "5 GHz" : "2.4 GHz";
            sb.append(bars(r.level)).append(" ").append(ssid)
              .append("  •  ").append(r.level).append(" dBm")
              .append("  •  ").append(r.frequency).append(" MHz (").append(band)
              .append("، قناة ").append(wifiChannel(r.frequency)).append(")")
              .append(r.capabilities != null && r.capabilities.contains("WEP")
                      ? "  •  حماية ضعيفة WEP" : "")
              .append(r.capabilities != null && !r.capabilities.contains("WPA")
                      && !r.capabilities.contains("WEP") ? "  •  مفتوحة" : "")
              .append("\n");
            addDot(r.BSSID != null ? r.BSSID : ssid, r.level, Color.rgb(33, 150, 243));
        }
        wifiView.setText(sb.toString().trim());
        refreshRadar();
    }

    private int wifiChannel(int freqMhz) {
        if (freqMhz == 2484) return 14;
        if (freqMhz < 2484) return (freqMhz - 2407) / 5;
        return (freqMhz - 5000) / 5;
    }

    private String bars(int dbm) {
        if (dbm >= -50) return "▂▄▆█";
        if (dbm >= -60) return "▂▄▆_";
        if (dbm >= -70) return "▂▄__";
        if (dbm >= -80) return "▂___";
        return "____";
    }

    // ================= البلوتوث =================

    private BluetoothAdapter btAdapter() {
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        return bm != null ? bm.getAdapter() : null;
    }

    private String btName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return (n == null || n.isEmpty()) ? "(بلا اسم)" : n;
        } catch (SecurityException e) {
            return "(بلا اسم)";
        }
    }

    private void startBtScan() {
        BluetoothAdapter adapter = btAdapter();
        if (adapter == null) { btView.setText("ما كاش بلوتوث."); return; }
        if (!adapter.isEnabled()) {
            btView.setText("البلوتوث طافي: شغّلو باش نصطادو الأجهزة القريبة.");
            return;
        }
        btFound.clear();
        // الأجهزة المقترنة من قبل
        try {
            for (BluetoothDevice d : adapter.getBondedDevices()) {
                btFound.put(d.getAddress(), btName(d) + "  •  مقترن من قبل  •  "
                        + d.getAddress());
            }
        } catch (SecurityException ignored) {}
        btView.setText("نمصطادو أجهزة البلوتوث… (حوالي 12 ثانية)");
        try {
            if (adapter.isDiscovering()) adapter.cancelDiscovery();
            adapter.startDiscovery();
        } catch (SecurityException e) {
            btView.setText("لازم صلاحية البلوتوث للمسح.");
        }
        // مسح BLE زيد
        try {
            leScanner = adapter.getBluetoothLeScanner();
            if (leScanner != null && !leScanning) {
                leScanner.startScan(leCallback);
                leScanning = true;
                handler.postDelayed(this::stopLeScan, 12000);
            }
        } catch (SecurityException ignored) {}
        showBt();
    }

    private void stopLeScan() {
        try {
            if (leScanner != null && leScanning) leScanner.stopScan(leCallback);
        } catch (Exception ignored) {}
        leScanning = false;
        showBt();
    }

    private void showBt() {
        if (btFound.isEmpty()) {
            btView.setText("مازال ما بان حتى جهاز… خلي المسح يكمل.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("لقينا ").append(btFound.size()).append(" جهاز:\n");
        for (int i = radarColors.size() - 1; i >= 0; i--) {
            if (radarColors.get(i) == Color.rgb(156, 39, 176)) {
                radarColors.remove(i); radarDots.remove(i);
            }
        }
        for (Map.Entry<String, String> e : btFound.entrySet()) {
            sb.append("🟣 ").append(e.getValue()).append("\n");
            int dbm = -75;
            String v = e.getValue();
            int p = v.indexOf(" dBm");
            if (p > 0) {
                try {
                    int start = v.lastIndexOf(' ', p - 1);
                    // الرقم قبل dBm مباشرة
                    String num = v.substring(0, p).trim();
                    int sp = num.lastIndexOf(' ');
                    dbm = Integer.parseInt(num.substring(sp + 1));
                } catch (Exception ignored) {}
            }
            addDot(e.getKey(), dbm, Color.rgb(156, 39, 176));
        }
        btView.setText(sb.toString().trim());
        refreshRadar();
    }

    // ================= شبكة الهاتف =================

    private void showCell() {
        TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        if (tm == null) { cellView.setText("ما كاش خدمة هاتف."); return; }
        StringBuilder sb = new StringBuilder();
        String op = tm.getNetworkOperatorName();
        sb.append("المشغّل: ").append(op == null || op.isEmpty() ? "—" : op);
        String sim = tm.getSimOperatorName();
        if (sim != null && !sim.isEmpty() && !sim.equals(op)) {
            sb.append("  (الشريحة: ").append(sim).append(")");
        }
        sb.append("\nنوع الشبكة: ").append(networkTypeName(tm)).append("\n");

        if (Build.VERSION.SDK_INT >= 28) {
            try {
                SignalStrength ss = tm.getSignalStrength();
                if (ss != null) {
                    for (CellSignalStrength css : ss.getCellSignalStrengths()) {
                        sb.append("إشارة البرج المربوط: ").append(css.getDbm())
                          .append(" dBm  ").append(bars(css.getDbm()))
                          .append("  (المستوى ").append(css.getLevel())
                          .append("/4)\n");
                    }
                }
            } catch (Exception ignored) {}
        }

        List<CellInfo> cells = null;
        try {
            cells = tm.getAllCellInfo();
        } catch (SecurityException e) {
            sb.append("لازم صلاحية الموقع باش تبان الأبراج.");
        }
        if (cells != null && !cells.isEmpty()) {
            for (int i = radarColors.size() - 1; i >= 0; i--) {
                if (radarColors.get(i) == Color.rgb(255, 152, 0)) {
                    radarColors.remove(i); radarDots.remove(i);
                }
            }
            sb.append("الأبراج اللي يشوفهم الهاتف (").append(cells.size()).append("):\n");
            for (CellInfo ci : cells) {
                sb.append(ci.isRegistered() ? "🟠 مربوط: " : "⚪ جار: ")
                  .append(describeCell(ci)).append("\n");
                addDot(String.valueOf(ci.hashCode()),
                        ci.getCellSignalStrength().getDbm(), Color.rgb(255, 152, 0));
            }
            refreshRadar();
        } else if (cells != null) {
            sb.append("ما بانت حتى معلومة برج (الموقع طافي؟).");
        }
        cellView.setText(sb.toString().trim());
    }

    private String networkTypeName(TelephonyManager tm) {
        try {
            switch (tm.getDataNetworkType()) {
                case TelephonyManager.NETWORK_TYPE_NR: return "5G";
                case TelephonyManager.NETWORK_TYPE_LTE: return "4G LTE";
                case TelephonyManager.NETWORK_TYPE_UMTS:
                case TelephonyManager.NETWORK_TYPE_HSPA:
                case TelephonyManager.NETWORK_TYPE_HSPAP: return "3G";
                case TelephonyManager.NETWORK_TYPE_GPRS:
                case TelephonyManager.NETWORK_TYPE_EDGE:
                case TelephonyManager.NETWORK_TYPE_GSM: return "2G";
                default: return "غير معروف / ما كاش بيانات";
            }
        } catch (SecurityException e) {
            return "لازم صلاحية حالة الهاتف";
        }
    }

    private String describeCell(CellInfo ci) {
        StringBuilder sb = new StringBuilder();
        CellSignalStrength css = ci.getCellSignalStrength();
        if (ci instanceof CellInfoLte) {
            CellIdentityLte id = ((CellInfoLte) ci).getCellIdentity();
            CellSignalStrengthLte s = (CellSignalStrengthLte) css;
            sb.append("4G LTE  •  ").append(css.getDbm()).append(" dBm")
              .append("  •  RSRP ").append(s.getRsrp())
              .append("  •  RSRQ ").append(s.getRsrq())
              .append("  •  PCI ").append(id.getPci())
              .append("  •  TAC ").append(id.getTac())
              .append("  •  EARFCN ").append(id.getEarfcn());
        } else if (Build.VERSION.SDK_INT >= 29 && ci instanceof CellInfoNr) {
            CellIdentityNr id = (CellIdentityNr) ((CellInfoNr) ci).getCellIdentity();
            CellSignalStrengthNr s = (CellSignalStrengthNr) css;
            sb.append("5G NR  •  ").append(css.getDbm()).append(" dBm")
              .append("  •  SS-RSRP ").append(s.getSsRsrp())
              .append("  •  PCI ").append(id.getPci())
              .append("  •  TAC ").append(id.getTac())
              .append("  •  NRARFCN ").append(id.getNrarfcn());
        } else if (ci instanceof CellInfoGsm) {
            CellIdentityGsm id = ((CellInfoGsm) ci).getCellIdentity();
            sb.append("2G GSM  •  ").append(css.getDbm()).append(" dBm")
              .append("  •  LAC ").append(id.getLac())
              .append("  •  CID ").append(id.getCid())
              .append("  •  ARFCN ").append(id.getArfcn());
        } else if (ci instanceof CellInfoWcdma) {
            CellIdentityWcdma id = ((CellInfoWcdma) ci).getCellIdentity();
            sb.append("3G WCDMA  •  ").append(css.getDbm()).append(" dBm")
              .append("  •  LAC ").append(id.getLac())
              .append("  •  CID ").append(id.getCid())
              .append("  •  UARFCN ").append(id.getUarfcn());
        } else {
            sb.append(ci.getClass().getSimpleName())
              .append("  •  ").append(css.getDbm()).append(" dBm");
        }
        return sb.toString();
    }

    // ================= GPS والبوصلة =================

    private void startGps() {
        if (locationManager == null) return;
        if (!hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) {
            gpsView.setText("لازم صلاحية الموقع للـ GPS.");
            return;
        }
        try {
            Location last = locationManager
                    .getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null) lastLocation = last;
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 2000, 0, gpsListener);
            locationManager.registerGnssStatusCallback(new GnssStatus.Callback() {
                public void onSatelliteStatusChanged(GnssStatus status) {
                    satsTotal = status.getSatelliteCount();
                    satsUsed = 0;
                    for (int i = 0; i < satsTotal; i++) {
                        if (status.usedInFix(i)) satsUsed++;
                    }
                    runOnUiThread(() -> showGps());
                }
            }, handler);
        } catch (SecurityException | IllegalArgumentException e) {
            gpsView.setText("GPS ما تجاوبش: شغّل الموقع في الهاتف.");
            return;
        }
        showGps();
    }

    private void showGps() {
        StringBuilder sb = new StringBuilder();
        boolean gpsOn = locationManager != null && locationManager
                .isProviderEnabled(LocationManager.GPS_PROVIDER);
        sb.append("GPS: ").append(gpsOn ? "مشغّل ✅" : "طافي ❌ شغّل الموقع")
          .append("  •  الأقمار: ").append(satsUsed)
          .append(" مستعملة من ").append(satsTotal).append("\n");
        if (lastLocation != null) {
            sb.append(String.format(Locale.US,
                    "الموقع: %.6f , %.6f\n", lastLocation.getLatitude(),
                    lastLocation.getLongitude()));
            sb.append("الدقة: ±").append(Math.round(lastLocation.getAccuracy()))
              .append(" م");
            if (lastLocation.hasAltitude()) {
                sb.append("  •  الارتفاع: ")
                  .append(Math.round(lastLocation.getAltitude())).append(" م");
            }
            if (lastLocation.hasSpeed()) {
                sb.append("  •  السرعة: ").append(String.format(Locale.US,
                        "%.1f", lastLocation.getSpeed() * 3.6)).append(" كم/سا");
            }
            sb.append("\n");
        } else {
            sb.append("مازال ما لقاش الموقع: اخرج للهواء الطلق شوية.\n");
        }
        if (azimuth >= 0) {
            sb.append("🧭 البوصلة: ").append(Math.round(azimuth)).append("°  ")
              .append(cardinal(azimuth));
        }
        gpsView.setText(sb.toString().trim());
    }

    private String cardinal(double deg) {
        String[] dirs = {"شمال", "شمال شرق", "شرق", "جنوب شرق",
                "جنوب", "جنوب غرب", "غرب", "شمال غرب"};
        return dirs[(int) Math.round(((deg % 360) / 45.0)) % 8];
    }

    // ================= الحساسات =================

    private static final int[] WANTED_SENSORS = {
            Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY, Sensor.TYPE_PRESSURE,
            Sensor.TYPE_RELATIVE_HUMIDITY, Sensor.TYPE_AMBIENT_TEMPERATURE,
            Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_GYROSCOPE, Sensor.TYPE_STEP_COUNTER
    };

    private void registerSensors() {
        if (sensorManager == null) return;
        Sensor rotation = sensorManager
                .getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (rotation != null) {
            sensorManager.registerListener(this, rotation,
                    SensorManager.SENSOR_DELAY_UI);
        }
        for (int type : WANTED_SENSORS) {
            Sensor s = sensorManager.getDefaultSensor(type);
            if (s != null) {
                sensorManager.registerListener(this, s,
                        SensorManager.SENSOR_DELAY_UI);
            }
        }
        showSensors();
    }

    public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, e.values);
            SensorManager.getOrientation(rotationMatrix, orientation);
            azimuth = (Math.toDegrees(orientation[0]) + 360) % 360;
        } else {
            sensorValues.put(e.sensor.getType(), e.values.clone());
        }
        long now = System.currentTimeMillis();
        if (now - lastSensorUi > 700) {
            lastSensorUi = now;
            showSensors();
            showGps();
        }
    }

    public void onAccuracyChanged(Sensor s, int accuracy) {}

    private void showSensors() {
        StringBuilder sb = new StringBuilder();
        appendSensor(sb, Sensor.TYPE_LIGHT, "💡 الضوء", "لوكس", 0);
        appendSensor(sb, Sensor.TYPE_PROXIMITY, "✋ القرب", "سم", 0);
        appendSensor(sb, Sensor.TYPE_PRESSURE, "🌡 الضغط الجوي", "hPa", 1);
        appendSensor(sb, Sensor.TYPE_RELATIVE_HUMIDITY, "💧 الرطوبة", "%", 0);
        appendSensor(sb, Sensor.TYPE_AMBIENT_TEMPERATURE, "🌡 حرارة الهواء", "°C", 1);
        float[] mag = sensorValues.get(Sensor.TYPE_MAGNETIC_FIELD);
        if (mag != null) {
            double total = Math.sqrt(mag[0] * mag[0] + mag[1] * mag[1]
                    + mag[2] * mag[2]);
            sb.append("🧲 المجال المغناطيسي: ")
              .append(String.format(Locale.US, "%.1f", total)).append(" µT\n");
        }
        float[] acc = sensorValues.get(Sensor.TYPE_ACCELEROMETER);
        if (acc != null) {
            double total = Math.sqrt(acc[0] * acc[0] + acc[1] * acc[1]
                    + acc[2] * acc[2]);
            sb.append("🏃 الحركة (تسارع): ")
              .append(String.format(Locale.US, "%.2f", total)).append(" م/ث²\n");
        }
        appendSensor(sb, Sensor.TYPE_STEP_COUNTER, "👣 الخطوات", "", 0);
        if (sb.length() == 0) sb.append("الحساسات تستنى أول قراءة…");
        sensorView.setText(sb.toString().trim());
    }

    private void appendSensor(StringBuilder sb, int type, String label,
                              String unit, int decimals) {
        float[] v = sensorValues.get(type);
        if (v == null) return;
        sb.append(label).append(": ")
          .append(String.format(Locale.US, "%." + decimals + "f", v[0]));
        if (!unit.isEmpty()) sb.append(" ").append(unit);
        sb.append("\n");
    }

    // ================= إضافات =================

    private void showExtra() {
        PackageManager pm = getPackageManager();
        StringBuilder sb = new StringBuilder();
        sb.append("🔴 الأشعة تحت الحمراء (ريموت): ")
          .append(pm.hasSystemFeature(PackageManager.FEATURE_CONSUMER_IR)
                  ? "موجودة ✅" : "ما بانتش").append("\n");
        NfcAdapter nfc = null;
        try { nfc = NfcAdapter.getDefaultAdapter(this); } catch (Exception ignored) {}
        sb.append("📲 NFC: ").append(nfc == null ? "ما كاش في هذا الهاتف"
                : (nfc.isEnabled() ? "موجود ومشغّل ✅" : "موجود بصح طافي"))
          .append("\n");
        sb.append("🎧 سماعات بالخيط (هوائي FM): ")
          .append(wiredHeadset() ? "مركّبة ✅" : "ماشي مركّبة").append("\n");
        sb.append("📻 راديو FM الأصلي: ");
        String fmPkg = findFmPackage();
        sb.append(fmPkg != null ? fmPkg + " ✅" : "ما لقيناهش").append("\n");
        sb.append("🛰 GPS مدمج: ")
          .append(pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)
                  ? "موجود ✅" : "ما بانش");
        extraView.setText(sb.toString());
    }

    // ================= FM + Shizuku =================

    private void appendShizuku(String msg) {
        runOnUiThread(() -> {
            String cur = shizukuView.getText().toString();
            shizukuView.setText((cur.isEmpty() ? "" : cur + "\n") + msg);
        });
    }

    private void initShizuku() {
        try {
            Shizuku.addBinderReceivedListenerSticky(() -> appendShizuku(
                    "Shizuku مشغّل ✅ (uid=" + safeShizukuUid() + ")"));
            Shizuku.addRequestPermissionResultListener((code, result) -> {
                if (result == PackageManager.PERMISSION_GRANTED) {
                    appendShizuku("صلاحية Shizuku ممنوحة ✅");
                    bindFmService();
                } else {
                    appendShizuku("صلاحية Shizuku ترفضت ❌");
                }
            });
            if (Shizuku.pingBinder()) {
                appendShizuku("Shizuku مشغّل ✅ (uid=" + safeShizukuUid() + ")");
            } else {
                appendShizuku("Shizuku ماشي مشغّل: شغّلو من تطبيق Shizuku "
                        + "باش FM يخدم بلا سماعات.");
            }
        } catch (Throwable t) {
            appendShizuku("Shizuku ما بانش: " + t.getClass().getSimpleName());
        }
    }

    private int safeShizukuUid() {
        try { return Shizuku.getUid(); } catch (Throwable t) { return -1; }
    }

    private void startViaShizuku() {
        try {
            if (!Shizuku.pingBinder()) {
                appendShizuku("Shizuku ماشي مشغّل. شغّلو أولاً ومن بعد عاود.");
                Toast.makeText(this, "شغّل Shizuku أولاً", Toast.LENGTH_LONG).show();
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                appendShizuku("نطلب صلاحية Shizuku… وافق في النافذة.");
                Shizuku.requestPermission(1000);
                return;
            }
            if (fmService == null) {
                bindFmService();
                appendShizuku("نربطو الخدمة… عاود اضغط التشغيل بعد ثواني.");
            } else {
                callFmService(FmUserService.TX_START,
                        (int) Math.round(freq * 1000));
            }
        } catch (Throwable t) {
            appendShizuku("خطأ Shizuku: " + t.getClass().getSimpleName()
                    + " — " + t.getMessage());
        }
    }

    private void bindFmService() {
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(this, FmUserService.class))
                .daemon(false).version(4)
                .processNameSuffix("fm").tag("fmradio");
        Shizuku.bindUserService(args, fmConnection);
    }

    private void stopViaShizuku() {
        if (fmService != null) callFmService(FmUserService.TX_STOP, 0);
        else appendShizuku("الخدمة ماشي مربوطة، ما كاش واش نوقفو.");
    }

    private void callFmService(int code, int arg) {
        new Thread(() -> {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken("com.hak78.fmradiodz.IFmService");
                if (code == FmUserService.TX_START) data.writeInt(arg);
                fmService.transact(code, data, reply, 0);
                reply.readException();
                appendShizuku(reply.readString());
            } catch (RemoteException e) {
                appendShizuku("نداء الخدمة فشل: " + e.getMessage());
            } finally {
                data.recycle();
                reply.recycle();
            }
        }).start();
    }

    private void step(double d) {
        freq = Math.max(87.5, Math.min(108.0, Math.round((freq + d) * 10) / 10.0));
        dial.setProgress((int) Math.round((freq - 87.5) * 10));
        showFreq(); saveFreq(); tryTune();
    }

    private void showFreq() {
        freqView.setText(String.format(Locale.US, "%.1f MHz", freq));
        String name = "—";
        for (int i = 0; i < STATION_FREQ.length; i++) {
            if (Math.abs(STATION_FREQ[i] - freq) < 0.05) name = STATION_NAMES[i];
        }
        stationView.setText(name);
    }

    private void saveFreq() {
        getSharedPreferences("fm", MODE_PRIVATE).edit()
                .putFloat("freq", (float) freq).apply();
    }

    private void probeChip() {
        StringBuilder sb = new StringBuilder();
        PackageManager pm = getPackageManager();
        sb.append("فحص شريحة FM: خاصية راديو البث ")
          .append(pm.hasSystemFeature("android.hardware.broadcastradio")
                  ? "موجودة" : "ما بانتش")
          .append("، صلاحية النظام ")
          .append(checkSelfPermission("android.permission.ACCESS_BROADCAST_RADIO")
                  == PackageManager.PERMISSION_GRANTED ? "ممنوحة" : "مرفوضة (متوقع)")
          .append(".\n");
        try {
            Object rm = getSystemService("radio");
            if (rm == null) {
                sb.append("خدمة الراديو في النظام: ما كاش — الطريق هو Shizuku "
                        + "ولا الراديو الأصلي.");
            } else {
                Method listModules = rm.getClass().getMethod("listModules", List.class);
                List<Object> modules = new ArrayList<>();
                Object status = listModules.invoke(rm, modules);
                sb.append("RadioManager جاوب: status=").append(status)
                  .append("، وحدات=").append(modules.size());
            }
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            sb.append("الوصول المباشر مرفوض (")
              .append(cause.getClass().getSimpleName())
              .append(") — الشريحة مقفولة على تطبيقات النظام، "
                      + "Shizuku هو المفتاح.");
        }
        fmStatusView.setText(sb.toString());
    }

    private boolean wiredHeadset() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (am == null) return false;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                    || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) return true;
        }
        return false;
    }

    private String findFmPackage() {
        PackageManager pm = getPackageManager();
        for (String pkg : FM_PACKAGES) {
            try {
                pm.getPackageInfo(pkg, 0);
                return pkg;
            } catch (PackageManager.NameNotFoundException ignored) {}
        }
        return null;
    }

    private void tryTune() {
        if (tuner == null) return;
        try {
            Method tune = tuner.getClass().getMethod("tune", int.class);
            tune.invoke(tuner, (int) Math.round(freq * 1000));
        } catch (Exception ignored) {}
    }

    private void openBuiltInFm() {
        String pkg = findFmPackage();
        if (pkg == null) {
            Toast.makeText(this, "ما لقيناش تطبيق راديو FM الأصلي",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!wiredHeadset()) {
            Toast.makeText(this, "ركّب السماعات بالخيط أولاً: هي الهوائي 📻",
                    Toast.LENGTH_LONG).show();
        }
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) {
            Toast.makeText(this, "ما قدرناش نفتحو " + pkg, Toast.LENGTH_LONG).show();
            return;
        }
        intent.putExtra("frequency", (int) Math.round(freq * 1000));
        intent.putExtra("freq", freq);
        startActivity(intent);
        Toast.makeText(this, "حط التردد "
                + String.format(Locale.US, "%.1f", freq) + " MHz",
                Toast.LENGTH_LONG).show();
    }

    // ================= واجهة مساعدة =================

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, 10, 0, 10);
        return t;
    }

    private TextView section(String s) {
        TextView t = text(s, 23, Color.rgb(255, 213, 79));
        t.setPadding(0, 34, 0, 6);
        return t;
    }

    private TextView bodyText() {
        return text("…", 18, Color.rgb(230, 240, 230));
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return l;
    }

    private Button bigButton(String s, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(20);
        b.setMinHeight(130);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 8, 0, 8);
        b.setLayoutParams(lp);
        return b;
    }

    private Button halfButton(String s, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(18);
        b.setMinHeight(120);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4, 6, 4, 6);
        b.setLayoutParams(lp);
        return b;
    }

    // ================= دورة الحياة =================

    @Override
    protected void onResume() {
        super.onResume();
        registerSensors();
        if (hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) startGps();
        showCell();
        radar.startSweep();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        if (locationManager != null) {
            try { locationManager.removeUpdates(gpsListener); }
            catch (Exception ignored) {}
        }
        radar.stopSweep();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(wifiReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(btReceiver); } catch (Exception ignored) {}
        stopLeScan();
        BluetoothAdapter adapter = btAdapter();
        try {
            if (adapter != null && adapter.isDiscovering()) adapter.cancelDiscovery();
        } catch (SecurityException ignored) {}
    }

    // ================= الرادار =================

    static class RadarView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private List<float[]> dots = new ArrayList<>();
        private List<Integer> colors = new ArrayList<>();
        private float sweep = 0;
        private boolean sweeping = false;
        private final Handler h = new Handler(Looper.getMainLooper());
        private final Runnable tick = new Runnable() {
            public void run() {
                sweep = (sweep + 3) % 360;
                invalidate();
                if (sweeping) h.postDelayed(this, 50);
            }
        };

        RadarView(Context c) { super(c); }

        void setDots(List<float[]> d, List<Integer> col) {
            dots = new ArrayList<>(d);
            colors = new ArrayList<>(col);
            invalidate();
        }

        void startSweep() {
            if (!sweeping) { sweeping = true; h.post(tick); }
        }

        void stopSweep() {
            sweeping = false;
            h.removeCallbacks(tick);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - 14;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(4, 26, 14));
            canvas.drawCircle(cx, cy, r, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setColor(Color.rgb(46, 125, 50));
            for (int i = 1; i <= 4; i++) {
                canvas.drawCircle(cx, cy, r * i / 4f, paint);
            }
            canvas.drawLine(cx - r, cy, cx + r, cy, paint);
            canvas.drawLine(cx, cy - r, cx, cy + r, paint);

            // خط المسح الدوّار
            double rad = Math.toRadians(sweep);
            paint.setStrokeWidth(5);
            paint.setColor(Color.rgb(105, 240, 174));
            canvas.drawLine(cx, cy,
                    cx + (float) (r * Math.cos(rad)),
                    cy + (float) (r * Math.sin(rad)), paint);

            // النقاط
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < dots.size() && i < colors.size(); i++) {
                float[] d = dots.get(i);
                float dist = d[1] * r;
                float x = cx + (float) (dist * Math.cos(d[0]));
                float y = cy + (float) (dist * Math.sin(d[0]));
                paint.setColor(colors.get(i));
                canvas.drawCircle(x, y, 13, paint);
                paint.setColor(Color.WHITE);
                canvas.drawCircle(x, y, 5, paint);
            }

            paint.setColor(Color.rgb(105, 240, 174));
            canvas.drawCircle(cx, cy, 10, paint);
        }
    }
}
