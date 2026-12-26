package com.btbridge.headunit;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Local storage for ccNC Recent Destinations ("최근 목적지") and Saved Places ("등록 지점").
 * Purely local SharedPreferences JSON — no external account/API required.
 */
public final class CcncSearchStore {
    private static final String PREFS = "ccnc_search_store";
    private static final String KEY_RECENTS = "recent_destinations";
    private static final String KEY_SAVED = "saved_places";
    private static final String KEY_HOME_PLACE = "home_place";
    private static final String KEY_OFFICE_PLACE = "office_place";
    private static final int MAX_RECENTS = 40;
    private static final int MAX_SAVED = 60;

    public static final class PlaceItem {
        public final String id;
        public final String name;
        public final String address;
        public final String category;
        public final String tel;
        public final double lat;
        public final double lng;
        public final long savedMs;
        // Optional fuel price metadata (KRW)
        public final int priceGasoline;
        public final int pricePremium;
        public final int priceDiesel;
        public final int priceLpg;
        public final boolean isSelf;
        public final boolean isMinPrice;
        public final String brand;

        public PlaceItem(String id, String name, String address, String category, String tel,
                         double lat, double lng, long savedMs) {
            this(id, name, address, category, tel, lat, lng, savedMs, 0, 0, 0, 0, false, false, "");
        }

        public PlaceItem(String id, String name, String address, String category, String tel,
                         double lat, double lng, long savedMs,
                         int priceGasoline, int pricePremium, int priceDiesel, int priceLpg,
                         boolean isSelf, boolean isMinPrice, String brand) {
            this.id = id != null ? id : "";
            this.name = name != null ? name.trim() : "";
            this.address = address != null ? address.trim() : "";
            this.category = category != null ? category.trim() : "";
            this.tel = tel != null ? tel.trim() : "";
            this.lat = lat;
            this.lng = lng;
            this.savedMs = savedMs;
            this.priceGasoline = priceGasoline;
            this.pricePremium = pricePremium;
            this.priceDiesel = priceDiesel;
            this.priceLpg = priceLpg;
            this.isSelf = isSelf;
            this.isMinPrice = isMinPrice;
            this.brand = brand != null ? brand.trim() : "";
        }

        public boolean hasCoords() {
            return !Double.isNaN(lat) && !Double.isNaN(lng)
                    && Math.abs(lat) > 0.001 && Math.abs(lng) > 0.001
                    && lat >= -90.0 && lat <= 90.0 && lng >= -180.0 && lng <= 180.0;
        }

        public int priceForFuel(int fuelType) {
            // 0=일반(휘발유), 1=고급, 2=경유, 3=LPG
            if (fuelType == 1) return pricePremium;
            if (fuelType == 2) return priceDiesel;
            if (fuelType == 3) return priceLpg;
            return priceGasoline;
        }

        public boolean hasAnyFuelPrice() {
            return priceGasoline > 0 || pricePremium > 0 || priceDiesel > 0 || priceLpg > 0;
        }

        public String key() {
            if (!id.isEmpty()) return "id:" + id;
            return "n:" + name + "|" + String.format(java.util.Locale.US, "%.4f,%.4f", lat, lng);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("address", address);
                o.put("category", category);
                o.put("tel", tel);
                o.put("lat", lat);
                o.put("lng", lng);
                o.put("ts", savedMs);
            } catch (Throwable ignored) {}
            return o;
        }

