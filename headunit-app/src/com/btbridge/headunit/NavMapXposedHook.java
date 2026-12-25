package com.btbridge.headunit;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Self-contained LSPosed module hook scoped strictly to com.nhn.android.nmap.
 *  - On Home Map card ("BtHeadunitNav") with Mode C: hides overlays via INVISIBLE + alpha=0.
 *  - On Fullscreen container ("BtHeadunitExt") with Full ccNC HUD: keeps Compose layer
 *    VISIBLE at alpha=0 so AccessibilityNodeInfo & ACTION_CLICK stay 100% live while our
 *    ccNC HUD renders natively on top.
 *  - Instantly restores alpha=1, VISIBLE on display 0 or whenever HUD is inactive/revealed.
 */
public final class NavMapXposedHook implements IXposedHookLoadPackage {
    private static final String TAG = "BtHeadunitHook";
    private static final String NMAP_PKG = "com.nhn.android.nmap";
    private static final String PROVIDER_URI = "content://com.btbridge.headunit.mapdisplay";
    private static final String METHOD_CARD_STATE = "card_clean_state";
    private static final String METHOD_REPORT_ACTIVE = "report_hook_active";
    private static final String METHOD_REPORT_LANE = "report_lane";
    private static final String METHOD_REPORT_TURN = "report_turn";
    private static final String METHOD_REPORT_SAFETY = "report_safety";
    private static final String METHOD_REPORT_SEARCH = "report_search";
    private static final String CARD_DISPLAY_NAME = "BtHeadunitNav";
    private static final String EXT_DISPLAY_NAME = "BtHeadunitExt";

