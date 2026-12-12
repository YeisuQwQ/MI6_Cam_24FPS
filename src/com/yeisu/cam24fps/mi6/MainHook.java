package com.yeisu.cam24fps.mi6;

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
    private static final String CLS_ITEM = "com.android.camera.data.data.c";

    private static final int FAKE_RES_ID = 0x7F1FFFFF;
    private static final String ET_24 = "41666666";

    private static volatile boolean sEnabled = true;
    private static volatile boolean sIso = true;
    private static volatile boolean sEt = true;
    private static volatile String sLoggedSens = "";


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
        sIso = getPropBool("persist.cam24.mi6.iso", true);
        sEt = getPropBool("persist.cam24.mi6.et", true);
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!PKG_CAMERA.equals(lpparam.packageName)) {
            return;
        }
        refreshFlags();
        log("loaded enable=" + sEnabled + " iso=" + sIso + " et=" + sEt);
        ClassLoader cl = lpparam.classLoader;

        installSensProbe(cl);
        installIsoHook(cl);
        installEtHook(cl);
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
