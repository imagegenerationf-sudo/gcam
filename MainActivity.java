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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import org.tensorflow.lite.Interpreter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import android.content.res.AssetFileDescriptor;
import java.util.ArrayList;
import java.util.List;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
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


        // Pick the largest real JPEG size exposed by Camera2, including
        // high-resolution remosaic outputs. Keep a 4:3 preference and cap at
        // 70MP to avoid selecting pathological vendor sizes.
        private Size chooseStillSize(CameraCharacteristics chars) {
            android.hardware.camera2.params.StreamConfigurationMap map =
                chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) return null;
            ArrayList<Size> sizes = new ArrayList<>();
            Size[] regular = map.getOutputSizes(ImageFormat.JPEG);
            if (regular != null) for (Size z : regular) sizes.add(z);
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                Size[] high = map.getHighResolutionOutputSizes(ImageFormat.JPEG);
                if (high != null) for (Size z : high) {
                    boolean exists = false;
                    for (Size old : sizes) if (old.getWidth() == z.getWidth() && old.getHeight() == z.getHeight()) { exists = true; break; }
                    if (!exists) sizes.add(z);
                }
            }
            Size best = null;
            long bestPixels = 0;
            for (Size z : sizes) {
                long pixels = (long) z.getWidth() * z.getHeight();
                double aspect = (double) z.getWidth() / (double) z.getHeight();
                if (pixels > 70000000L || Math.abs(aspect - (4.0 / 3.0)) > 0.10) continue;
                if (pixels > bestPixels) { best = z; bestPixels = pixels; }
            }
            if (best == null) for (Size z : sizes) {
                long pixels = (long) z.getWidth() * z.getHeight();
                if (pixels <= 70000000L && pixels > bestPixels) { best = z; bestPixels = pixels; }
            }
            return best;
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
            final CountDownLatch sessionReady = new CountDownLatch(1);
            final CountDownLatch focusReady = new CountDownLatch(1);
            final CountDownLatch imageReady = new CountDownLatch(1);
            final AtomicReference<byte[]> jpeg = new AtomicReference<>();
            final AtomicReference<CameraDevice> deviceRef = new AtomicReference<>();
            final AtomicReference<CameraCaptureSession> sessionRef = new AtomicReference<>();
            final AtomicReference<ImageReader> readerRef = new AtomicReference<>();
            SurfaceTexture texture = null;
            Surface previewSurface = null;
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
                    double score = (eq >= 19 && eq <= 38) ? Math.abs(eq-26) : 100+Math.abs(eq-26);
                    if (score < best) { best=score; selected=id; }
                }
                if (selected == null) return "";
                final CameraCharacteristics chars = manager.getCameraCharacteristics(selected);
                android.hardware.camera2.params.StreamConfigurationMap map =
                    chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null) return "";
                Size[] previewSizes = map.getOutputSizes(SurfaceTexture.class);
                if (previewSizes == null || previewSizes.length == 0) return "";
                final Size stillSize = chooseStillSize(chars);
                if (stillSize == null) return "";
                // A remosaic/high-res frame contains far more real crop detail,
                // but five 64MP JPEGs can exhaust mobile memory. Use one high-res
                // source frame; retain multi-frame fusion for normal binned sizes.
                final int count = ((long) stillSize.getWidth() * stillSize.getHeight() > 20000000L)
                    ? 1 : requestedFrames;
                final CountDownLatch imageReady = new CountDownLatch(count);
                final List<String> jpegs = Collections.synchronizedList(new ArrayList<String>());
                Size previewSize = previewSizes[0];
                for (Size candidate : previewSizes) {
                    if (candidate.getWidth() <= 1280 && candidate.getHeight() <= 720 &&
                        (long)candidate.getWidth()*candidate.getHeight() >
                        (long)previewSize.getWidth()*previewSize.getHeight()) previewSize = candidate;
                }
                final ImageReader reader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, 2);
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
                            imageReady.countDown();
                        }
                    }
                }, handler);
                texture = new SurfaceTexture(0);
                texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                previewSurface = new Surface(texture);
                final Surface finalPreviewSurface = previewSurface;
                manager.openCamera(selected, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice camera) {
                        deviceRef.set(camera);
                        try {
                            camera.createCaptureSession(Arrays.asList(finalPreviewSurface, reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession session) {
                                        sessionRef.set(session);
                                        try {
                                            CaptureRequest.Builder preview = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                            preview.addTarget(finalPreviewSurface);
                                            preview.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                            preview.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                                            preview.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                                            int[] afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                                            boolean afSet = false;
                                            if (afModes != null) {
                                                for (int mode : afModes) {
                                                    if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                                                        preview.set(CaptureRequest.CONTROL_AF_MODE, mode); afSet = true; break;
                                                    }
                                                }
                                                if (!afSet) for (int mode : afModes) {
                                                    if (mode == CaptureRequest.CONTROL_AF_MODE_AUTO) {
                                                        preview.set(CaptureRequest.CONTROL_AF_MODE, mode); afSet = true; break;
                                                    }
                                                }
                                            }
                                            final boolean hasAf = afSet;
                                            session.setRepeatingRequest(preview.build(), new CameraCaptureSession.CaptureCallback() {
                                                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, android.hardware.camera2.TotalCaptureResult result) {
                                                    Integer af = result.get(CaptureResult.CONTROL_AF_STATE);
                                                    if (!hasAf || af == null ||
                                                        af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                                                        af == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ||
                                                        af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED) focusReady.countDown();
                                                }
                                            }, handler);
                                            sessionReady.countDown();
                                        } catch (Exception e) { sessionReady.countDown(); focusReady.countDown(); }
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession session) {
                                        sessionReady.countDown(); focusReady.countDown();
                                    }
                                }, handler);
                        } catch (Exception e) { sessionReady.countDown(); focusReady.countDown(); }
                    }
                    @Override public void onDisconnected(CameraDevice camera) { camera.close(); sessionReady.countDown(); focusReady.countDown(); }
                    @Override public void onError(CameraDevice camera, int error) { camera.close(); sessionReady.countDown(); focusReady.countDown(); }
                }, handler);
                if (!sessionReady.await(12, TimeUnit.SECONDS)) return "";
                CameraCaptureSession session = sessionRef.get();
                CameraDevice device = deviceRef.get();
                if (session == null || device == null) return "";
                // Allow continuous AF/AE to settle on the preview stream before the still.
                focusReady.await(5, TimeUnit.SECONDS);
                CaptureRequest.Builder still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                still.addTarget(reader.getSurface());
                still.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                still.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                still.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                int[] stillAfModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                if (stillAfModes != null) {
                    for (int mode : stillAfModes) {
                        if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                            still.set(CaptureRequest.CONTROL_AF_MODE, mode); break;
                        }
                    }
                }
                int[] oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
                if (oisModes != null) for (int mode : oisModes) {
                    if (mode == CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) {
                        still.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, mode); break;
                    }
                }
                int[] nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
                if (nrModes != null) for (int mode : nrModes) {
                    if (mode == CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) {
                        still.set(CaptureRequest.NOISE_REDUCTION_MODE, mode); break;
                    }
                }
                int[] edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
                if (edgeModes != null) for (int mode : edgeModes) {
                    if (mode == CaptureRequest.EDGE_MODE_HIGH_QUALITY) {
                        still.set(CaptureRequest.EDGE_MODE, mode); break;
                    }
                }
                Integer orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
                if (orientation != null) still.set(CaptureRequest.JPEG_ORIENTATION, orientation);
                session.capture(still.build(), new CameraCaptureSession.CaptureCallback() {}, handler);
                if (!imageReady.await(20, TimeUnit.SECONDS)) return "";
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
                if (previewSurface != null) try { previewSurface.release(); } catch (Exception ignored) {}
                if (texture != null) try { texture.release(); } catch (Exception ignored) {}
                handler.post(new Runnable() { @Override public void run() { thread.quitSafely(); } });
            }
        }

        @JavascriptInterface
        public String captureBurst(int requestedCount) {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return "[]";
            final int requestedFrames = Math.max(1, Math.min(5, requestedCount));
            final CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            final HandlerThread thread = new HandlerThread("ZoomCam-Camera2");
            thread.start();
            final Handler handler = new Handler(thread.getLooper());
            final CountDownLatch sessionReady = new CountDownLatch(1);
            final CountDownLatch focusReady = new CountDownLatch(1);
            final AtomicReference<CameraDevice> deviceRef = new AtomicReference<>();
            final AtomicReference<CameraCaptureSession> sessionRef = new AtomicReference<>();
            final AtomicReference<ImageReader> readerRef = new AtomicReference<>();
            SurfaceTexture texture = null;
            Surface previewSurface = null;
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
                    double score = (eq >= 19 && eq <= 38) ? Math.abs(eq-26) : 100+Math.abs(eq-26);
                    if (score < best) { best=score; selected=id; }
                }
                if (selected == null) return "[]";
                final CameraCharacteristics chars = manager.getCameraCharacteristics(selected);
                android.hardware.camera2.params.StreamConfigurationMap map =
                    chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null) return "";
                Size[] jpegSizes = map.getOutputSizes(ImageFormat.JPEG);
                Size[] previewSizes = map.getOutputSizes(SurfaceTexture.class);
                if (jpegSizes == null || jpegSizes.length == 0 || previewSizes == null || previewSizes.length == 0) return "";
                // Prefer the sensor's native ~16MP binned JPEG mode. Some
                // phones advertise a 64MP remosaic mode first, while the
                // normal full-quality still mode is around 16MP.
                Size chosenStill = null;
                double chosenScore = Double.MAX_VALUE;
                for (Size candidate : jpegSizes) {
                    double mp = ((double)candidate.getWidth()*candidate.getHeight())/1000000.0;
                    if (mp > 20.0) continue;
                    double aspect = (double)candidate.getWidth()/candidate.getHeight();
                    double score = Math.abs(mp-16.0) + Math.abs(aspect-(4.0/3.0))*8.0;
                    if (score < chosenScore) { chosenScore=score; chosenStill=candidate; }
                }
                if (chosenStill == null) {
                    chosenStill = jpegSizes[0];
                    for (Size candidate : jpegSizes) {
                        if ((long)candidate.getWidth()*candidate.getHeight() >
                            (long)chosenStill.getWidth()*chosenStill.getHeight()) chosenStill=candidate;
                    }
                }
                final Size stillSize = chosenStill;
                Size previewSize = previewSizes[0];
                for (Size candidate : previewSizes) {
                    if (candidate.getWidth() <= 1280 && candidate.getHeight() <= 720 &&
                        (long)candidate.getWidth()*candidate.getHeight() >
                        (long)previewSize.getWidth()*previewSize.getHeight()) previewSize = candidate;
                }
                final ImageReader reader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, count + 1);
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
                                jpegs.add(Base64.encodeToString(data, Base64.NO_WRAP));
                            }
                        } catch (Exception ignored) {
                        } finally {
                            if (image != null) image.close();
                            imageReady.countDown();
                        }
                    }
                }, handler);
                texture = new SurfaceTexture(0);
                texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                previewSurface = new Surface(texture);
                final Surface finalPreviewSurface = previewSurface;
                manager.openCamera(selected, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice camera) {
                        deviceRef.set(camera);
                        try {
                            camera.createCaptureSession(Arrays.asList(finalPreviewSurface, reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override public void onConfigured(CameraCaptureSession session) {
                                        sessionRef.set(session);
                                        try {
                                            CaptureRequest.Builder preview = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                            preview.addTarget(finalPreviewSurface);
                                            preview.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                            preview.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                                            preview.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                                            int[] afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                                            boolean afSet = false;
                                            if (afModes != null) {
                                                for (int mode : afModes) {
                                                    if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                                                        preview.set(CaptureRequest.CONTROL_AF_MODE, mode); afSet = true; break;
                                                    }
                                                }
                                                if (!afSet) for (int mode : afModes) {
                                                    if (mode == CaptureRequest.CONTROL_AF_MODE_AUTO) {
                                                        preview.set(CaptureRequest.CONTROL_AF_MODE, mode); afSet = true; break;
                                                    }
                                                }
                                            }
                                            final boolean hasAf = afSet;
                                            session.setRepeatingRequest(preview.build(), new CameraCaptureSession.CaptureCallback() {
                                                @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, android.hardware.camera2.TotalCaptureResult result) {
                                                    Integer af = result.get(CaptureResult.CONTROL_AF_STATE);
                                                    if (!hasAf || af == null ||
                                                        af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                                                        af == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ||
                                                        af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED) focusReady.countDown();
                                                }
                                            }, handler);
                                            sessionReady.countDown();
                                        } catch (Exception e) { sessionReady.countDown(); focusReady.countDown(); }
                                    }
                                    @Override public void onConfigureFailed(CameraCaptureSession session) {
                                        sessionReady.countDown(); focusReady.countDown();
                                    }
                                }, handler);
                        } catch (Exception e) { sessionReady.countDown(); focusReady.countDown(); }
                    }
                    @Override public void onDisconnected(CameraDevice camera) { camera.close(); sessionReady.countDown(); focusReady.countDown(); }
                    @Override public void onError(CameraDevice camera, int error) { camera.close(); sessionReady.countDown(); focusReady.countDown(); }
                }, handler);
                if (!sessionReady.await(12, TimeUnit.SECONDS)) return "";
                CameraCaptureSession session = sessionRef.get();
                CameraDevice device = deviceRef.get();
                if (session == null || device == null) return "";
                // Allow continuous AF/AE to settle on the preview stream before the still.
                focusReady.await(5, TimeUnit.SECONDS);
                CaptureRequest.Builder still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                still.addTarget(reader.getSurface());
                still.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                still.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                still.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO);
                int[] stillAfModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                if (stillAfModes != null) {
                    for (int mode : stillAfModes) {
                        if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                            still.set(CaptureRequest.CONTROL_AF_MODE, mode); break;
                        }
                    }
                }
                int[] oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
                if (oisModes != null) for (int mode : oisModes) {
                    if (mode == CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) {
                        still.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, mode); break;
                    }
                }
                int[] nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
                if (nrModes != null) for (int mode : nrModes) {
                    if (mode == CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) {
                        still.set(CaptureRequest.NOISE_REDUCTION_MODE, mode); break;
                    }
                }
                int[] edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
                if (edgeModes != null) for (int mode : edgeModes) {
                    if (mode == CaptureRequest.EDGE_MODE_HIGH_QUALITY) {
                        still.set(CaptureRequest.EDGE_MODE, mode); break;
                    }
                }
                Integer orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
                if (orientation != null) still.set(CaptureRequest.JPEG_ORIENTATION, orientation);
                for (int shot = 0; shot < count; shot++) {
                    session.capture(still.build(), new CameraCaptureSession.CaptureCallback() {}, handler);
                    if (shot < count - 1) Thread.sleep(90);
                }
                if (!imageReady.await(25, TimeUnit.SECONDS)) return "[]";
                JSONArray frames = new JSONArray();
                synchronized (jpegs) { for (String frame : jpegs) frames.put(frame); }
                return frames.toString();
            } catch (Exception e) {
                return "";
            } finally {
                CameraCaptureSession session = sessionRef.get();
                if (session != null) try { session.close(); } catch (Exception ignored) {}
                CameraDevice device = deviceRef.get();
                if (device != null) try { device.close(); } catch (Exception ignored) {}
                ImageReader reader = readerRef.get();
                if (reader != null) try { reader.close(); } catch (Exception ignored) {}
                if (previewSurface != null) try { previewSurface.release(); } catch (Exception ignored) {}
                if (texture != null) try { texture.release(); } catch (Exception ignored) {}
                handler.post(new Runnable() { @Override public void run() { thread.quitSafely(); } });
            }
        }

        @JavascriptInterface
        public boolean superResolve(final String requestId, final String jpegBase64) {
            try {
                new Thread(new Runnable() {
                    @Override public void run() {
                        String encoded = "";
                        String failure = "";
                        Bitmap source = null, result = null;
                        try {
                            byte[] input = Base64.decode(jpegBase64, Base64.DEFAULT);
                            source = BitmapFactory.decodeByteArray(input, 0, input.length);
                            if (source == null) throw new IllegalStateException("AI input JPEG decode failed");
                            result = runRealEsrgan(source);
                            if (result == null) throw new IllegalStateException("AI model returned an empty image");
                            ByteArrayOutputStream out = new ByteArrayOutputStream();
                            if (!result.compress(Bitmap.CompressFormat.JPEG, 94, out))
                                throw new IllegalStateException("AI JPEG encoding failed");
                            encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                        } catch (Throwable e) {
                            String message = e.getMessage();
                            failure = e.getClass().getSimpleName() + (message == null ? "" : ": " + message);
                            if (failure.length() > 180) failure = failure.substring(0, 180);
                            android.util.Log.e("ZoomCam-AI", "Real-ESRGAN inference failed", e);
                        } finally {
                            if (result != null && !result.isRecycled()) result.recycle();
                            if (source != null && !source.isRecycled()) source.recycle();
                        }
                        final String payload = encoded;
                        final String error = failure;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (web != null) web.evaluateJavascript("window.__zcAiDone(" + JSONObject.quote(requestId) + "," + JSONObject.quote(payload) + "," + JSONObject.quote(error) + ")", null);
                            }
                        });
                    }
                }, "ZoomCam-AI-SR").start();
                return true;
            } catch (Throwable e) {
                android.util.Log.e("ZoomCam-AI", "Could not start AI worker", e);
                return false;
            }
        }

        private Bitmap runRealEsrgan(Bitmap original) throws Exception {
            final int tile = 128, scale = 4, overlap = 16;
            int ow = original.getWidth(), oh = original.getHeight();
            // Keep AI inference practical on mid-range devices such as Galaxy A53.
            // A 256x256-class input requires only a few 128px tiles instead of
            // ~100 tiles for a full 1MP image, avoiding multi-minute CPU inference.
            final double maxAiPixels = 65536.0;
            double factor = Math.min(1.0, Math.sqrt(maxAiPixels / ((double)ow * oh)));
            int contentW = Math.max(1, (int)Math.round(ow * factor));
            int contentH = Math.max(1, (int)Math.round(oh * factor));
            int w = Math.max(128, ((contentW + 127) / 128) * 128);
            int h = Math.max(128, ((contentH + 127) / 128) * 128);
            Bitmap input = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas inputCanvas = new Canvas(input);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            inputCanvas.drawBitmap(original, null, new Rect(0, 0, contentW, contentH), paint);
            if (contentW != ow || contentH != oh) original.recycle();

            Interpreter.Options options = new Interpreter.Options();
            options.setNumThreads(4);
            AssetFileDescriptor afd = getAssets().openFd("Real-ESRGAN-General-x4v3.tflite");
            FileInputStream modelStream = new FileInputStream(afd.getFileDescriptor());
            FileChannel modelChannel = modelStream.getChannel();
            MappedByteBuffer modelBuffer = modelChannel.map(FileChannel.MapMode.READ_ONLY, afd.getStartOffset(), afd.getDeclaredLength());
            Interpreter interpreter = new Interpreter(modelBuffer, options);
            try {
                int[] inShape = interpreter.getInputTensor(0).shape();
                int[] outShape = interpreter.getOutputTensor(0).shape();
                boolean outputNhwc = outShape.length == 4 && outShape[0] == 1 &&
                    outShape[1] == 512 && outShape[2] == 512 && outShape[3] == 3;
                boolean outputNchw = outShape.length == 4 && outShape[0] == 1 &&
                    outShape[1] == 3 && outShape[2] == 512 && outShape[3] == 512;
                if (inShape.length != 4 || inShape[0] != 1 || inShape[1] != 128 ||
                    inShape[2] != 128 || inShape[3] != 3) {
                    throw new IllegalStateException("AI input tensor shape mismatch: " + java.util.Arrays.toString(inShape));
                }
                if (!outputNhwc && !outputNchw) {
                    throw new IllegalStateException("AI output tensor shape unsupported: " + java.util.Arrays.toString(outShape));
                }
                if (!"FLOAT32".equals(interpreter.getInputTensor(0).dataType().toString()) ||
                    !"FLOAT32".equals(interpreter.getOutputTensor(0).dataType().toString())) {
                    throw new IllegalStateException("AI model tensor type is not FLOAT32 (input=" +
                        interpreter.getInputTensor(0).dataType() + ", output=" +
                        interpreter.getOutputTensor(0).dataType() + ")");
                }
                Bitmap output = Bitmap.createBitmap(w * 4, h * 4, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(output);
                Paint draw = new Paint(Paint.FILTER_BITMAP_FLAG);
                List<Integer> xs = tileStarts(w), ys = tileStarts(h);
                float[] pixels = new float[tile * tile * 3];
                ByteBuffer in = ByteBuffer.allocateDirect(pixels.length * 4).order(ByteOrder.nativeOrder());
                // Size the output buffer from the model tensor rather than assuming
                // a fixed allocation. TFLite may update the buffer limit after run().
                int outputBytes = interpreter.getOutputTensor(0).numBytes();
                if (outputBytes < 3 * 512 * 512 * 4)
                    throw new IllegalStateException("AI output tensor buffer too small: " + outputBytes + " bytes");
                ByteBuffer out = ByteBuffer.allocateDirect(outputBytes).order(ByteOrder.nativeOrder());
                for (int yi = 0; yi < ys.size(); yi++) {
                    int y = ys.get(yi);
                    for (int xi = 0; xi < xs.size(); xi++) {
                        int x = xs.get(xi);
                        Bitmap patch = Bitmap.createBitmap(input, x, y, tile, tile);
                        int[] argb = new int[tile * tile];
                        patch.getPixels(argb, 0, tile, 0, 0, tile, tile);
                        patch.recycle();
                        int p = 0;
                        for (int color : argb) {
                            pixels[p++] = ((color >> 16) & 255) / 255.0f;
                            pixels[p++] = ((color >> 8) & 255) / 255.0f;
                            pixels[p++] = (color & 255) / 255.0f;
                        }
                        in.rewind(); in.asFloatBuffer().put(pixels);
                        in.rewind();
                        out.clear();
                        interpreter.run(in, out);
                        // Some TFLite delegates leave the output ByteBuffer limit at
                        // zero. Reset position AND limit before creating the FloatBuffer.
                        out.clear();
                        FloatBuffer values = out.asFloatBuffer();
                        int requiredValues = 3 * 512 * 512;
                        if (values.remaining() < requiredValues)
                            throw new IllegalStateException("AI output buffer has " + values.remaining() +
                                " floats; expected at least " + requiredValues);
                        int[] rgb = new int[512 * 512];
                        // TFLite exports may store RGB output as NHWC or NCHW.
                        // Read channels according to the actual tensor shape.
                        int plane = 512 * 512;
                        for (int q = 0; q < plane; q++) {
                            int ri = outputNhwc ? q * 3 : q;
                            int gi = outputNhwc ? q * 3 + 1 : plane + q;
                            int bi = outputNhwc ? q * 3 + 2 : plane * 2 + q;
                            int r = Math.max(0, Math.min(255, Math.round(values.get(ri) * 255f)));
                            int g = Math.max(0, Math.min(255, Math.round(values.get(gi) * 255f)));
                            int b = Math.max(0, Math.min(255, Math.round(values.get(bi) * 255f)));
                            rgb[q] = 0xff000000 | (r << 16) | (g << 8) | b;
                        }
                        Bitmap tileBitmap = Bitmap.createBitmap(rgb, 512, 512, Bitmap.Config.ARGB_8888);
                        int left = xi == 0 ? 0 : (xs.get(xi - 1) + tile - x) / 2;
                        int right = xi == xs.size() - 1 ? 0 : (x + tile - xs.get(xi + 1)) / 2;
                        int top = yi == 0 ? 0 : (ys.get(yi - 1) + tile - y) / 2;
                        int bottom = yi == ys.size() - 1 ? 0 : (y + tile - ys.get(yi + 1)) / 2;
                        Rect src = new Rect(left * 4, top * 4, (tile - right) * 4, (tile - bottom) * 4);
                        Rect dst = new Rect((x + left) * 4, (y + top) * 4, (x + tile - right) * 4, (y + tile - bottom) * 4);
                        canvas.drawBitmap(tileBitmap, src, dst, draw);
                        tileBitmap.recycle();
                    }
                }
                input.recycle();
                if (contentW != w || contentH != h) {
                    Bitmap cropped = Bitmap.createBitmap(output, 0, 0, contentW * 4, contentH * 4);
                    output.recycle();
                    return cropped;
                }
                return output;
            } finally {
                interpreter.close();
                try { modelChannel.close(); modelStream.close(); afd.close(); } catch (Exception ignored) {}
            }
        }

        private List<Integer> tileStarts(int length) {
            List<Integer> starts = new ArrayList<>();
            if (length <= 128) { starts.add(0); return starts; }
            int last = length - 128;
            // Non-overlapping tiles: minimizes CPU inference count and prevents
            // the previous 96px stride from creating ~100 model invocations.
            for (int p = 0; p < last; p += 128) starts.add(p);
            if (starts.isEmpty() || starts.get(starts.size() - 1) != last) starts.add(last);
            return starts;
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
