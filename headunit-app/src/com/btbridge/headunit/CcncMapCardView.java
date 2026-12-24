package com.btbridge.headunit;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ccNC-inspired dark navigation preview card.
 * Loads real CartoDB dark_all raster tiles around current GPS/Network coordinates (with disk+RAM cache)
 * and gracefully renders a refined dark architectural road-grid fallback when offline.
 * Does not intercept touch events so the parent card launches the user's map app fullscreen.
 */
public class CcncMapCardView extends View implements LocationListener {
    public interface AddressListener {
        void onAddressChanged(String label);
    }

    private static final int TILE_SIZE = 256;
    private static final int ZOOM = 15;
    private static final double DEFAULT_LAT = 37.5665;
    private static final double DEFAULT_LON = 126.9780;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mExec = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> mMemCache = new LruCache<>(36);
    private final Set<String> mInFlight = ConcurrentHashMap.newKeySet();
    private final File mCacheDir;

    private final Paint mTilePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mBgPaint = new Paint();
    private final Paint mRoadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mMinorRoadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mWaterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mPuckShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mPuckRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mPuckArrow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFadePaint = new Paint();
    private final Path mArrowPath = new Path();
    private final RectF mDstRect = new RectF();

    private LocationManager mLocMgr;
    private AddressListener mAddrListener;
    private double mLat = DEFAULT_LAT;
    private double mLon = DEFAULT_LON;
    private float mBearing = 0f;
    private boolean mHasFix = false;
    private boolean mStarted = false;
    private double mLastGeoLat = 0;
    private double mLastGeoLon = 0;
    private String mAddressText = "터치하여 지도 앱 전체화면 열기";

    public CcncMapCardView(Context context) {
        super(context);
        File oldDir = new File(context.getCacheDir(), "map_tiles");
        if (oldDir.exists()) {
            File[] oldFiles = oldDir.listFiles();
            if (oldFiles != null) for (File of : oldFiles) of.delete();
            oldDir.delete();
        }
        mCacheDir = new File(context.getCacheDir(), "map_tiles_osm");
        if (!mCacheDir.exists()) mCacheDir.mkdirs();

        // ccNC dark-navy ColorMatrix: invert + hue-rotate(180) + desaturate(0.45) + cool tint
        ColorMatrix cm = new ColorMatrix(new float[]{
                 0.1157f, -0.8501f, -0.0856f, 0f, 205.1f,
                -0.2533f, -0.4811f, -0.0856f, 0f, 211.1f,
                -0.2533f, -0.8501f,  0.2834f, 0f, 223.1f,
                 0f,       0f,       0f,      1f,   0f
        });
        mTilePaint.setColorFilter(new ColorMatrixColorFilter(cm));

        mBgPaint.setColor(0xFF0A1018);
        mWaterPaint.setColor(0xFF0D1D2B);
        mRoadPaint.setColor(0xFF1F2B38);
        mRoadPaint.setStyle(Paint.Style.STROKE);
        mRoadPaint.setStrokeCap(Paint.Cap.ROUND);

        mMinorRoadPaint.setColor(0xFF151F2A);
        mMinorRoadPaint.setStyle(Paint.Style.STROKE);

        mPuckShadow.setColor(0x66000000);
        mPuckShadow.setStyle(Paint.Style.FILL);
        mPuckRing.setColor(0xFFF3F6FA);
        mPuckRing.setStyle(Paint.Style.FILL);
        mPuckArrow.setColor(0xFF1D7DA8);
        mPuckArrow.setStyle(Paint.Style.FILL);

        mLabelPaint.setColor(0xFFD8E1E8);
        mLabelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mLabelPaint.setTextAlign(Paint.Align.RIGHT);
    }

    public void setAddressListener(AddressListener l) {
        mAddrListener = l;
        if (l != null) l.onAddressChanged(mAddressText);
    }

    public String getAddressText() {
        return mAddressText;
    }

