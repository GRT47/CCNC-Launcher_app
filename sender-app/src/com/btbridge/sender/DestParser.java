package com.btbridge.sender;

import android.net.Uri;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses destination share text or URLs from Naver Map, Kakao Map, Google Maps, Tmap,
 * raw "lat, lng" coordinates, or plain place-name queries into a structured Destination payload.
 * Must be called on a background thread when short URL resolution is needed.
 */
public final class DestParser {
    private static final String TAG = "BtDestParser";
    private static final Pattern URL_PAT = Pattern.compile("(?:https?|nmap)://\\S+");
    private static final Pattern RAW_COORDS = Pattern.compile(
            "(?<![\\d.])(-?\\d{1,3}\\.\\d{4,})\\s*,\\s*(-?\\d{1,3}\\.\\d{4,})(?![\\d.])");
    private static final Pattern NAVER_C_PARAM = Pattern.compile("[?&]c=(\\d{2,3}\\.\\d{2,}),(\\d{1,2}\\.\\d{2,})");
    private static final Pattern NAVER_SEARCH_PATH = Pattern.compile("/search/([^/?#]+)");
    private static final Pattern GOOGLE_AT = Pattern.compile("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)");
    private static final Pattern GOOGLE_3D4D = Pattern.compile("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)");
    private static final Pattern GOOGLE_PLACE_PATH = Pattern.compile("/maps/place/([^/?#@]+)");
    private static final Pattern KAKAO_LINK_MAP = Pattern.compile("/link/(?:map|to)/([^/?#]+),(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)");
    private static final Pattern OG_TITLE = Pattern.compile(
            "<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern JSON_LAT = Pattern.compile("\"(?:lat|latitude|y)\"\\s*:\\s*\"?(3[3-9]\\.\\d{3,})\"?");
    private static final Pattern JSON_LNG = Pattern.compile("\"(?:lng|lon|longitude|x)\"\\s*:\\s*\"?(12[4-9]\\.\\d{3,}|13[0-2]\\.\\d{3,})\"?");
    private static final Pattern HTML_NAME = Pattern.compile("\"name\"\\s*:\\s*\"([^\"\\\\]{1,60})\"");

    public static final class Destination {
        public final String name;
        public final String query;
        public final boolean hasCoords;
        public final double lat;
        public final double lng;

        public Destination(String name, String query, boolean hasCoords, double lat, double lng) {
            this.name = name != null ? name.trim() : "";
            this.query = query != null ? query.trim() : "";
            this.hasCoords = hasCoords;
            this.lat = lat;
            this.lng = lng;
        }

        public String displayLabel() {
            if (!name.isEmpty()) return name;
            if (!query.isEmpty()) return query;
            if (hasCoords) return String.format(java.util.Locale.US, "%.5f, %.5f", lat, lng);
            return "";
        }
    }

    private DestParser() {}

    public static Destination parse(String rawInput) {
        if (rawInput == null) return new Destination("", "", false, 0, 0);
        String text = rawInput.trim();
        if (text.isEmpty()) return new Destination("", "", false, 0, 0);

        String labelHint = extractPlaceHint(text);
        Matcher um = URL_PAT.matcher(text);
        if (um.find()) {
            String url = um.group().replaceAll("[)\\]>.,]+$", "");
            Destination fromUrl = parseUrl(url, labelHint);
            if (fromUrl != null && (fromUrl.hasCoords || !fromUrl.query.isEmpty())) {
                return fromUrl;
            }
        }

        Matcher cm = RAW_COORDS.matcher(text);
        if (cm.find()) {
            try {
                double a = Double.parseDouble(cm.group(1));
                double b = Double.parseDouble(cm.group(2));
                if (isValidCoordPair(a, b)) {
                    return new Destination(labelHint, labelHint, true, a, b);
                }
                if (isValidCoordPair(b, a)) {
                    return new Destination(labelHint, labelHint, true, b, a);
                }
            } catch (NumberFormatException ignored) {}
        }

        String cleaned = cleanQuery(text);
        return new Destination(cleaned, cleaned, false, 0, 0);
    }

