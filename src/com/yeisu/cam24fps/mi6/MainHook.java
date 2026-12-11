package com.yeisu.cam24fps.mi6;

import android.util.Range;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "Cam24mi6";
    private static final String PKG_CAMERA = "com.android.camera";

    private static final String CLS_ISO = "a1.z0";
    private static final String CLS_ET = "a1.s0";
    private static final String CLS_FPS = "a1.i0";
    private static final String CLS_FPS_IFACE = "a1.z1$a";
    private static final String PREF_FILE = "camera_settings_simple_mode_local_0";
    private static final String PREF_FPS_KEY = "pref_video_sub_fps_key";
    private static final String CLS_ITEM = "com.android.camera.data.data.c";

    private static final int FAKE_RES_ID = 0x7F1FFFFF;
    private static final String ET_24 = "41666666";

    private static volatile boolean sEnabled = true;
    private static volatile boolean sFps = true;
    private static volatile boolean sIso = true;
    private static volatile boolean sEt = true;
    private static volatile String sLoggedFps = "";
    private static volatile String sLoggedSens = "";

    private static volatile long sTouchAt = 0L;
    private static volatile float sTouchY = -1f;
    private static volatile boolean sInternalWrite = false;
    private static volatile boolean sAutoSetDone = false;
    private static final float FPS_ROW_TOP = 700f;
    private static final float FPS_ROW_BOTTOM = 1000f;
    private static volatile int sTraceLeft = 40;

    private static final Map<String, Integer> ISO_FINE = new LinkedHashMap<String, Integer>();

    static {
        ISO_FINE.put("50", 2132019844);
        ISO_FINE.put("64", 2132019847);
        ISO_FINE.put("80", 2132019850);
        ISO_FINE.put("100", 2132019827);
        ISO_FINE.put("125", 2132019830);
        ISO_FINE.put("160", 2132019833);
        ISO_FINE.put("200", 2132019835);
        ISO_FINE.put("250", 2132019837);
        ISO_FINE.put("320", 2132019839);
        ISO_FINE.put("400", 2132019841);
        ISO_FINE.put("500", 2132019845);
        ISO_FINE.put("640", 2132019848);
        ISO_FINE.put("800", 2132019851);
        ISO_FINE.put("1000", 2132019828);
        ISO_FINE.put("1250", 2132019831);
        ISO_FINE.put("1600", 2132019834);
        ISO_FINE.put("2000", 2132019836);
        ISO_FINE.put("2500", 2132019838);
        ISO_FINE.put("3200", 2132019840);
        ISO_FINE.put("4000", 2132019842);
        ISO_FINE.put("5000", 2132019846);
        ISO_FINE.put("6400", 2132019849);
        ISO_FINE.put("12800", 2132019832);
    }

    private static final int ISO_AUTO_RES = 2132019826;

    private static final java.util.HashSet<String> ISO_VALID =
            new java.util.HashSet<String>(java.util.Arrays.asList(
                    "0", "100", "200", "400", "800", "1600"));

    private static boolean getPropBool(String key, boolean def) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            String v = (String) XposedHelpers.callStaticMethod(sp, "get", key, def ? "1" : "0");
            return "1".equals(v) || "true".equalsIgnoreCase(v);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void refreshFlags() {
        sEnabled = getPropBool("persist.cam24.mi6.enable", true);
        sFps = getPropBool("persist.cam24.mi6.fps", true);
        sIso = getPropBool("persist.cam24.mi6.iso", true);
        sEt = getPropBool("persist.cam24.mi6.et", true);
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!PKG_CAMERA.equals(lpparam.packageName)) {
            return;
        }
        refreshFlags();
        log("loaded enable=" + sEnabled + " fps=" + sFps + " iso=" + sIso + " et=" + sEt);
        ClassLoader cl = lpparam.classLoader;

        installSensProbe(cl);
        installIsoHook(cl);
        installEtHook(cl);
        installFpsHook(cl);
    }

    private static void installSensProbe(ClassLoader cl) {
        try {
            final Class<?> cr = XposedHelpers.findClass("android.hardware.camera2.CaptureResult", cl);
            XposedBridge.hookAllMethods(cr, "get", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length != 1) {
                        return;
                    }
                    if (param.args[0] != android.hardware.camera2.CaptureResult.SENSOR_SENSITIVITY) {
                        return;
                    }
                    String v = String.valueOf(param.getResult());
                    if (!sLoggedSens.equals(v)) {
                        sLoggedSens = v;
                        log("actual ISO = " + v);
                    }
                }
            });
            log("sens probe ok");
        } catch (Throwable t) {
            log("sens probe failed: " + t);
        }
    }

    private static void installIsoHook(ClassLoader cl) {

        log("iso fine steps disabled (hw only supports 1EV steps)");
        try {
            final Class<?> iso = XposedHelpers.findClass(CLS_ISO, cl);
            XposedBridge.hookAllMethods(iso, "reInit", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        List<?> items = (List<?>) XposedHelpers.getObjectField(param.thisObject, "mItems");
                        if (items == null) {
                            return;
                        }

                        List<Object> keep = new ArrayList<Object>();
                        StringBuilder sb = new StringBuilder("iso items(" + items.size() + "): ");
                        for (Object it : items) {
                            String n = String.valueOf(XposedHelpers.getObjectField(it, "n"));
                            sb.append(n).append(' ');
                            if (ISO_VALID.contains(n)) {
                                keep.add(it);
                            }
                        }
                        log(sb.toString());
                        if (!keep.isEmpty() && keep.size() != items.size()) {
                            XposedHelpers.setObjectField(param.thisObject, "mItems",
                                    Collections.unmodifiableList(keep));
                            StringBuilder sb2 = new StringBuilder("iso kept(" + keep.size() + "): ");
                            for (Object it : keep) {
                                sb2.append(XposedHelpers.getObjectField(it, "n")).append(' ');
                            }
                            log(sb2.toString());
                        }
                    } catch (Throwable t) {
                        log("iso dump failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            log("iso dump hook failed: " + t);
        }
    }

    @SuppressWarnings("unused")
    private static void rebuildIsoItems(Object self, Class<?> iso) {

        List<?> items = (List<?>) XposedHelpers.getObjectField(self, "mItems");
        if (items == null || items.isEmpty()) {
            return;
        }
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (Object it : items) {
            String v = (String) XposedHelpers.getObjectField(it, "n");
            if ("0".equals(v)) {
                continue;
            }
            int n = parseIntSafe(v);
            if (n > 0) {
                min = Math.min(min, n);
                max = Math.max(max, n);
            }
        }
        if (min == Integer.MAX_VALUE || max <= min) {
            return;
        }
        Class<?> itemCls = XposedHelpers.findClass(CLS_ITEM, iso.getClassLoader());
        List<Object> rebuilt = new ArrayList<Object>();
        rebuilt.add(XposedHelpers.newInstance(itemCls,
                new Class<?>[]{int.class, int.class, int.class, String.class},
                -1, -1, ISO_AUTO_RES, "0"));
        for (Map.Entry<String, Integer> e : ISO_FINE.entrySet()) {
            int n = parseIntSafe(e.getKey());
            if (n >= min && n <= max) {
                rebuilt.add(XposedHelpers.newInstance(itemCls,
                        new Class<?>[]{int.class, int.class, int.class, String.class},
                        -1, -1, e.getValue(), e.getKey()));
            }
        }
        XposedHelpers.setObjectField(self, "mItems", Collections.unmodifiableList(rebuilt));
        log("iso items -> " + rebuilt.size() + " (" + min + "~" + max + ")");
    }

    private static void installEtHook(ClassLoader cl) {
        try {
            final Class<?> et = XposedHelpers.findClass(CLS_ET, cl);

            XposedBridge.hookAllMethods(et, "checkValueValid", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    refreshFlags();
                    if (!sEnabled || !sEt) {
                        return;
                    }
                    Object v = param.args.length > 1 ? param.args[1] : null;
                    if (ET_24.equals(v)) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });

            XposedBridge.hookAllMethods(et, "getValueDisplayString", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length == 2 && ET_24.equals(param.args[1])) {
                        param.setResult(FAKE_RES_ID);
                    }
                }
            });

            XposedBridge.hookAllMethods(et, "reInit", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    refreshFlags();
                    if (!sEnabled || !sEt) {
                        return;
                    }
                    try {
                        insertEt24(param.thisObject, et);
                    } catch (Throwable t) {
                        log("et reInit failed: " + t);
                    }
                }
            });

            XC_MethodHook resHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object id = param.args.length > 0 ? param.args[0] : null;
                    if (id instanceof Integer && (Integer) id == FAKE_RES_ID) {
                        param.setResult("1/24");
                    }
                }
            };
            Class<?> res = XposedHelpers.findClass("android.content.res.Resources", cl);
            XposedBridge.hookAllMethods(res, "getString", resHook);
            XposedBridge.hookAllMethods(res, "getText", resHook);

            try {
                Class<?> miuiRes = XposedHelpers.findClass("android.content.res.MiuiResources", cl);
                XposedBridge.hookAllMethods(miuiRes, "getString", resHook);
                XposedBridge.hookAllMethods(miuiRes, "getText", resHook);
                log("MiuiResources hook ok");
            } catch (Throwable t2) {
                log("MiuiResources hook failed: " + t2);
            }
            log("et hook installed");
        } catch (Throwable t) {
            log("et hook failed: " + t);
        }
    }

    private static void insertEt24(Object self, Class<?> etCls) {
        List<?> items = (List<?>) XposedHelpers.getObjectField(self, "mItems");
        if (items == null || items.isEmpty()) {
            return;
        }
        for (Object it : items) {
            if (ET_24.equals(XposedHelpers.getObjectField(it, "n"))) {
                return;
            }
        }
        Class<?> itemCls = XposedHelpers.findClass(CLS_ITEM, etCls.getClassLoader());
        Object item = XposedHelpers.newInstance(itemCls,
                new Class<?>[]{int.class, int.class, int.class, String.class},
                -1, -1, FAKE_RES_ID, ET_24);

        long target = Long.parseLong(ET_24);
        List<Object> rebuilt = new ArrayList<Object>(items.size() + 1);
        boolean inserted = false;
        for (Object it : items) {
            if (!inserted) {
                String v = (String) XposedHelpers.getObjectField(it, "n");
                if (isNumeric(v) && Long.parseLong(v) > target) {
                    rebuilt.add(item);
                    inserted = true;
                }
            }
            rebuilt.add(it);
        }
        if (!inserted) {
            rebuilt.add(item);
        }
        XposedHelpers.setObjectField(self, "mItems", Collections.unmodifiableList(rebuilt));
        log("et items -> " + rebuilt.size() + " (added 1/24)");
    }

    private static void installFpsHook(ClassLoader cl) {
        installFpsListHook(cl);
        installFpsWriteGuard(cl);
        try {
            Class<?> builder = XposedHelpers.findClass("android.hardware.camera2.CaptureRequest$Builder", cl);
            XposedBridge.hookAllMethods(builder, "set", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    refreshFlags();
                    if (!sEnabled || !sFps) {
                        return;
                    }
                    if (param.args.length != 2) {
                        return;
                    }
                    Object keyObj = param.args[0];
                    boolean isFpsKey = keyObj == android.hardware.camera2.CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE;
                    if (!isFpsKey) {
                        String ks = String.valueOf(keyObj);
                        if (ks.toLowerCase().contains("aetargetfpsrange")) {
                            isFpsKey = true;
                        }
                    }
                    if (!isFpsKey) {
                        return;
                    }
                    if (!want24Fps()) {
                        return;
                    }
                    Object cur = param.args[1];
                    if (cur instanceof Range) {
                        Range<?> r = (Range<?>) cur;
                        if (Integer.valueOf(24).equals(r.getLower())
                                && Integer.valueOf(24).equals(r.getUpper())) {
                            return;
                        }
                    }
                    param.args[1] = new Range<Integer>(24, 24);
                }
            });
            log("fps hook installed");
        } catch (Throwable t) {
            log("fps hook failed: " + t);
        }
    }

    private static void installFpsListHook(ClassLoader cl) {
        try {
            Class<?> i0 = XposedHelpers.findClass(CLS_FPS, cl);
            Class<?> iface = XposedHelpers.findClass(CLS_FPS_IFACE, cl);
            XposedHelpers.findAndHookMethod(i0, "c",
                    android.util.SparseBooleanArray.class, iface, int.class,
                    android.util.SparseBooleanArray.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            refreshFlags();
                            if (!sEnabled || !sFps) {
                                return;
                            }
                            try {
                                android.util.SparseBooleanArray sb =
                                        (android.util.SparseBooleanArray) param.args[0];
                                android.util.SparseBooleanArray sb2 =
                                        (android.util.SparseBooleanArray) param.args[3];
                                int modePart = (Integer) param.args[2];
                                int n = sb.size();
                                for (int i = 0; i < n; i++) {
                                    int k = sb.keyAt(i);
                                    int fps = k & 0xFF;
                                    if (fps == 30 && sb.get(k, false)) {
                                        sb.put((k & ~0xFF) | 24, true);
                                        log("fps list: add 24 (key 0x" + Integer.toHexString(k) + ")");
                                    }
                                }
                                if (sb2 != null) {
                                    sb2.put(modePart | 24, true);
                                }
                            } catch (Throwable t) {
                                log("fps list patch failed: " + t);
                            }
                        }
                    });
            XposedBridge.hookAllMethods(i0, "checkValueValid", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object v = param.args.length > 1 ? param.args[1] : null;
                    if ("24".equals(v)) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });

            try {
                Class<?> base = XposedHelpers.findClass("com.android.camera.data.data.b", cl);
                XposedBridge.hookAllMethods(base, "setComponentValue", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!CLS_FPS.equals(param.thisObject.getClass().getName())) {
                            return;
                        }
                        log("i0 setComponentValue -> " + (param.args.length > 1 ? param.args[1] : "?"));
                    }
                });
                XposedBridge.hookAllMethods(base, "getComponentValue", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!CLS_FPS.equals(param.thisObject.getClass().getName())) {
                            return;
                        }
                        String r = String.valueOf(param.getResult());
                        if (!sLoggedFps.equals(r)) {
                            sLoggedFps = r;
                            log("i0 getComponentValue = " + r);
                        }
                    }
                });
                log("i0 diag hooks ok");
            } catch (Throwable t) {
                log("i0 diag failed: " + t);
            }

            XposedBridge.hookAllMethods(i0, "c", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        List<?> items = (List<?>) XposedHelpers.getObjectField(param.thisObject, "mItems");
                        if (items == null) {
                            return;
                        }
                        StringBuilder sb = new StringBuilder("items(" + items.size() + "): ");
                        for (Object it : items) {
                            String n = String.valueOf(XposedHelpers.getObjectField(it, "n"));
                            if ("24".equals(n)) {

                                XposedHelpers.setBooleanField(it, "q", Boolean.FALSE);
                                XposedHelpers.setBooleanField(it, "s", Boolean.FALSE);
                            }
                            sb.append("[n=").append(n)
                              .append(" q=").append(XposedHelpers.getObjectField(it, "q"))
                              .append(" s=").append(XposedHelpers.getObjectField(it, "s"))
                              .append("] ");
                        }
                        log(sb.toString());

                    } catch (Throwable t) {
                        log("dump items failed: " + t);
                    }
                }
            });

            String[] prefHolders = {
                    "com.android.camera.data.data.b",
                    "tf.a",
                    "com.android.camera.data.data.DataItemBase"
            };
            for (String holder : prefHolders) {
                try {
                    Class<?> hc = XposedHelpers.findClass(holder, cl);
                    XposedBridge.hookAllMethods(hc, "getString", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!sEnabled || !sFps) {
                                return;
                            }
                            Object k = param.args.length > 0 ? param.args[0] : null;
                            if (PREF_FPS_KEY.equals(k)) {
                                param.setResult(want24Fps() ? "24" : "30");
                            }
                        }
                    });
                    log("pref read hook ok: " + holder);
                } catch (Throwable t) {
                    log("pref read hook skip " + holder + ": " + t);
                }
            }

            try {
                XposedHelpers.findAndHookMethod(i0, "d", int.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!sEnabled || !sFps) {
                            return;
                        }
                        Object r = param.getResult();
                        String rs = String.valueOf(r);
                        if (!sLoggedFps.equals("d:" + rs)) {
                            sLoggedFps = "d:" + rs;
                            log("i0.d = " + rs);
                        }
                        if (want24Fps() && "30".equals(rs)) {
                            param.setResult("24");
                        }
                    }
                });
                log("i0.d hook ok");
            } catch (Throwable t) {
                log("i0.d hook failed: " + t);
            }

            XC_MethodHook forceVal = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {

                    if (!CLS_FPS.equals(param.thisObject.getClass().getName())) {
                        return;
                    }
                    Object r = param.getResult();
                    String rs = String.valueOf(r);
                    if (!sLoggedFps.equals(rs)) {
                        sLoggedFps = rs;
                        log("i0.getComponentValue = " + rs);
                    }
                    if (sEnabled && sFps && want24Fps() && !"24".equals(rs)) {
                        param.setResult("24");
                    }
                }
            };
            int hooked = XposedBridge.hookAllMethods(i0, "getComponentValue", forceVal).size();
            log("i0.getComponentValue hooked = " + hooked);
            try {
                Class<?> base = XposedHelpers.findClass("com.android.camera.data.data.b", cl);
                int n2 = XposedBridge.hookAllMethods(base, "getComponentValue", forceVal).size();
                log("base.getComponentValue hooked = " + n2);
            } catch (Throwable t) {
                log("base getComponentValue hook skip: " + t);
            }
            log("fps list hook installed");
        } catch (Throwable t) {
            log("fps list hook failed: " + t);
        }
    }

    private static void installFpsWriteGuard(ClassLoader cl) {
        try {
            final Class<?> view = XposedHelpers.findClass("android.view.View", cl);
            XposedBridge.hookAllMethods(view, "onTouchEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Object ev = param.args.length > 0 ? param.args[0] : null;
                        if (ev == null) {
                            return;
                        }
                        Object action = XposedHelpers.callMethod(ev, "getAction");
                        if (action instanceof Integer && (Integer) action == 1) {
                            Object y = XposedHelpers.callMethod(ev, "getRawY");
                            if (y instanceof Float) {
                                sTouchY = (Float) y;
                                sTouchAt = System.currentTimeMillis();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });

            XC_MethodHook guard = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    refreshFlags();
                    if (!sEnabled || !sFps) {
                        return;
                    }
                    Object v = param.args.length > 1 ? param.args[1] : null;
                    if (!"24".equals(v) && !"30".equals(v)) {
                        return;
                    }
                    if (sInternalWrite) {
                        return;
                    }
                    if (isFpsRowTap()) {
                        return;
                    }
                    log("block system fps write " + v);
                    param.setResult(null);
                }
            };

            try {
                Class<?> editor = XposedHelpers.findClass(
                        "android.app.SharedPreferencesImpl$EditorImpl", cl);
                XposedBridge.hookAllMethods(editor, "putString", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        refreshFlags();
                        if (!sEnabled || !sFps) {
                            return;
                        }
                        if (!PREF_FPS_KEY.equals(param.args[0])) {
                            return;
                        }
                        if (!"30".equals(param.args[1])) {
                            return;
                        }
                        if (isFpsRowTap()) {
                            return;
                        }
                        log("block pref write 30 -> 24");
                        param.args[1] = "24";
                    }
                });
                log("pref write guard ok");
            } catch (Throwable t) {
                log("pref write guard failed: " + t);
            }

            String[] owners = {CLS_FPS, "com.android.camera.data.data.b"};
            for (String owner : owners) {
                try {
                    Class<?> c = XposedHelpers.findClass(owner, cl);
                    int n = XposedBridge.hookAllMethods(c, "setComponentValue", guard).size();
                    log("fps write guard " + owner + " hooked=" + n);
                } catch (Throwable t) {
                    log("fps write guard skip " + owner + ": " + t);
                }
            }
        } catch (Throwable t) {
            log("fps write guard failed: " + t);
        }
    }

    private static boolean isFpsRowTap() {
        if (System.currentTimeMillis() - sTouchAt > 600L) {
            return false;
        }
        if (sTouchY < FPS_ROW_TOP || sTouchY > FPS_ROW_BOTTOM) {
            return false;
        }
        sTouchAt = 0L;
        return true;
    }

    private static boolean want24Fps() {
        try {
            android.app.Application app = android.app.AndroidAppHelper.currentApplication();
            if (app == null) {
                return true;
            }
            android.content.SharedPreferences sp =
                    app.getSharedPreferences(PREF_FILE, android.content.Context.MODE_PRIVATE);
            String v = sp.getString(PREF_FPS_KEY, "30");
            return "24".equals(v);
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.length() == 0) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void log(String msg) {
        XposedBridge.log(TAG + ": " + msg);
    }
}
