package com.custom.adplayer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final String NAS_FOLDER_URL = "http://192.168.1.69:8088/";
    private static final int SLIDE_INTERVAL_MS = 5000;
    private static final int REFRESH_LIST_MS = 300000;
    private static final int RETRY_EMPTY_MS = 5000;

    private ImageView imageView;
    private Handler handler = new Handler(Looper.getMainLooper());
    private List<String> imageUrls = new ArrayList<String>();
    private int currentIndex = 0;
    private Bitmap currentBitmap;
    private int screenWidth = 1280;
    private int screenHeight = 720;
    private boolean isFetchingList = false;
    private boolean isLoadingImage = false;
    private boolean isActivityDestroyed = false;

    private final Runnable slideRunnable = new Runnable() {
        @Override
        public void run() {
            if (isActivityDestroyed) {
                return;
            }
            if (imageUrls.isEmpty()) {
                fetchImageListAsync();
                handler.postDelayed(this, RETRY_EMPTY_MS);
                return;
            }
            if (currentIndex >= imageUrls.size()) {
                currentIndex = 0;
            }
            String targetUrl = imageUrls.get(currentIndex);
            currentIndex = (currentIndex + 1) % imageUrls.size();
            loadAndShowImageAsync(targetUrl);
            handler.postDelayed(this, SLIDE_INTERVAL_MS);
        }
    };

    private final Runnable refreshListRunnable = new Runnable() {
        @Override
        public void run() {
            if (isActivityDestroyed) {
                return;
            }
            fetchImageListAsync();
            handler.postDelayed(this, REFRESH_LIST_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
        );
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        initScreenSize();

        imageView = new ImageView(this);
        imageView.setBackgroundColor(Color.BLACK);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        setContentView(imageView);

        applyFullscreenApi19();
        fetchImageListAsync();
    }

    private void initScreenSize() {
        DisplayMetrics metrics = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getMetrics(metrics);
        if (metrics.widthPixels > 0) {
            screenWidth = metrics.widthPixels;
        }
        if (metrics.heightPixels > 0) {
            screenHeight = metrics.heightPixels;
        }
    }

    private void applyFullscreenApi19() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            int flags = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyFullscreenApi19();
        handler.removeCallbacks(slideRunnable);
        handler.removeCallbacks(refreshListRunnable);
        handler.post(slideRunnable);
        handler.postDelayed(refreshListRunnable, REFRESH_LIST_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(slideRunnable);
        handler.removeCallbacks(refreshListRunnable);
    }

    @Override
    protected void onDestroy() {
        isActivityDestroyed = true;
        handler.removeCallbacksAndMessages(null);
        clearCurrentBitmap();
        super.onDestroy();
    }

    private void fetchImageListAsync() {
        if (isFetchingList || isActivityDestroyed) {
            return;
        }
        isFetchingList = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<String> parsedUrls = new ArrayList<String>();
                HttpURLConnection conn = null;
                BufferedReader reader = null;
                try {
                    String indexUrl = NAS_FOLDER_URL.endsWith("/")
                            ? NAS_FOLDER_URL + "index.html"
                            : NAS_FOLDER_URL + "/index.html";
                    URL url = new URL(indexUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(8000);
                    conn.setRequestMethod("GET");

                    if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                        reader = new BufferedReader(
                                new InputStreamReader(conn.getInputStream(), "UTF-8")
                        );
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) {
                            sb.append(line).append('\n');
                        }
                        parsedUrls = extractImageUrls(sb.toString());
                    }
                } catch (Exception ignored) {
                } finally {
                    if (reader != null) {
                        try {
                            reader.close();
                        } catch (Exception ignored) {
                        }
                    }
                    if (conn != null) {
                        conn.disconnect();
                    }
                    isFetchingList = false;
                }

                final List<String> finalList = parsedUrls;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isActivityDestroyed || finalList.isEmpty()) {
                            return;
                        }
                        imageUrls.clear();
                        imageUrls.addAll(finalList);
                        if (currentIndex >= imageUrls.size()) {
                            currentIndex = 0;
                        }
                    }
                });
            }
        }).start();
    }

    private List<String> extractImageUrls(String html) {
        List<String> results = new ArrayList<String>();
        Pattern pattern = Pattern.compile(
                "href\\s*=\\s*[\"']([^\"']+)[\"']",
                Pattern.CASE_INSENSITIVE
        );
        Matcher matcher = pattern.matcher(html);
        String base = NAS_FOLDER_URL.endsWith("/")
                ? NAS_FOLDER_URL
                : NAS_FOLDER_URL + "/";

        while (matcher.find()) {
            String href = matcher.group(1);
            if (href == null) {
                continue;
            }
            String trimmed = href.trim();
            String lower = trimmed.toLowerCase(Locale.US);
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                    || lower.endsWith(".png") || lower.endsWith(".webp")) {
                if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                    results.add(trimmed);
                } else {
                    if (trimmed.startsWith("./")) {
                        trimmed = trimmed.substring(2);
                    } else if (trimmed.startsWith("/")) {
                        trimmed = trimmed.substring(1);
                    }
                    results.add(base + trimmed);
                }
            }
        }
        return results;
    }

    private void loadAndShowImageAsync(final String imageUrl) {
        if (isLoadingImage || isActivityDestroyed) {
            return;
        }
        isLoadingImage = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap decoded = null;
                try {
                    byte[] data = downloadBytes(imageUrl);
                    if (data != null && data.length > 0) {
                        decoded = decodeSampledBitmap(data, screenWidth, screenHeight);
                    }
                } catch (OutOfMemoryError ignored) {
                    decoded = null;
                } catch (Exception ignored) {
                    decoded = null;
                } finally {
                    isLoadingImage = false;
                }

                final Bitmap finalBitmap = decoded;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isActivityDestroyed || finalBitmap == null) {
                            if (finalBitmap != null && !finalBitmap.isRecycled()) {
                                finalBitmap.recycle();
                            }
                            return;
                        }
                        imageView.setImageBitmap(null);
                        clearCurrentBitmap();
                        currentBitmap = finalBitmap;
                        imageView.setImageBitmap(currentBitmap);
                    }
                });
            }
        }).start();
    }

    private byte[] downloadBytes(String imageUrl) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        ByteArrayOutputStream out = null;
        try {
            URL url = new URL(imageUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("GET");

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return null;
            }
            in = conn.getInputStream();
            out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            return out.toByteArray();
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private Bitmap decodeSampledBitmap(byte[] data, int reqWidth, int reqHeight) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);

        options.inSampleSize = calculateInSampleSize(options, reqWidth, reqHeight);
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inPurgeable = true;
        options.inInputShareable = true;

        return BitmapFactory.decodeByteArray(data, 0, data.length, options);
    }

    private int calculateInSampleSize(BitmapFactory.Options options, int reqWidth, int reqHeight) {
        int height = options.outHeight;
        int width = options.outWidth;
        int inSampleSize = 1;

        if (height > reqHeight || width > reqWidth) {
            int halfHeight = height / 2;
            int halfWidth = width / 2;
            while ((halfHeight / inSampleSize) >= reqHeight
                    && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2;
            }
        }
        return Math.max(1, inSampleSize);
    }

    private void clearCurrentBitmap() {
        if (currentBitmap != null) {
            if (!currentBitmap.isRecycled()) {
                currentBitmap.recycle();
            }
            currentBitmap = null;
        }
    }
}