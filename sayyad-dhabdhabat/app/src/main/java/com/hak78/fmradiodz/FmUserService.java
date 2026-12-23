package com.hak78.fmradiodz;

import android.content.Context;
import android.os.Binder;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * خدمة تشتغل عبر Shizuku بهوية shell (uid 2000) أو root (uid 0).
 *
 * علاش تنفع؟ صلاحية ACCESS_BROADCAST_RADIO هي signature/privileged،
 * بصح حزمة com.android.shell تعلنها، يعني عملية بهوية shell عندها
 * الصلاحية، وخدمة broadcastradio تقبل نداءاتها. التطبيق العادي
 * وحدو مرفوض، بصح كودنا هنا يشتغل كـ shell عبر Shizuku UserService.
 *
 * البروتوكول يدوي بلا AIDL: 1=فحص، 2=تشغيل (int kHz)، 3=إيقاف،
 * 16777115=destroy تاع Shizuku.
 */
public class FmUserService extends Binder {

    public static final int TX_PROBE = 1;
    public static final int TX_START = 2;
    public static final int TX_STOP = 3;
    private static final int TX_DESTROY = 16777115;
    private static final String DESCRIPTOR = "com.hak78.fmradiodz.IFmService";

    private final Context context;
    private static Object tuner; // RadioTuner يبقى حي باش الصوت يكمل

    public FmUserService() {
        this.context = null;
    }