    private static volatile boolean sReported = false;
    private static volatile long sLastCheckMs = 0L;
    private static volatile int sCachedMode = 0;
    private static volatile int sCachedCardDispId = -1;
    private static volatile int sCachedExtDispId = -1;
    private static volatile boolean sCachedHideExt = false;
    private static volatile String sLastLanePayload = null;
    private static volatile long sLastLaneSendMs = 0L;
    private static volatile String sLastTurnPayload = null;
    private static volatile long sLastTurnSendMs = 0L;
    private static volatile String sLastSafetyPayload = null;
    private static volatile long sLastSafetySendMs = 0L;
    private static volatile boolean sLoggedGuidanceFire = false;
    private static volatile Context sAppContext;
    private static volatile Handler sMain;
    private static volatile WeakReference<Activity> sCurrentActivity = new WeakReference<>(null);
    private static volatile boolean sPollScheduled = false;
    private static final Object SEARCH_LOCK = new Object();
    private static final LinkedHashMap<String, JSONObject> sSearchBatch = new LinkedHashMap<>();
    private static volatile String sCurrentSearchQuery = "";
    private static volatile Runnable sSearchFlushRunnable;
    private static volatile long sLastSearchSendMs = 0L;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !NMAP_PKG.equals(lpparam.packageName)) return;
        Log.i(TAG, "Loaded hook inside " + lpparam.packageName);

        XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof Activity) {
                    Activity act = (Activity) param.thisObject;
                    sCurrentActivity = new WeakReference<>(act);
                    scheduleSync(act, true);
                }
            }
        });

        XposedHelpers.findAndHookMethod(Activity.class, "onWindowFocusChanged", boolean.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof Activity && Boolean.TRUE.equals(param.args[0])) {
                    Activity act = (Activity) param.thisObject;
                    sCurrentActivity = new WeakReference<>(act);
                    scheduleSync(act, false);
                }
            }
        });

        XposedHelpers.findAndHookMethod(Activity.class, "onMultiWindowModeChanged", boolean.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof Activity) {
                    scheduleSync((Activity) param.thisObject, true);
                }
            }
        });

        hookGuidanceLane(lpparam.classLoader);
        hookSearchResults(lpparam.classLoader);
    }

    private static void hookSearchResults(ClassLoader cl) {
        // 1. Hook WebSearchResultItem.toWebSearchPoi() -> captures renewal search map items + fuel marker labels!
        try {
            Class<?> itemCls = XposedHelpers.findClass(
                    "com.naver.map.core.search.renewal.list.WebSearchResultItem", cl);
            XposedHelpers.findAndHookMethod(itemCls, "toWebSearchPoi", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object item = param.thisObject;
                        if (item == null) return;
                        String id = safeStr(invokeNoArg(item, "getId"));
                        String name = safeStr(invokeNoArg(item, "getName"));
                        double x = safeDouble(invokeNoArg(item, "getX"));
                        double y = safeDouble(invokeNoArg(item, "getY"));
                        String label = "";
                        String stylePreset = "";
                        try {
                            Object ml = invokeNoArg(item, "getMarkerLabel");
                            if (ml != null) {
                                label = safeStr(invokeNoArg(ml, "getText"));
                                stylePreset = safeStr(invokeNoArg(ml, "getStylePreset"));
                            }
                        } catch (Throwable ignored) {}
                        if (name.isEmpty() && label.isEmpty()) return;
                        JSONObject o = new JSONObject();
                        o.put("src", "wsri");
                        o.put("id", id);
                        o.put("name", name);
                        o.put("lng", x);
                        o.put("lat", y);
                        o.put("label", label);
                        o.put("preset", stylePreset);
                        enqueueSearchItem(id.isEmpty() ? (name + "_" + y + "_" + x) : id, o);
                        Log.i(TAG, "SEARCH_WSRI id=" + id + " name=" + name + " (" + y + "," + x + ") lbl=" + label);
                    } catch (Throwable t) {
                        Log.w(TAG, "wsri hook err: " + t.getMessage());
                    }
                }
            });
            Log.i(TAG, "Hooked WebSearchResultItem.toWebSearchPoi");
        } catch (Throwable t) {
            Log.w(TAG, "hook WebSearchResultItem failed: " + t.getMessage());
        }

        // 2. Hook SearchResultMapModel.r(int, List) -> captures legacy/native search POI lists (PlacePoi w/ gasPrice!)
        try {
            Class<?> mapModelCls = XposedHelpers.findClass(
                    "com.naver.map.core.search.SearchResultMapModel", cl);
            XposedHelpers.findAndHookMethod(mapModelCls, "r", int.class, List.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        List<?> list = (param.args.length > 1 && param.args[1] instanceof List)
                                ? (List<?>) param.args[1] : null;
                        if (list == null || list.isEmpty()) return;
                        Log.i(TAG, "SEARCH_MAPMODEL count=" + list.size() + " cls=" + list.get(0).getClass().getName());
                        for (Object obj : list) {
                            JSONObject o = extractPoiObject(obj);
                            if (o != null) {
                                String key = o.optString("id", o.optString("name", ""));
                                enqueueSearchItem(key, o);
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "SearchResultMapModel.r err: " + t.getMessage());
                    }
                }
            });
            Log.i(TAG, "Hooked SearchResultMapModel.r");
        } catch (Throwable t) {
            Log.w(TAG, "hook SearchResultMapModel.r failed: " + t.getMessage());
        }

        // 3. Probe CustomWebView.loadUrl(String) to observe renewal search web pages
        try {
            Class<?> wvCls = XposedHelpers.findClass(
                    "com.naver.map.core.webview.bridge.CustomWebView", cl);
            XposedHelpers.findAndHookMethod(wvCls, "loadUrl", String.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    String u = param.args.length > 0 && param.args[0] instanceof String
                            ? (String) param.args[0] : "";
                    if (!u.isEmpty() && !u.startsWith("javascript:")) {
                        handleSearchWebUrl(u);
                        Log.i(TAG, "SEARCH_WV_URL " + (u.length() > 180 ? u.substring(0, 180) : u));
                    }
                }
            });
            XposedHelpers.findAndHookMethod(wvCls, "loadUrl", String.class, Map.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    String u = param.args.length > 0 && param.args[0] instanceof String
                            ? (String) param.args[0] : "";
                    if (!u.isEmpty() && !u.startsWith("javascript:")) {
                        handleSearchWebUrl(u);
                        Log.i(TAG, "SEARCH_WV_URL2 " + (u.length() > 180 ? u.substring(0, 180) : u));
                    }
                }
            });
            Log.i(TAG, "Hooked CustomWebView.loadUrl");
        } catch (Throwable t) {
            Log.w(TAG, "hook CustomWebView.loadUrl failed: " + t.getMessage());
        }
    }

    private static JSONObject extractPoiObject(Object obj) {
        if (obj == null) return null;
        try {
            String name = readFieldStr(obj, "name");
            if (name.isEmpty()) name = safeStr(invokeNoArg(obj, "getName"));
            if (name.isEmpty()) return null;
            String id = readFieldStr(obj, "id");
            if (id.isEmpty()) id = safeStr(invokeNoArg(obj, "getId"));
            String road = readFieldStr(obj, "roadAddress");
            String addr = readFieldStr(obj, "address");
            if (addr.isEmpty()) addr = safeStr(invokeNoArg(obj, "getAddress"));
            String tel = readFieldStr(obj, "tel");
            double lng = readFieldDouble(obj, "x");
            double lat = readFieldDouble(obj, "y");
            String thum = readFieldStr(obj, "thumUrl");
            JSONObject o = new JSONObject();
            o.put("src", "poi");
            o.put("id", id);
            o.put("name", name);
            o.put("road", road);
            o.put("addr", addr);
            o.put("tel", tel);
            o.put("lng", lng);
            o.put("lat", lat);
            o.put("thum", thum);
            Object gp = readFieldObj(obj, "gasPrice");
            if (gp != null) {
                o.put("gas", readFieldStr(gp, "gasoline"));
                o.put("pgas", readFieldStr(gp, "premiumGasoline"));
                o.put("dsl", readFieldStr(gp, "diesel"));
                o.put("lpg", readFieldStr(gp, "lpgPrice"));
                o.put("self", Boolean.TRUE.equals(readFieldObj(gp, "isSelf")));
                o.put("minP", Boolean.TRUE.equals(readFieldObj(gp, "isMinPrice")));
                Object comp = readFieldObj(gp, "gasCompany");
                if (comp != null) o.put("brand", readFieldStr(comp, "name"));
            }
            return o;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void handleSearchWebUrl(String url) {
        if (url == null || !url.contains("place.naver.com/place/list")) return;
        try {
            String q = Uri.parse(url).getQueryParameter("query");
            if (q == null) q = "";
            q = q.trim();
            synchronized (SEARCH_LOCK) {
                if (!q.equals(sCurrentSearchQuery)) {
                    sCurrentSearchQuery = q;
                    sSearchBatch.clear();
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void enqueueSearchItem(String key, JSONObject o) {
        if (key == null || key.isEmpty() || o == null) return;
        synchronized (SEARCH_LOCK) {
            sSearchBatch.put(key, o);
            if (sSearchBatch.size() > 60) {
                String first = sSearchBatch.keySet().iterator().next();
                sSearchBatch.remove(first);
            }
        }
        Handler h = sMain != null ? sMain : new Handler(Looper.getMainLooper());
        if (sSearchFlushRunnable == null) {
            sSearchFlushRunnable = () -> {
                JSONObject wrap = new JSONObject();
                JSONArray arr = new JSONArray();
                try {
                    synchronized (SEARCH_LOCK) {
                        wrap.put("query", sCurrentSearchQuery);
                        wrap.put("ts", System.currentTimeMillis());
                        for (JSONObject it : sSearchBatch.values()) arr.put(it);
                    }
                    wrap.put("items", arr);
                    sendSearchBatch(wrap.toString());
                } catch (Throwable ignored) {}
            };
        }
        h.removeCallbacks(sSearchFlushRunnable);
        h.postDelayed(sSearchFlushRunnable, 280L);
    }

    private static void sendSearchBatch(String json) {
        Context ctx = sAppContext;
        if (ctx == null) {
            Activity act = sCurrentActivity.get();
            if (act != null) ctx = act.getApplicationContext();
        }
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        if (now - sLastSearchSendMs < 120L) return;
        sLastSearchSendMs = now;
        try {
            ctx.getContentResolver().call(Uri.parse(PROVIDER_URI), METHOD_REPORT_SEARCH, json, null);
        } catch (Throwable ignored) {}
    }

    private static Object readFieldObj(Object target, String name) {
        if (target == null) return null;
        Class<?> c = target.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static String readFieldStr(Object target, String name) {
        Object v = readFieldObj(target, name);
        return v instanceof String ? ((String) v).trim() : "";
    }

    private static double readFieldDouble(Object target, String name) {
        Object v = readFieldObj(target, name);
        return v instanceof Number ? ((Number) v).doubleValue() : 0.0;
    }

    private static String safeStr(Object v) {
        return v instanceof String ? ((String) v).trim() : "";
    }

    private static double safeDouble(Object v) {
        return v instanceof Number ? ((Number) v).doubleValue() : 0.0;
    }

    private static void hookGuidanceLane(ClassLoader cl) {
        try {
            Class<?> infoCls = XposedHelpers.findClass(
                    "com.naver.maps.navi.v2.api.guidance.model.GuidanceInfo", cl);
            Class<?> sessionCls = XposedHelpers.findClass(
                    "com.naver.maps.navi.v2.api.GuidanceSession", cl);
            XposedHelpers.findAndHookConstructor(infoCls, sessionCls, List.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object session = param.args[0];
                        if (!sLoggedGuidanceFire) {
                            sLoggedGuidanceFire = true;
                            Log.i(TAG, "GuidanceInfo.<init> fired live!");
                        }
                        if (session == null) {
                            sendLaneIfChanged("");
                            sendTurnIfChanged("");
                            sendSafetyIfChanged("");
                            return;
                        }
                        String encoded = encodeLaneFromSession(session);
                        sendLaneIfChanged(encoded);
                        String turnEncoded = encodeTurnsFromSession(session);
                        sendTurnIfChanged(turnEncoded);
                        String safetyEncoded = encodeSafetyFromSession(session);
                        sendSafetyIfChanged(safetyEncoded);
                    } catch (Throwable t) {
                        Log.w(TAG, "GuidanceInfo lane extract err: " + t.getMessage());
                    }
                }
            });
            Log.i(TAG, "Hooked GuidanceInfo constructor for lane arrows");
        } catch (Throwable t) {
            Log.w(TAG, "hookGuidanceLane failed: " + t.getMessage());
        }
    }

    private static String encodeLaneFromSession(Object session) {
        Object directLane = null;
        Object tbtLane = null;
        Object jctLane = null;
        try { directLane = invokeNoArg(session, "getLane"); } catch (Throwable ignored) {}
        try {
            Object overlay = invokeNoArg(session, "getOverlayLane");
            if (overlay != null) {
                tbtLane = invokeNoArg(overlay, "getTbt");
                jctLane = invokeNoArg(overlay, "getMajorJunction");
            }
        } catch (Throwable ignored) {}

        String encDirect = encodeSingleLane(directLane);
        String encTbt = encodeSingleLane(tbtLane);
        String encJct = encodeSingleLane(jctLane);

        String chosen = !encDirect.isEmpty() ? encDirect : (!encTbt.isEmpty() ? encTbt : encJct);
        String prev = sLastLanePayload;
        if (!chosen.equals(prev) && !lanePattern(chosen).equals(lanePattern(prev != null ? prev : ""))) {
            Log.i(TAG, "Lane sources direct=[" + encDirect + "] tbt=[" + encTbt + "] jct=[" + encJct + "]");
        }
        return chosen;
    }

    private static String encodeSingleLane(Object laneObj) {
        if (laneObj == null) return "";

        Object distObj = invokeNoArg(laneObj, "getDistance-Y4BO_gI");
        int distM = -1;
        if (distObj instanceof Number) {
            double d = ((Number) distObj).doubleValue();
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d >= 0) {
                distM = (int) Math.round(d);
            }
        }
        Object routeLane = invokeNoArg(laneObj, "getInfo");
        if (routeLane == null) return "";
        Object unitsObj = invokeNoArg(routeLane, "getUnits");
        if (!(unitsObj instanceof List)) return "";
        List<?> rawUnits = (List<?>) unitsObj;
        if (rawUnits.isEmpty()) return "";

        List<Object> units = new ArrayList<>(rawUnits.size());
        for (Object u : rawUnits) {
            if (u != null) units.add(u);
        }
        if (units.isEmpty()) return "";

        Collections.sort(units, Comparator.comparingInt(u -> {
            Object n = invokeNoArg(u, "getNumber");
            return (n instanceof Number) ? ((Number) n).intValue() : 0;
        }));

        StringBuilder sb = new StringBuilder();
        sb.append(distM).append('|');
        int appended = 0;
        for (Object u : units) {
            String guide = encodeDirSet(invokeNoArg(u, "getGuideSet"));
            if (guide.isEmpty()) continue;
            String valid = encodeDirSet(invokeNoArg(u, "getValidLaneSet"));
            Object recObj = invokeNoArg(u, "getRecommend");
            boolean rec = Boolean.TRUE.equals(recObj);
            String color = encodeColorSet(invokeNoArg(u, "getLaneColorSet"));
            if (appended > 0) sb.append(';');
            sb.append(guide).append(':').append(valid).append(':').append(rec ? '1' : '0').append(':').append(color);
            appended++;
        }
        return appended == 0 ? "" : sb.toString();
    }

    private static Object invokeNoArg(Object target, String name) {
        if (target == null) return null;
        try {
            Method m = target.getClass().getMethod(name);
            return m.invoke(target);
        } catch (Throwable ignored) {
            try {
                return XposedHelpers.callMethod(target, name);
            } catch (Throwable ignored2) {
                return null;
            }
        }
    }

    private static String encodeDirSet(Object obj) {
        if (!(obj instanceof Set)) return "";
        Set<?> set = (Set<?>) obj;
        if (set.isEmpty()) return "";
        List<String> codes = new ArrayList<>(set.size());
        for (Object item : set) {
            if (item == null) continue;
            String n = (item instanceof Enum) ? ((Enum<?>) item).name() : String.valueOf(item);
            switch (n) {
                case "Forward": codes.add("F"); break;
                case "Left": codes.add("L"); break;
                case "Right": codes.add("R"); break;
                case "LeftForward": codes.add("LF"); break;
                case "RightForward": codes.add("RF"); break;
                case "Backward": codes.add("B"); break;
                case "LeftBackward": codes.add("LB"); break;
                case "RightBackward": codes.add("RB"); break;
                default: break;
            }
        }
        if (codes.isEmpty()) return "";
        Collections.sort(codes);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < codes.size(); i++) {
            if (i > 0) sb.append('+');
            sb.append(codes.get(i));
        }
        return sb.toString();
    }

    private static String encodeColorSet(Object obj) {
        if (!(obj instanceof Set)) return "N";
        for (Object item : (Set<?>) obj) {
            if (item == null) continue;
            String n = (item instanceof Enum) ? ((Enum<?>) item).name() : String.valueOf(item);
            if ("Blue".equals(n)) return "B";
            if ("Green".equals(n)) return "G";
            if ("Pink".equals(n)) return "P";
            if ("Yellow".equals(n)) return "Y";
            if ("Hipass".equals(n)) return "H";
        }
        return "N";
    }

    private static void sendLaneIfChanged(String payload) {
        String p = payload != null ? payload : "";
        long now = System.currentTimeMillis();
        String prev = sLastLanePayload;
        if (p.equals(prev)) return;
        // Always flush clears or arrow-layout changes immediately; throttle pure distance ticks.
        boolean structureChanged = !lanePattern(p).equals(lanePattern(prev != null ? prev : ""));
        if (!p.isEmpty() && !structureChanged && (now - sLastLaneSendMs) < 250L) return;

        Context ctx = sAppContext;
        if (ctx == null) {
            Activity act = sCurrentActivity.get();
            if (act != null) ctx = act.getApplicationContext();
        }
        if (ctx == null) return;
        try {
            sLastLanePayload = p;
            sLastLaneSendMs = now;
            ctx.getContentResolver().call(Uri.parse(PROVIDER_URI), METHOD_REPORT_LANE, p, null);
            if (structureChanged) {
                Log.i(TAG, "Lane updated: " + (p.isEmpty() ? "<empty>" : p));
            }
        } catch (Throwable t) {
            Log.w(TAG, "report_lane failed: " + t.getMessage());
        }
    }

    private static String lanePattern(String payload) {
        int bar = payload.indexOf('|');
        return bar >= 0 ? payload.substring(bar + 1) : payload;
    }

    private static String encodeTurnsFromSession(Object session) {
        Object listObj = invokeNoArg(session, "getTurnPointList");
        if (!(listObj instanceof List)) return "";
        List<?> list = (List<?>) listObj;
        if (list.isEmpty()) return "";
        String t1 = encodeTurnPoint(list.get(0), false);
        String t2 = list.size() >= 2 ? encodeTurnPoint(list.get(1), true) : "";
        if (t1.isEmpty() && t2.isEmpty()) return "";
        return t1 + "\n" + t2;
    }

    private static String encodeTurnPoint(Object tp, boolean useFromPrev) {
        if (tp == null) return "";
        int distM = -1;
        int cumDistM = -1;
        Object rawCum = invokeNoArg(tp, "distance");
        if (rawCum instanceof Number) {
            double dc = ((Number) rawCum).doubleValue();
            if (!Double.isNaN(dc) && !Double.isInfinite(dc) && dc >= 0) cumDistM = (int) Math.round(dc);
        }
        Object distObj = invokeNoArg(tp, useFromPrev ? "distanceFromPrev" : "distance");
        if (!(distObj instanceof Number) || ((Number) distObj).doubleValue() <= 0) {
            distObj = rawCum;
        }
        if (distObj instanceof Number) {
            double d = ((Number) distObj).doubleValue();
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d >= 0) {
                distM = (int) Math.round(d);
            }
        }
        Object info = invokeNoArg(tp, "getInfo");
        if (info == null) return "";
        Object typeObj = invokeNoArg(info, "getType");
        String typeName = (typeObj instanceof Enum) ? ((Enum<?>) typeObj).name() : String.valueOf(typeObj);
        String[] mapped = mapTurnType(typeName);
        String road = "";
        Object cross = invokeNoArg(info, "getCrossRoadName");
        if (cross instanceof String && !((String) cross).trim().isEmpty()) {
            road = ((String) cross).trim();
        } else {
            Object rn = invokeNoArg(info, "getRoadName");
            if (rn instanceof String) road = ((String) rn).trim();
        }
        return mapped[0] + "|" + mapped[1] + "|" + distM + "|" + road.replace("|", " ") + "|" + cumDistM;
    }

    private static String[] mapTurnType(String t) {
        if (t == null) return new String[]{"F", "직진"};
        switch (t) {
            case "Left": case "UnsafeLeft": case "AccessLeft":
                return new String[]{"L", "좌회전"};
            case "Right": case "AccessRight":
                return new String[]{"R", "우회전"};
            case "Direction11": case "LeftDirection": case "LaneChangeLeftDirection":
            case "AccessHighwayLeft": case "AccessCityRoadLeft": case "AccessCarOnlyLeft":
            case "AccessOverpassLeft": case "AccessUnderpassLeft": case "AccessDivideLeft":
            case "ExitHighwayLeft": case "ExitCityRoadLeft": case "ExitCarOnlyLeft":
            case "SideOverpassLeft": case "SideUnderpassLeft": case "JoinLeft":
                return new String[]{"SL", "좌측 방향"};
            case "Direction8": case "Direction9":
                return new String[]{"L", "좌회전"};
            case "Direction1": case "RightDirection": case "LaneChangeRightDirection":
            case "AccessHighwayRight": case "AccessCityRoadRight": case "AccessCarOnlyRight":
            case "AccessOverpassRight": case "AccessUnderpassRight": case "AccessDivideRight":
            case "ExitHighwayRight": case "ExitCityRoadRight": case "ExitCarOnlyRight":
            case "SideOverpassRight": case "SideUnderpassRight": case "JoinRight":
                return new String[]{"SR", "우측 방향"};
            case "Direction3": case "Direction4":
                return new String[]{"R", "우회전"};
            case "UTurn": case "PTurn": case "RotaryUTurn": case "RoundaboutUTurn":
                return new String[]{"U", "유턴"};
            case "Goal":
                return new String[]{"GOAL", "목적지"};
            case "Via":
                return new String[]{"GOAL", "경유지"};
            case "Tollgate": case "HipassTollgate": case "OneTollingTollgate":
                return new String[]{"F", "요금소"};
            default:
                if (t.startsWith("Rotary") || t.startsWith("Roundabout")) {
                    return new String[]{"ROUND", "회전교차로"};
                }
                return new String[]{"F", "직진"};
        }
    }

    private static void sendTurnIfChanged(String payload) {
        String p = payload != null ? payload : "";
        long now = System.currentTimeMillis();
        String prev = sLastTurnPayload;
        if (p.equals(prev)) return;
        boolean typeChanged = !turnSig(p).equals(turnSig(prev != null ? prev : ""));
        if (!p.isEmpty() && !typeChanged && (now - sLastTurnSendMs) < 350L) return;

        Context ctx = sAppContext;
        if (ctx == null) {
            Activity act = sCurrentActivity.get();
            if (act != null) ctx = act.getApplicationContext();
        }
        if (ctx == null) return;
        try {
            sLastTurnPayload = p;
            sLastTurnSendMs = now;
            ctx.getContentResolver().call(Uri.parse(PROVIDER_URI), METHOD_REPORT_TURN, p, null);
            if (typeChanged) {
                Log.i(TAG, "Turn updated: " + (p.isEmpty() ? "<empty>" : p));
            }
        } catch (Throwable t) {
            Log.w(TAG, "report_turn failed: " + t.getMessage());
        }
    }

    private static String turnSig(String p) {
        if (p == null || p.isEmpty()) return "";
        String[] halves = p.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (String h : halves) {
            String[] c = h.split("\\|", -1);
            if (c.length >= 4) sb.append(c[0]).append(':').append(c[3]).append(';');
        }
        return sb.toString();
    }

    private static String encodeSafetyFromSession(Object session) {
        Object listObj = invokeNoArg(session, "getSafetyList");
        if (!(listObj instanceof List)) return "";
        List<?> list = (List<?>) listObj;
        if (list.isEmpty()) return "";
        Object best = null;
        double bestDist = Double.MAX_VALUE;
        for (Object item : list) {
            if (item == null) continue;
            Object dObj = invokeNoArg(item, "distance");
            double d = (dObj instanceof Number) ? ((Number) dObj).doubleValue() : Double.MAX_VALUE;
            Object catObj = invokeNoArg(item, "getCategory");
            String cat = (catObj instanceof Enum) ? ((Enum<?>) catObj).name() : String.valueOf(catObj);
            // Prefer section speed cam or speed cam over minor alerts when close
            double score = ("SectionSpeedCam".equals(cat) || "SpeedCam".equals(cat)) ? d : d + 5000.0;
            if (score < bestDist) {
                bestDist = score;
                best = item;
            }
        }
        if (best == null) return "";
        Object catObj = invokeNoArg(best, "getCategory");
        String cat = (catObj instanceof Enum) ? ((Enum<?>) catObj).name() : String.valueOf(catObj);
        int distM = toRoundedInt(invokeNoArg(best, "distance"));
        int limitKmh = toRoundedInt(unwrapKmPerHour(invokeNoArg(best, "getSpeedLimit-ujHrAxs")));
        boolean over = Boolean.TRUE.equals(invokeNoArg(best, "isOverSpeed"));

        int secAvg = -1;
        int secRemainM = -1;
        Object secObj = invokeNoArg(best, "getSectionSpeedCamera");
        if (secObj != null) {
            boolean valid = Boolean.TRUE.equals(invokeNoArg(secObj, "isValid"));
            if (valid) {
                secAvg = toRoundedInt(unwrapKmPerHour(invokeNoArg(secObj, "getAverageSpeed-CfrO8c4")));
                secRemainM = toRoundedInt(invokeNoArg(secObj, "getRemainSectionDistance-Y4BO_gI"));
            }
        }
        return cat + "|" + distM + "|" + limitKmh + "|" + secAvg + "|" + secRemainM + "|" + (over ? '1' : '0');
    }

    private static Object unwrapKmPerHour(Object o) {
        if (o == null || o instanceof Number) return o;
        try {
            java.lang.reflect.Field f = o.getClass().getDeclaredField("a");
            f.setAccessible(true);
            return f.get(o);
        } catch (Throwable ignored) {}
        return invokeNoArg(o, "getValue");
    }

    private static int toRoundedInt(Object o) {
        if (o instanceof Number) {
            double d = ((Number) o).doubleValue();
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d >= 0) {
                return (int) Math.round(d);
            }
        }
        return -1;
    }

    private static void sendSafetyIfChanged(String payload) {
        String p = payload != null ? payload : "";
        long now = System.currentTimeMillis();
        String prev = sLastSafetyPayload;
        if (p.equals(prev)) return;
        boolean structChanged = !safetySig(p).equals(safetySig(prev != null ? prev : ""));
        if (!p.isEmpty() && !structChanged && (now - sLastSafetySendMs) < 300L) return;

        Context ctx = sAppContext;
        if (ctx == null) {
            Activity act = sCurrentActivity.get();
            if (act != null) ctx = act.getApplicationContext();
        }
        if (ctx == null) return;
        try {
            sLastSafetyPayload = p;
            sLastSafetySendMs = now;
            ctx.getContentResolver().call(Uri.parse(PROVIDER_URI), METHOD_REPORT_SAFETY, p, null);
            if (structChanged) {
                Log.i(TAG, "Safety updated: " + (p.isEmpty() ? "<empty>" : p));
            }
        } catch (Throwable t) {
            Log.w(TAG, "report_safety failed: " + t.getMessage());
        }
    }

    private static String safetySig(String p) {
        if (p == null || p.isEmpty()) return "";
        String[] c = p.split("\\|", -1);
        if (c.length < 6) return p;
        return c[0] + "|" + c[2] + "|" + (c[3].equals("-1") ? "0" : "1") + "|" + c[5];
    }

    private static Handler getMainHandler() {
        Handler h = sMain;
        if (h != null) return h;
        Looper looper = Looper.getMainLooper();
        if (looper != null) {
            h = new Handler(looper);
            sMain = h;
        }
        return h;
    }

    private static void scheduleSync(Activity act, boolean report) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        syncOverlayVisibility(act, report);
        Handler h = getMainHandler();
        if (h != null) {
            h.postDelayed(() -> {
                if (!act.isFinishing() && !act.isDestroyed()) {
                    syncOverlayVisibility(act, false);
                }
            }, 220L);
            if (!sPollScheduled) {
                sPollScheduled = true;
                h.postDelayed(NavMapXposedHook::pollTick, 240L);
            }
        }
    }

    private static void pollTick() {
        try {
            Activity act = sCurrentActivity.get();
            if (act != null && !act.isFinishing() && !act.isDestroyed()) {
                syncOverlayVisibility(act, !sReported);
            }
        } catch (Throwable ignored) {}
        Handler h = getMainHandler();
        if (h != null) {
            h.postDelayed(NavMapXposedHook::pollTick, 220L);
        } else {
            sPollScheduled = false;
        }
    }

    private static void syncOverlayVisibility(Activity act, boolean report) {
        try {
            if (sAppContext == null && act != null) {
                sAppContext = act.getApplicationContext();
            }
            if (report && !sReported) {
                try {
                    Bundle r = act.getContentResolver().call(Uri.parse(PROVIDER_URI), METHOD_REPORT_ACTIVE, null, null);
                    if (r != null && r.getBoolean("ok", false)) {
                        sReported = true;
                        Log.i(TAG, "Reported hook active to BT Headunit");
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "report_hook_active failed: " + t.getMessage());
                }
            }

            long now = System.currentTimeMillis();
            if (now - sLastCheckMs > 180L) {
                sLastCheckMs = now;
                try {
                    Bundle res = act.getContentResolver().call(
                            Uri.parse(PROVIDER_URI), METHOD_CARD_STATE, null, null);
                    if (res != null) {
                        sCachedMode = res.getInt("mode", 0);
                        sCachedCardDispId = res.getInt("cardDisplayId", -1);
                        sCachedExtDispId = res.getInt("extDisplayId", -1);
                        sCachedHideExt = res.getBoolean("hideExtOverlay", false);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "card_clean_state failed: " + t.getMessage());
                }
            }

            Display d = act.getDisplay();
            boolean onCard = false;
            boolean onExt = false;
            if (d != null) {
                String name = d.getName();
                int id = d.getDisplayId();
                onCard = CARD_DISPLAY_NAME.equals(name)
                        || (id > 0 && sCachedCardDispId > 0 && id == sCachedCardDispId);
                onExt = EXT_DISPLAY_NAME.equals(name)
                        || (id > 0 && sCachedExtDispId > 0 && id == sCachedExtDispId);
            }

            if (onCard && sCachedMode == 2) {
                applyLayer(act, "main_fragment_container", 0f, View.INVISIBLE);
                applyLayer(act, "navermap_map_controls", 0f, View.INVISIBLE);
            } else if (onExt && sCachedHideExt) {
                // Keep VISIBLE at alpha=0 so AccessibilityNodeInfo & ACTION_CLICK stay live!
                applyLayer(act, "main_fragment_container", 0f, View.VISIBLE);
                applyLayer(act, "navermap_map_controls", 0f, View.INVISIBLE);
            } else {
                applyLayer(act, "main_fragment_container", 1f, View.VISIBLE);
                applyLayer(act, "navermap_map_controls", 1f, View.VISIBLE);
            }
        } catch (Throwable t) {
            Log.w(TAG, "syncOverlayVisibility err: " + t.getMessage());
        }
    }

    private static void applyLayer(Activity act, String resName, float alpha, int vis) {
        int id = act.getResources().getIdentifier(resName, "id", NMAP_PKG);
        if (id == 0) return;
        View v = act.findViewById(id);
        if (v == null) return;
        if (v.getAlpha() != alpha || v.getVisibility() != vis) {
            v.setAlpha(alpha);
            v.setVisibility(vis);
            Log.i(TAG, resName + " -> alpha=" + alpha + " vis=" + vis);
        }
    }
}