    private static Destination parseUrl(String initialUrl, String labelHint) {
        String currentUrl = initialUrl;
        String fetchedHtml = null;

        try {
            if (isShortMapUrl(currentUrl)) {
                String[] res = followRedirectsAndMaybeReadHtml(currentUrl);
                currentUrl = res[0];
                fetchedHtml = res[1];
            }
        } catch (Throwable t) {
            Log.w(TAG, "Redirect resolve failed: " + t.getMessage());
        }

        Destination d = extractFromResolvedUrl(currentUrl, labelHint);
        if (d != null && d.hasCoords) return d;

        if (fetchedHtml == null && isFetchableMapPage(currentUrl)) {
            try {
                fetchedHtml = fetchHtmlSnippet(currentUrl);
            } catch (Throwable ignored) {}
        }
        if (fetchedHtml != null && !fetchedHtml.isEmpty()) {
            Destination fromHtml = extractFromHtml(fetchedHtml, labelHint);
            if (fromHtml != null && fromHtml.hasCoords) return fromHtml;
            if (!labelHint.isEmpty()) return new Destination(labelHint, labelHint, false, 0, 0);
            if (fromHtml != null && !fromHtml.name.isEmpty()) {
                return new Destination(fromHtml.name, fromHtml.name, false, 0, 0);
            }
        }

        if (d != null && !d.query.isEmpty()) return d;
        if (!labelHint.isEmpty()) return new Destination(labelHint, labelHint, false, 0, 0);
        return null;
    }

    private static Destination extractFromResolvedUrl(String url, String labelHint) {
        if (url == null || url.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(url);
            String title = firstNonEmpty(
                    uri.getQueryParameter("dname"),
                    uri.getQueryParameter("name"),
                    uri.getQueryParameter("title"),
                    labelHint);
            if (title.isEmpty()) {
                Matcher nsp = NAVER_SEARCH_PATH.matcher(url);
                if (nsp.find()) title = urlDecode(nsp.group(1)).replace('+', ' ').trim();
            }
            if (title.isEmpty()) {
                Matcher gpp = GOOGLE_PLACE_PATH.matcher(url);
                if (gpp.find()) title = urlDecode(gpp.group(1)).replace('+', ' ').trim();
            }

            // Standard lat/lng params (nmap://, map.naver.com, etc.)
            double lat = parseDoubleOrNaN(firstNonEmpty(uri.getQueryParameter("dlat"), uri.getQueryParameter("lat")));
            double lng = parseDoubleOrNaN(firstNonEmpty(uri.getQueryParameter("dlng"), uri.getQueryParameter("lng"), uri.getQueryParameter("lon")));
            if (isValidCoordPair(lat, lng)) {
                return new Destination(title, title, true, lat, lng);
            }

            // Kakao /link/map/Name,lat,lng or /link/to/Name,lat,lng
            Matcher km = KAKAO_LINK_MAP.matcher(url);
            if (km.find()) {
                String kName = urlDecode(km.group(1));
                double kLat = parseDoubleOrNaN(km.group(2));
                double kLng = parseDoubleOrNaN(km.group(3));
                if (isValidCoordPair(kLat, kLng)) {
                    String n = !kName.isEmpty() ? kName : labelHint;
                    return new Destination(n, n, true, kLat, kLng);
                }
            }

            // Google Maps !3dLAT!4dLNG (exact pin) > @LAT,LNG (viewport center)
            Matcher gm34 = GOOGLE_3D4D.matcher(url);
            if (gm34.find()) {
                double glat = parseDoubleOrNaN(gm34.group(1));
                double glng = parseDoubleOrNaN(gm34.group(2));
                if (isValidCoordPair(glat, glng)) {
                    return new Destination(title, title, true, glat, glng);
                }
            }
            Matcher gma = GOOGLE_AT.matcher(url);
            if (gma.find()) {
                double glat = parseDoubleOrNaN(gma.group(1));
                double glng = parseDoubleOrNaN(gma.group(2));
                if (isValidCoordPair(glat, glng)) {
                    return new Destination(title, title, true, glat, glng);
                }
            }

            // ?q=lat,lng or ?query=place
            String q = firstNonEmpty(uri.getQueryParameter("q"), uri.getQueryParameter("query"), uri.getQueryParameter("destination"));
            if (!q.isEmpty()) {
                Matcher qcm = RAW_COORDS.matcher(q);
                if (qcm.find()) {
                    double qlat = parseDoubleOrNaN(qcm.group(1));
                    double qlng = parseDoubleOrNaN(qcm.group(2));
                    if (isValidCoordPair(qlat, qlng)) {
                        return new Destination(labelHint, labelHint, true, qlat, qlng);
                    }
                }
                if (title.isEmpty()) title = q;
                return new Destination(title, q, false, 0, 0);
            }

            // Naver map c=lng,lat,... (ignore zoom-only format like c=15.00,0,0,0,dh)
            Matcher nc = NAVER_C_PARAM.matcher(url);
            if (nc.find()) {
                double nlng = parseDoubleOrNaN(nc.group(1));
                double nlat = parseDoubleOrNaN(nc.group(2));
                if (isValidCoordPair(nlat, nlng) && Math.abs(nlng) >= 100.0 && Math.abs(nlat) >= 10.0) {
                    return new Destination(title, title, true, nlat, nlng);
                }
            }

            if (!title.isEmpty()) {
                return new Destination(title, title, false, 0, 0);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Destination extractFromHtml(String html, String labelHint) {
        String name = labelHint;
        Matcher om = OG_TITLE.matcher(html);
        if (om.find()) {
            String og = cleanOgTitle(om.group(1));
            if (!og.isEmpty() && name.isEmpty()) name = og;
        }
        if (name.isEmpty()) {
            Matcher nm = HTML_NAME.matcher(html);
            if (nm.find()) {
                String n = nm.group(1).trim();
                if (!n.isEmpty() && !n.contains("네이버") && !n.contains("NAVER")) name = n;
            }
        }

        Matcher lm = JSON_LAT.matcher(html);
        Matcher gm = JSON_LNG.matcher(html);
        if (lm.find() && gm.find()) {
            double lat = parseDoubleOrNaN(lm.group(1));
            double lng = parseDoubleOrNaN(gm.group(1));
            if (isValidCoordPair(lat, lng)) {
                return new Destination(name, name, true, lat, lng);
            }
        }
        return name.isEmpty() ? null : new Destination(name, name, false, 0, 0);
    }

    private static String cleanOgTitle(String s) {
        if (s == null) return "";
        String t = s.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").trim();
        t = t.replaceAll("\\s*[:|-]\\s*(네이버\\s*지도|NAVER\\s*Map|카카오맵|Google\\s*지도).*$", "").trim();
        return t;
    }

    private static String[] followRedirectsAndMaybeReadHtml(String startUrl) throws Exception {
        String cur = startUrl;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(cur).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile Safari/537.36");
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) break;
                URL next = new URL(new URL(cur), loc.trim());
                cur = next.toString();
                // Early exit once URL already carries coords
                if (extractFromResolvedUrl(cur, "") != null && extractFromResolvedUrl(cur, "").hasCoords) {
                    return new String[]{cur, null};
                }
                continue;
            }
            String html = null;
            if (code == 200) {
                html = readUpTo(conn, 180_000);
            }
            conn.disconnect();
            return new String[]{cur, html};
        }
        return new String[]{cur, null};
    }

