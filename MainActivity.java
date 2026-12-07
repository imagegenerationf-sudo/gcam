package com.zoomcam.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import android.util.Size;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import android.util.SizeF;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.WebViewAssetLoader;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private WebView web;
    private WebViewAssetLoader loader;
    private boolean loaded = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0E1013);
        getWindow().setNavigationBarColor(0xFF0E1013);
        final WebViewAssetLoader.AssetsPathHandler ah = new WebViewAssetLoader.AssetsPathHandler(this);
        loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.PathHandler() {
                @Override
                public WebResourceResponse handle(String path) {
                    WebResourceResponse r = ah.handle(path);
                    if (r != null && path.endsWith(".wasm")) {
                        return new WebResourceResponse("application/wasm", null, r.getData());
                    }
                    return r;
                }
            })
            .addPathHandler("/media/", new WebViewAssetLoader.PathHandler() {
                @Override
                public WebResourceResponse handle(String path) {
                    try {
                        Uri u = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Long.parseLong(path));
                        InputStream in = getContentResolver().openInputStream(u);
                        return new WebResourceResponse("image/jpeg", null, in);
                    } catch (Exception e) {
                        return null;
                    }
                }
            })
            .build();
        web = new WebView(this);
        web.setBackgroundColor(0xFF0E1013);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "ZC");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest r) {
                runOnUiThread(new Runnable() {
                    public void run() {
                        // WebView camera access must never bypass Android's runtime permission.
                        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            r.grant(r.getResources());
                        } else {
                            r.deny();
                        }
                    }
                });
            }
        });
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            load();
        } else {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        }
    }

    private void load() {
        if (!loaded) {
            loaded = true;
            web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        load();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.zcBack?window.zcBack():false", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String v) {
                if (!"true".equals(v)) {
                    finish();
                }
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    class Bridge {
        @JavascriptInterface
        public String cams() {
            try {
                CameraManager m = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                JSONArray a = new JSONArray();
                for (String id : m.getCameraIdList()) {
                    CameraCharacteristics c = m.getCameraCharacteristics(id);
                    Integer face = c.get(CameraCharacteristics.LENS_FACING);
                    if (face == null || face != CameraCharacteristics.LENS_FACING_BACK) continue;
                    float[] fl = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                    SizeF ps = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                    if (fl == null || fl.length == 0 || ps == null) continue;
                    double diag = Math.sqrt(ps.getWidth() * ps.getWidth() + ps.getHeight() * ps.getHeight());
                    JSONObject o = new JSONObject();
                    o.put("id", id);
                    o.put("eq", fl[0] * 43.27 / diag);
                    a.put(o);
                }
                return a.toString();
            } catch (Exception e) {
                return "[]";
            }
        }


        // Captures one full-resolution JPEG through Camera2. The WebView preview
        // must be stopped before calling this method so Camera2 can own the device.
        @JavascriptInterface
        public String capture() {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return "";
            final CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            final HandlerThread thread = new HandlerThread("ZoomCam-Camera2");
            thread.start();
            final Handler handler = new Handler(thread.getLooper());
            final CountDownLatch done = new CountDownLatch(1);
            final AtomicReference<byte[]> jpeg = new AtomicReference<>();
            final AtomicReference<CameraDevice> deviceRef = new AtomicReference<>();
            final AtomicReference<CameraCaptureSession> sessionRef = new AtomicReference<>();
            final AtomicReference<ImageReader> readerRef = new AtomicReference<>();
            try {
                String selected = null;
                double best = Double.MAX_VALUE;
                for (String id : manager.getCameraIdList()) {
                    CameraCharacteristics cc = manager.getCameraCharacteristics(id);
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;
                    float[] focal = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                    SizeF physical = cc.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                    if (focal == null || focal.length == 0 || physical == null) continue;
                    double diagonal = Math.sqrt(physical.getWidth()*physical.getWidth()+physical.getHeight()*physical.getHeight());
                    double eq = focal[0] * 43.27 / diagonal;
                    // Prefer the main rear module (roughly 24-30mm equivalent).
                    double score = (eq >= 19 && eq <= 38) ? Math.abs(eq-26) : 100+Math.abs(eq-26);
                    if (score < best) { best=score; selected=id; }
                }
                if (selected == null) return "";
                final CameraCharacteristics chars = manager.getCameraCharacteristics(selected);
                android.hardware.camera2.params.StreamConfigurationMap map =
                    chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null) return "";
                Size[] sizes = map.getOutputSizes(ImageFormat.JPEG);
                if (sizes == null || sizes.length == 0) return "";
                Arrays.sort(sizes, new Comparator<Size>() {
                    @Override public int compare(Size a, Size b) {
                        long aa=(long)a.getWidth()*a.getHeight(), bb=(long)b.getWidth()*b.getHeight();
                        return Long.compare(bb, aa);
                    }
                });
                Size chosen = sizes[0];
                final ImageReader reader = ImageReader.newInstance(chosen.getWidth(), chosen.getHeight(), ImageFormat.JPEG, 2);
                readerRef.set(reader);
                reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                    @Override public void onImageAvailable(ImageReader source) {
                        Image image = null;
                        try {
                            image = source.acquireNextImage();
                            if (image != null) {
                                java.nio.ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                                byte[] data = new byte[buffer.remaining()];
                                buffer.get(data);
                                jpeg.set(data);
                            }
                        } catch (Exception ignored) {
                        } finally {
                            if (image != null) image.close();
                            done.countDown();
                        }
                    }
                }, handler);
                manager.openCamera(selected, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice camera) {
                        deviceRef.set(camera);
                        try {
                            camera.createCaptureSession(Collections.singletonList(reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession session) {
                                        sessionRef.set(session);
                                        try {
                                            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                            request.addTarget(reader.getSurface());
                                            request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                            request.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                                            request.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                                            int[] nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
                                            if (nrModes != null) {
                                                for (int mode : nrModes) {
                                                    if (mode == CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) {
                                                        request.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
                                                        break;
                                                    }
                                                }
                                            }
                                            int[] edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
                                            if (edgeModes != null) {
                                                for (int mode : edgeModes) {
                                                    if (mode == CaptureRequest.EDGE_MODE_HIGH_QUALITY) {
                                                        request.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY);
                                                        break;
                                                    }
                                                }
                                            }
                                            Integer orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
                                            if (orientation != null) request.set(CaptureRequest.JPEG_ORIENTATION, orientation);
                                            session.capture(request.build(), new CameraCaptureSession.CaptureCallback() {}, handler);
                                        } catch (Exception e) { done.countDown(); }
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession session) { done.countDown(); }
                                }, handler);
                        } catch (Exception e) { done.countDown(); }
                    }
                    @Override public void onDisconnected(CameraDevice camera) { camera.close(); done.countDown(); }
                    @Override public void onError(CameraDevice camera, int error) { camera.close(); done.countDown(); }
                }, handler);
                if (!done.await(18, TimeUnit.SECONDS)) return "";
                byte[] data = jpeg.get();
                return data == null ? "" : Base64.encodeToString(data, Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            } finally {
                CameraCaptureSession session = sessionRef.get();
                if (session != null) try { session.close(); } catch (Exception ignored) {}
                CameraDevice device = deviceRef.get();
                if (device != null) try { device.close(); } catch (Exception ignored) {}
                ImageReader reader = readerRef.get();
                if (reader != null) try { reader.close(); } catch (Exception ignored) {}
                handler.post(new Runnable() { @Override public void run() { thread.quitSafely(); } });
            }
        }

        @JavascriptInterface
        public String save(String b64, String name) {
            try {
                byte[] d = Base64.decode(b64, Base64.DEFAULT);
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ZoomCam");
                v.put(MediaStore.Images.Media.IS_PENDING, 1);
                ContentResolver cr = getContentResolver();
                Uri u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (u == null) return "";
                OutputStream o = cr.openOutputStream(u);
                o.write(d);
                o.close();
                v.clear();
                v.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(u, v, null, null);
                return String.valueOf(ContentUris.parseId(u));
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean del(String id) {
            try {
                Uri u = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id));
                return getContentResolver().delete(u, null, null) > 0;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void share(final String id) {
            runOnUiThread(new Runnable() {
                public void run() {
                    try {
                        Uri u = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Long.parseLong(id));
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType("image/jpeg");
                        i.putExtra(Intent.EXTRA_STREAM, u);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "শেয়ার"));
                    } catch (Exception e) {
                    }
                }
            });
        }
    }
}