    public void startUpdates() {
        if (mStarted) return;
        mStarted = true;
        Context ctx = getContext();
        mLocMgr = ctx.getSystemService(LocationManager.class);
        if (mLocMgr == null) return;
        boolean fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        boolean coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (!fine && !coarse) {
            setAddress("지도 미리보기 · 터치 시 전체화면");
            invalidate();
            return;
        }
        try {
            Location best = null;
            if (fine) {
                Location g = mLocMgr.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (g != null) best = g;
            }
            Location n = mLocMgr.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (n != null && (best == null || n.getTime() > best.getTime())) {
                best = n;
            }
            if (best != null) {
                applyLocation(best);
            }
            if (fine && mLocMgr.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mLocMgr.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000L, 10f, this, Looper.getMainLooper());
            }
            if (mLocMgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                mLocMgr.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 15000L, 25f, this, Looper.getMainLooper());
            }
        } catch (Throwable ignored) {}
    }

    public void stopUpdates() {
        mStarted = false;
        if (mLocMgr != null) {
            try { mLocMgr.removeUpdates(this); } catch (Throwable ignored) {}
        }
    }

    public void refreshNow() {
        mInFlight.clear();
        startUpdates();
        if (mHasFix) {
            reverseGeocode(mLat, mLon, true);
        }
        invalidate();
    }

    public void release() {
        stopUpdates();
        mExec.shutdownNow();
    }

    @Override
    public void onLocationChanged(Location location) {
        if (location != null) applyLocation(location);
    }

    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    private void applyLocation(Location loc) {
        mLat = loc.getLatitude();
        mLon = loc.getLongitude();
        if (loc.hasBearing()) mBearing = loc.getBearing();
        mHasFix = true;
        reverseGeocode(mLat, mLon, false);
        invalidate();
    }

    private void setAddress(String label) {
        mAddressText = label;
        mMain.post(() -> {
            if (mAddrListener != null) mAddrListener.onAddressChanged(label);
        });
    }

    @SuppressWarnings("deprecation")
    private void reverseGeocode(double lat, double lon, boolean force) {
        if (!force && Math.abs(lat - mLastGeoLat) < 0.002 && Math.abs(lon - mLastGeoLon) < 0.002) {
            return;
        }
        mLastGeoLat = lat;
        mLastGeoLon = lon;
        if (!Geocoder.isPresent()) {
            setAddress(String.format(Locale.US, "%.4f, %.4f", lat, lon));
            return;
        }
        try {
            Geocoder g = new Geocoder(getContext(), Locale.KOREA);
            if (Build.VERSION.SDK_INT >= 33) {
                g.getFromLocation(lat, lon, 1, addresses -> handleAddresses(addresses, lat, lon));
            } else {
                mExec.execute(() -> {
                    try {
                        handleAddresses(g.getFromLocation(lat, lon, 1), lat, lon);
                    } catch (Throwable ignored) {}
                });
            }
        } catch (Throwable ignored) {}
    }

    private void handleAddresses(List<Address> list, double lat, double lon) {
        if (list == null || list.isEmpty()) {
            setAddress(String.format(Locale.US, "%.4f, %.4f", lat, lon));
            return;
        }
        Address a = list.get(0);
        StringBuilder sb = new StringBuilder();
        if (a.getAdminArea() != null) sb.append(a.getAdminArea().replace("특별시", "시").replace("광역시", "시"));
        if (a.getSubLocality() != null && !a.getSubLocality().isEmpty()) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(a.getSubLocality());
        } else if (a.getLocality() != null && !a.getLocality().isEmpty()) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(a.getLocality());
        }
        if (a.getThoroughfare() != null && !a.getThoroughfare().isEmpty()) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(a.getThoroughfare());
        }
        setAddress(sb.length() > 0 ? sb.toString() + " 부근" : "현재 위치");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Base fallback dark map style (ccNC architectural dark street grid)
        drawFallbackGrid(canvas, w, h);

        // Draw real OpenStreetMap tiles (ccNC dark-navy ColorMatrix) centered on (mLat, mLon)
        int maxTile = 1 << ZOOM;
        double cx = lonToTileX(mLon, ZOOM);
        double cy = latToTileY(mLat, ZOOM);
        float pxScale = TILE_SIZE * getResources().getDisplayMetrics().density * 0.58f;
        int minTx = (int) Math.floor(cx - (w / 2f) / pxScale) - 1;
        int maxTx = (int) Math.floor(cx + (w / 2f) / pxScale) + 1;
        int minTy = (int) Math.floor(cy - (h / 2f) / pxScale) - 1;
        int maxTy = (int) Math.floor(cy + (h / 2f) / pxScale) + 1;

        for (int ty = minTy; ty <= maxTy; ty++) {
            if (ty < 0 || ty >= maxTile) continue;
            for (int tx = minTx; tx <= maxTx; tx++) {
                int wrapX = ((tx % maxTile) + maxTile) % maxTile;
                Bitmap tile = getOrLoadTile(ZOOM, wrapX, ty);
                if (tile != null) {
                    float left = (float) (w / 2.0 + (tx - cx) * pxScale);
                    float top = (float) (h / 2.0 + (ty - cy) * pxScale);
                    mDstRect.set(left, top, left + pxScale + 0.5f, top + pxScale + 0.5f);
                    canvas.drawBitmap(tile, null, mDstRect, mTilePaint);
                }
            }
        }

        // Subtle dark atmospheric top & bottom vignette so card blends cleanly with footer
        mFadePaint.setShader(new LinearGradient(0, h * 0.62f, 0, h,
                0x000A1018, 0xCC0A1018, Shader.TileMode.CLAMP));
        canvas.drawRect(0, h * 0.62f, w, h, mFadePaint);
        mFadePaint.setShader(new LinearGradient(0, 0, 0, h * 0.25f,
                0x6606090F, 0x0006090F, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h * 0.25f, mFadePaint);

        // Iconic ccNC white-circle + blue directional navigation puck
        float d = getResources().getDisplayMetrics().density;
        float px = w * 0.5f;
        float py = h * 0.52f;
        float r = 21f * d;

        canvas.drawCircle(px, py + 2.5f * d, r + 2f * d, mPuckShadow);
        canvas.drawCircle(px, py, r, mPuckRing);

        canvas.save();
        canvas.rotate(mBearing, px, py);
        mArrowPath.reset();
        mArrowPath.moveTo(px, py - 11.5f * d);
        mArrowPath.lineTo(px + 8.5f * d, py + 9.5f * d);
        mArrowPath.lineTo(px, py + 4.5f * d);
        mArrowPath.lineTo(px - 8.5f * d, py + 9.5f * d);
        mArrowPath.close();
        canvas.drawPath(mArrowPath, mPuckArrow);
        canvas.restore();

        // Bottom-right ccNC scale badge ("Auto / 50 m")
        mLabelPaint.setTextSize(11.5f * d);
        canvas.drawText("Auto", w - 12f * d, h - 22f * d, mLabelPaint);
        canvas.drawText(mHasFix ? "50 m" : "Seoul", w - 12f * d, h - 8f * d, mLabelPaint);
    }

    private void drawFallbackGrid(Canvas canvas, int w, int h) {
        float d = getResources().getDisplayMetrics().density;
        canvas.drawRect(0, 0, w, h, mBgPaint);

        // Soft stylized river curve
        Path river = new Path();
        river.moveTo(0, h * 0.14f);
        river.cubicTo(w * 0.3f, h * 0.08f, w * 0.65f, h * 0.25f, w, h * 0.18f);
        mWaterPaint.setStyle(Paint.Style.STROKE);
        mWaterPaint.setStrokeWidth(26f * d);
        canvas.drawPath(river, mWaterPaint);

        // Minor streets
        mMinorRoadPaint.setStrokeWidth(1.5f * d);
        for (int i = -2; i < 10; i++) {
            float x = w * (i * 0.13f);
            canvas.drawLine(x, 0, x + h * 0.22f, h, mMinorRoadPaint);
            float y = h * (i * 0.17f);
            canvas.drawLine(0, y, w, y - w * 0.12f, mMinorRoadPaint);
        }

        // Major arterial roads inspired by ccNC home map
        mRoadPaint.setStrokeWidth(10f * d);
        canvas.drawLine(-w * 0.05f, h * 0.36f, w * 1.05f, h * 0.80f, mRoadPaint);
        canvas.drawLine(w * 0.18f, -h * 0.05f, w * 0.68f, h * 1.05f, mRoadPaint);
        mRoadPaint.setStrokeWidth(6f * d);
        canvas.drawLine(w * 0.45f, -h * 0.05f, w * 0.92f, h * 0.65f, mRoadPaint);
        canvas.drawLine(-w * 0.05f, h * 0.72f, w * 0.55f, h * 0.10f, mRoadPaint);
    }

    private Bitmap getOrLoadTile(int z, int x, int y) {
        String key = z + "_" + x + "_" + y;
        Bitmap cached = mMemCache.get(key);
        if (cached != null) return cached;

        File f = new File(mCacheDir, key + ".png");
        if (f.exists() && f.length() > 100) {
            if (mInFlight.add(key)) {
                mExec.execute(() -> {
                    try {
                        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
                        if (b != null) {
                            mMemCache.put(key, b);
                            mMain.post(this::invalidate);
                            return;
                        }
                    } catch (Throwable ignored) {}
                    mInFlight.remove(key);
                });
            }
            return null;
        }

        if (mInFlight.add(key)) {
            mExec.execute(() -> fetchTile(key, z, x, y, f));
        }
        return null;
    }

    private void fetchTile(String key, int z, int x, int y, File dst) {
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://tile.openstreetmap.org/" + z + "/" + x + "/" + y + ".png";
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("User-Agent", "BtHeadunit/2.0 (Android personal headunit)");
            if (conn.getResponseCode() == 200) {
                try (InputStream is = conn.getInputStream();
                     ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[4096];
                    int r;
                    while ((r = is.read(buf)) != -1) bos.write(buf, 0, r);
                    byte[] data = bos.toByteArray();
                    Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                    if (bmp != null) {
                        mMemCache.put(key, bmp);
                        try (FileOutputStream fos = new FileOutputStream(dst)) {
                            fos.write(data);
                        } catch (Throwable ignored) {}
                        mMain.post(this::invalidate);
                    }
                }
            }
        } catch (Throwable ignored) {
            // Keep key in flight? Remove so later reconnect can retry once user refreshes.
            mInFlight.remove(key);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static double lonToTileX(double lon, int z) {
        return (lon + 180.0) / 360.0 * (1 << z);
    }

    private static double latToTileY(double lat, int z) {
        double rad = Math.toRadians(lat);
        return (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) / 2.0 * (1 << z);
    }
}