        static PlaceItem fromJson(JSONObject o) {
            if (o == null) return null;
            String name = o.optString("name", "").trim();
            if (name.isEmpty()) return null;
            return new PlaceItem(
                    o.optString("id", ""),
                    name,
                    o.optString("address", ""),
                    o.optString("category", ""),
                    o.optString("tel", ""),
                    o.optDouble("lat", 0.0),
                    o.optDouble("lng", 0.0),
                    o.optLong("ts", 0L));
        }
    }

    private CcncSearchStore() {}

    public static List<PlaceItem> getRecents(Context ctx) {
        return loadList(ctx, KEY_RECENTS);
    }

    public static List<PlaceItem> getSaved(Context ctx) {
        return loadList(ctx, KEY_SAVED);
    }

    public static void addRecent(Context ctx, PlaceItem item) {
        if (ctx == null || item == null || item.name.isEmpty()) return;
        addToTop(ctx, KEY_RECENTS, item, MAX_RECENTS);
    }

    public static boolean toggleSaved(Context ctx, PlaceItem item) {
        if (ctx == null || item == null || item.name.isEmpty()) return false;
        List<PlaceItem> list = loadList(ctx, KEY_SAVED);
        String k = item.key();
        for (int i = 0; i < list.size(); i++) {
            if (k.equals(list.get(i).key()) || item.name.equals(list.get(i).name)) {
                list.remove(i);
                saveList(ctx, KEY_SAVED, list);
                return false;
            }
        }
        list.add(0, new PlaceItem(item.id, item.name, item.address, item.category,
                item.tel, item.lat, item.lng, System.currentTimeMillis()));
        while (list.size() > MAX_SAVED) list.remove(list.size() - 1);
        saveList(ctx, KEY_SAVED, list);
        return true;
    }

    public static boolean isSaved(Context ctx, PlaceItem item) {
        if (ctx == null || item == null || item.name.isEmpty()) return false;
        String k = item.key();
        for (PlaceItem p : loadList(ctx, KEY_SAVED)) {
            if (k.equals(p.key()) || item.name.equals(p.name)) return true;
        }
        return false;
    }

    public static boolean samePlace(PlaceItem a, PlaceItem b) {
        if (a == null || b == null) return false;
        if (!a.id.isEmpty() && a.id.equals(b.id)) return true;
        if (a.key().equals(b.key())) return true;
        return !a.name.isEmpty() && a.name.equals(b.name);
    }

    public static boolean isSavedAnywhere(Context ctx, PlaceItem item) {
        if (ctx == null || item == null || item.name.isEmpty()) return false;
        if (isSaved(ctx, item)) return true;
        return samePlace(getHome(ctx), item) || samePlace(getOffice(ctx), item);
    }

    public static void removeRecent(Context ctx, PlaceItem item) {
        removeByKey(ctx, KEY_RECENTS, item);
    }

    public static void removeSaved(Context ctx, PlaceItem item) {
        removeByKey(ctx, KEY_SAVED, item);
    }

    public static void addSaved(Context ctx, PlaceItem item) {
        if (ctx == null || item == null || item.name.isEmpty()) return;
        List<PlaceItem> list = loadList(ctx, KEY_SAVED);
        String k = item.key();
        list.removeIf(p -> k.equals(p.key())
                || (!item.hasCoords() && !p.hasCoords() && item.name.equals(p.name)));
        list.add(0, new PlaceItem(item.id, item.name, item.address, item.category,
                item.tel, item.lat, item.lng,
                item.savedMs > 0L ? item.savedMs : System.currentTimeMillis()));
        while (list.size() > MAX_SAVED) list.remove(list.size() - 1);
        saveList(ctx, KEY_SAVED, list);
    }

    public static void updateSaved(Context ctx, PlaceItem original, PlaceItem updated) {
        if (ctx == null || updated == null || updated.name.isEmpty()) return;
        List<PlaceItem> list = loadList(ctx, KEY_SAVED);
        String origKey = original != null ? original.key() : "";
        String origName = original != null ? original.name : "";
        String keepId = !updated.id.isEmpty() ? updated.id : (original != null ? original.id : "");
        PlaceItem clean = new PlaceItem(keepId, updated.name, updated.address, updated.category,
                updated.tel, updated.lat, updated.lng,
                original != null && original.savedMs > 0L ? original.savedMs : System.currentTimeMillis());
        int found = -1;
        for (int i = 0; i < list.size(); i++) {
            PlaceItem p = list.get(i);
            if (!origKey.isEmpty() && origKey.equals(p.key())) {
                found = i;
                break;
            }
            if (found < 0 && !origName.isEmpty() && origName.equals(p.name)) {
                found = i;
            }
        }
        if (found >= 0) {
            list.set(found, clean);
        } else {
            list.add(0, clean);
            while (list.size() > MAX_SAVED) list.remove(list.size() - 1);
        }
        saveList(ctx, KEY_SAVED, list);

        // Keep Home / Office quick slots in sync if this place was assigned to them
        if (original != null) {
            PlaceItem h = getHome(ctx);
            if (h != null && (origKey.equals(h.key()) || origName.equals(h.name))) {
                setHome(ctx, clean);
            }
            PlaceItem o = getOffice(ctx);
            if (o != null && (origKey.equals(o.key()) || origName.equals(o.name))) {
                setOffice(ctx, clean);
            }
        }
    }

    public static PlaceItem getHome(Context ctx) {
        return loadSingle(ctx, KEY_HOME_PLACE);
    }

    public static void setHome(Context ctx, PlaceItem item) {
        saveSingle(ctx, KEY_HOME_PLACE, item);
    }

    public static void clearHome(Context ctx) {
        saveSingle(ctx, KEY_HOME_PLACE, null);
    }

    public static PlaceItem getOffice(Context ctx) {
        return loadSingle(ctx, KEY_OFFICE_PLACE);
    }

    public static void setOffice(Context ctx, PlaceItem item) {
        saveSingle(ctx, KEY_OFFICE_PLACE, item);
    }

    public static void clearOffice(Context ctx) {
        saveSingle(ctx, KEY_OFFICE_PLACE, null);
    }

    private static PlaceItem loadSingle(Context ctx, String key) {
        if (ctx == null) return null;
        try {
            String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "");
            if (raw == null || raw.isEmpty()) return null;
            return PlaceItem.fromJson(new JSONObject(raw));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void saveSingle(Context ctx, String key, PlaceItem item) {
        if (ctx == null) return;
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (item == null || item.name.isEmpty()) {
            ed.remove(key);
        } else {
            ed.putString(key, item.toJson().toString());
        }
        ed.apply();
    }

    private static void removeByKey(Context ctx, String key, PlaceItem target) {
        if (ctx == null || target == null) return;
        List<PlaceItem> list = loadList(ctx, key);
        String tk = target.key();
        list.removeIf(p -> tk.equals(p.key()) || target.name.equals(p.name));
        saveList(ctx, key, list);
    }

    private static void addToTop(Context ctx, String key, PlaceItem item, int max) {
        List<PlaceItem> list = loadList(ctx, key);
        String k = item.key();
        list.removeIf(p -> k.equals(p.key()) || (item.name.equals(p.name) && Math.abs(item.lat - p.lat) < 0.002));
        list.add(0, new PlaceItem(item.id, item.name, item.address, item.category,
                item.tel, item.lat, item.lng, System.currentTimeMillis()));
        while (list.size() > max) list.remove(list.size() - 1);
        saveList(ctx, key, list);
    }

    private static List<PlaceItem> loadList(Context ctx, String key) {
        List<PlaceItem> out = new ArrayList<>();
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String raw = sp.getString(key, "[]");
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                PlaceItem p = PlaceItem.fromJson(arr.optJSONObject(i));
                if (p != null) out.add(p);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static void saveList(Context ctx, String key, List<PlaceItem> list) {
        JSONArray arr = new JSONArray();
        for (PlaceItem p : list) arr.put(p.toJson());
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(key, arr.toString()).apply();
    }
}