    private static String fetchHtmlSnippet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(4000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile Safari/537.36");
        int code = conn.getResponseCode();
        String html = (code == 200) ? readUpTo(conn, 180_000) : null;
        conn.disconnect();
        return html;
    }

    private static String readUpTo(HttpURLConnection conn, int maxChars) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while (sb.length() < maxChars && (n = br.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static boolean isShortMapUrl(String u) {
        String l = u.toLowerCase();
        return l.contains("naver.me/") || l.contains("kko.to/")
                || l.contains("maps.app.goo.gl/") || l.contains("goo.gl/maps")
                || l.contains("tmap.life/");
    }

    private static boolean isFetchableMapPage(String u) {
        String l = u.toLowerCase();
        return l.contains("map.naver.com") || l.contains("m.place.naver.com")
                || l.contains("place.map.kakao.com") || l.contains("map.kakao.com");
    }

    private static String extractPlaceHint(String raw) {
        String[] lines = raw.split("\\r?\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("http://") || t.startsWith("https://")) continue;
            if (t.matches("^\\[?(네이버\\s*지도|카카오맵|구글\\s*지도|티맵|T\\s*map)]?$")) continue;
            t = t.replaceAll("^\\[(네이버\\s*지도|카카오맵|구글\\s*지도|티맵)]\\s*", "").trim();
            t = URL_PAT.matcher(t).replaceAll("").trim();
            if (!t.isEmpty() && !t.startsWith("주소")) return t;
        }
        return "";
    }

    private static String cleanQuery(String raw) {
        String hint = extractPlaceHint(raw);
        return !hint.isEmpty() ? hint : raw.replaceAll("\\s+", " ").trim();
    }

    private static boolean isValidCoordPair(double lat, double lng) {
        return !Double.isNaN(lat) && !Double.isNaN(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0
                && Math.abs(lat) >= 0.001 && Math.abs(lng) >= 0.001;
    }

    private static double parseDoubleOrNaN(String s) {
        if (s == null || s.trim().isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8.name());
        } catch (Throwable ignored) {
            return s;
        }
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }
}