    public FmUserService(Context context) {
        this.context = context;
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
            throws RemoteException {
        if (code == TX_DESTROY) {
            stopTuner();
            System.exit(0);
            return true;
        }
        data.enforceInterface(DESCRIPTOR);
        String result;
        switch (code) {
            case TX_PROBE:
                result = probe();
                break;
            case TX_START:
                result = start(data.readInt());
                break;
            case TX_STOP:
                result = stop();
                break;
            default:
                return super.onTransact(code, data, reply, flags);
        }
        reply.writeNoException();
        reply.writeString(result);
        return true;
    }

    @Override
    public String getInterfaceDescriptor() {
        return DESCRIPTOR;
    }

    private String probe() {
        StringBuilder sb = new StringBuilder();
        sb.append("عملية Shizuku: uid=").append(Process.myUid())
          .append(Process.myUid() == 0 ? " (root)" :
                  Process.myUid() == 2000 ? " (shell)" : "")
          .append("\n");
        sb.append(radioManagerProbe());
        sb.append(shell("service list | grep -iE 'radio|fm' | head -20",
                "خدمات radio/fm"));
        sb.append(shell("getprop | grep -iE 'fm|antenna' | head -20",
                "خصائص fm/antenna"));
        sb.append(shell("ls -l /dev/radio0 /dev/fm* 2>&1 | head -5",
                "أجهزة FM"));
        return sb.toString();
    }

    private Object radioManager() {
        if (context == null) return null;
        try {
            return context.getSystemService("radio");
        } catch (Throwable t) {
            return null;
        }
    }

    private String radioManagerProbe() {
        StringBuilder sb = new StringBuilder();
        Object rm = radioManager();
        if (rm == null) {
            sb.append("RadioManager (خدمة radio): ما كاش في هذا الهاتف\n");
            return sb.toString();
        }
        try {
            Method listModules = rm.getClass().getMethod("listModules", List.class);
            List<Object> modules = new ArrayList<>();
            Object status = listModules.invoke(rm, modules);
            sb.append("RadioManager كـ shell: status=").append(status)
              .append("، وحدات FM=").append(modules.size()).append("\n");
            for (Object m : modules) {
                sb.append("  وحدة: ").append(describeModule(m)).append("\n");
            }
            if (modules.isEmpty()) {
                sb.append("يعني خدمة AOSP ما عندهاش وحدة FM مسجلة؛ ")
                  .append("MIUI غالباً يستعمل مسار Qualcomm/MIUI الخاص.\n");
            }
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            sb.append("RadioManager رفض حتى كـ shell: ")
              .append(c.getClass().getSimpleName())
              .append(" — ").append(c.getMessage()).append("\n");
        }
        return sb.toString();
    }

    private String describeModule(Object m) {
        try {
            Method getId = m.getClass().getMethod("getId");
            Method getType = m.getClass().getMethod("getType");
            return "id=" + getId.invoke(m) + " type=" + getType.invoke(m);
        } catch (Throwable t) {
            return String.valueOf(m);
        }
    }

    private String start(int freqKhz) {
        StringBuilder sb = new StringBuilder();
        sb.append("تشغيل ").append(freqKhz / 1000.0).append(" MHz بلا سماعات:\n");

        // 1) الطريق الرسمية: RadioManager كـ shell (عندو الصلاحية)
        String aosp = tryAospTuner(freqKhz);
        sb.append(aosp);
        if (aosp.contains("✅")) return sb.toString();

        // 2) خصائص الهوائي الداخلي (Qualcomm/MIUI)
        sb.append(shell("setprop hw.fm.internal_antenna true; "
                + "getprop hw.fm.internal_antenna", "hw.fm.internal_antenna"));
        sb.append(shell("setprop persist.vendor.fm.internal_antenna true; "
                + "getprop persist.vendor.fm.internal_antenna",
                "persist.vendor.fm.internal_antenna"));

        // 3) محاولة منح الصلاحية للتطبيق (متوقع تترفض: signature)
        sb.append(shell("pm grant com.hak78.fmradiodz "
                + "android.permission.ACCESS_BROADCAST_RADIO",
                "pm grant ACCESS_BROADCAST_RADIO"));

        // 4) خدعة بث السماعات + فتح راديو MIUI الأصلي
        sb.append(shell("am broadcast -a android.intent.action.HEADSET_PLUG "
                + "--ei state 1 --es name wired --ei microphone 0",
                "بث HEADSET_PLUG state=1"));
        sb.append(shell("monkey -p com.miui.fm "
                + "-c android.intent.category.LAUNCHER 1",
                "فتح com.miui.fm"));
        sb.append("إذا فتح راديو MIUI وما طلبش السماعات، حط التردد ")
          .append(freqKhz / 1000.0)
          .append(" MHz واسمع؛ الاستقبال بالهوائي الداخلي ضعيف، ")
          .append("المحطات القوية برك تبان.\n");
        return sb.toString();
    }

    private String tryAospTuner(int freqKhz) {
        Object rm = radioManager();
        if (rm == null) return "• RadioManager: ما كاش خدمة radio\n";
        try {
            Method listModules = rm.getClass().getMethod("listModules", List.class);
            List<Object> modules = new ArrayList<>();
            listModules.invoke(rm, modules);
            if (modules.isEmpty()) {
                return "• RadioManager: ما كاش وحدة FM مسجلة في AOSP\n";
            }
            int moduleId = (Integer) modules.get(0).getClass()
                    .getMethod("getId").invoke(modules.get(0));

            Class<?> fmBandConfig = Class.forName(
                    "android.hardware.radio.RadioManager$FmBandConfig");
            Constructor<?> ctor = fmBandConfig.getConstructor(
                    int.class, int.class, int.class, int.class);
            // region ITU_1=0, 87.5–108.0 MHz, spacing 100 kHz
            Object config = ctor.newInstance(0, 87500, 108000, 100);

            Class<?> bandConfig = Class.forName(
                    "android.hardware.radio.RadioManager$BandConfig");
            Class<?> callback = Class.forName(
                    "android.hardware.radio.RadioTuner$Callback");
            Method openTuner = rm.getClass().getMethod("openTuner",
                    int.class, bandConfig, boolean.class, callback,
                    android.os.Handler.class);
            stopTuner();
            tuner = openTuner.invoke(rm, moduleId, config, true, null,
                    new android.os.Handler(Looper.getMainLooper()));
            if (tuner == null) {
                return "• RadioManager.openTuner رجع null\n";
            }
            tuner.getClass().getMethod("tune", int.class).invoke(tuner, freqKhz);
            try {
                tuner.getClass().getMethod("setMute", boolean.class)
                        .invoke(tuner, false);
            } catch (Throwable ignored) {}
            return "✅ الشريحة تفتحت عبر RadioManager كـ shell وتضبطت على "
                    + (freqKhz / 1000.0) + " MHz\n";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "• RadioManager فشل: " + c.getClass().getSimpleName()
                    + " — " + c.getMessage() + "\n";
        }
    }

    private String stop() {
        stopTuner();
        StringBuilder sb = new StringBuilder("توقف الراديو.\n");
        sb.append(shell("am broadcast -a android.intent.action.HEADSET_PLUG "
                + "--ei state 0 --es name wired --ei microphone 0",
                "بث HEADSET_PLUG state=0"));
        return sb.toString();
    }

    private void stopTuner() {
        if (tuner != null) {
            try {
                tuner.getClass().getMethod("close").invoke(tuner);
            } catch (Throwable ignored) {}
            tuner = null;
        }
    }

    /** ينفذ أمر shell بهوية هذه العملية (shell/root) ويرجع النتيجة مختصرة. */
    private String shell(String cmd, String label) {
        StringBuilder out = new StringBuilder();
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream()));
            BufferedReader e = new BufferedReader(
                    new InputStreamReader(p.getErrorStream()));
            String line;
            int lines = 0;
            while ((line = r.readLine()) != null && lines < 20) {
                out.append(line).append("\n");
                lines++;
            }
            while ((line = e.readLine()) != null && lines < 20) {
                out.append(line).append("\n");
                lines++;
            }
            int exit = p.waitFor();
            String body = out.toString().trim();
            return "• " + label + " (exit=" + exit + ")"
                    + (body.isEmpty() ? "\n" : ":\n" + body + "\n");
        } catch (Throwable t) {
            return "• " + label + ": فشل " + t.getClass().getSimpleName() + "\n";
        }
    }
}
