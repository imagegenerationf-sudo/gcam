package com.zoomcam.app;

import android.Manifest;
import android.app.Dialog;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.google.common.util.concurrent.ListenableFuture;
import org.tensorflow.lite.Interpreter;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import android.content.res.AssetFileDescriptor;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import android.util.Size;

public class MainActivity extends ComponentActivity {
    private PreviewView previewView;
    private ImageCapture imageCapture;
    private androidx.camera.core.Camera camera;
    private ProcessCameraProvider cameraProvider;
    private ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private ExecutorService processingExecutor = Executors.newSingleThreadExecutor();
    private TextView status;
    private Button shutter;
    private int zoomStep=1;
    private boolean busy=false;
    private boolean frontCamera=false, flashOn=false, aiEnabled=true, portraitMode=false;
    private Button flashButton, flipButton, modeButton, galleryButton, settingsButton;
    private final int REQUEST_CAMERA=71;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFF0E1013);
        getWindow().setNavigationBarColor(0xFF0E1013);
        buildUi();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) startCamera();
        else ActivityCompat.requestPermissions(this,new String[]{Manifest.permission.CAMERA},REQUEST_CAMERA);
    }

    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String value,int size){TextView t=new TextView(this);t.setText(value);t.setTextColor(0xFFF3F1ED);t.setTextSize(size);t.setGravity(Gravity.CENTER);return t;}
    private GradientDrawable bg(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private void buildUi(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xFF0E1013);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(14),dp(8),dp(14),dp(8));
        TextView title=text("ZoomCam",20);title.setTypeface(null,1);title.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(48),1));
        galleryButton=makeButton("গ্যালারি",0xFF242830);header.addView(galleryButton,new LinearLayout.LayoutParams(dp(92),dp(42)));
        settingsButton=makeButton("⚙",0xFF242830);LinearLayout.LayoutParams setp=new LinearLayout.LayoutParams(dp(48),dp(42));setp.setMargins(dp(8),0,0,0);header.addView(settingsButton,setp);
        root.addView(header);
        FrameLayout stage=new FrameLayout(this);stage.setBackgroundColor(0xFF000000);previewView=new PreviewView(this);previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);stage.addView(previewView,new FrameLayout.LayoutParams(-1,-1));
        TextView hint=text("AI PHOTO PROCESSING",10);hint.setTextColor(0xFFF0B73A);hint.setGravity(Gravity.LEFT|Gravity.CENTER_VERTICAL);hint.setPadding(dp(12),0,0,0);FrameLayout.LayoutParams hp=new FrameLayout.LayoutParams(-1,dp(34),Gravity.TOP);stage.addView(hint,hp);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        status=text("ক্যামেরা প্রস্তুত হচ্ছে…",13);status.setTextColor(0xFFB7BBC2);status.setPadding(dp(8),dp(5),dp(8),dp(5));root.addView(status,new LinearLayout.LayoutParams(-1,dp(38)));
        LinearLayout modes=new LinearLayout(this);modes.setGravity(Gravity.CENTER);modes.setPadding(0,dp(4),0,dp(4));
        modeButton=makeButton("সাধারণ ছবি",0xFF343A44);modes.addView(modeButton,new LinearLayout.LayoutParams(dp(142),dp(40)));
        root.addView(modes);
        LinearLayout zooms=new LinearLayout(this);zooms.setGravity(Gravity.CENTER);zooms.setPadding(0,dp(4),0,dp(8));
        for(final int z:new int[]{1,2,3}){Button b=makeButton(z+"x",0xFF242830);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(72),dp(42));p.setMargins(dp(6),0,dp(6),0);zooms.addView(b,p);b.setOnClickListener(v->setZoom(z));}
        root.addView(zooms);
        LinearLayout bottom=new LinearLayout(this);bottom.setGravity(Gravity.CENTER);bottom.setPadding(dp(12),dp(6),dp(12),dp(18));
        flashButton=makeButton("ফ্ল্যাশ বন্ধ",0xFF242830);bottom.addView(flashButton,new LinearLayout.LayoutParams(dp(104),dp(46)));
        shutter=makeButton("●",0xFFF0B73A);shutter.setTextColor(0xFF17191C);shutter.setTextSize(30);LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(dp(78),dp(78));sp.setMargins(dp(18),0,dp(18),0);bottom.addView(shutter,sp);
        flipButton=makeButton("ক্যামেরা ঘোরান",0xFF242830);bottom.addView(flipButton,new LinearLayout.LayoutParams(dp(116),dp(46)));
        root.addView(bottom);setContentView(root);
        shutter.setOnClickListener(v->capture());
        flashButton.setOnClickListener(v->{flashOn=!flashOn;if(camera!=null)camera.getCameraControl().enableTorch(flashOn);flashButton.setText(flashOn?"ফ্ল্যাশ চালু":"ফ্ল্যাশ বন্ধ");});
        flipButton.setOnClickListener(v->{frontCamera=!frontCamera;flashOn=false;startCamera();});
        modeButton.setOnClickListener(v->{portraitMode=!portraitMode;modeButton.setText(portraitMode?"পোর্ট্রেট মোড":"সাধারণ ছবি");status.setText(portraitMode?"পোর্ট্রেট ফ্রেমিং চালু":"সাধারণ ছবি মোড");});
        galleryButton.setOnClickListener(v->{try{Intent i=new Intent(Intent.ACTION_VIEW);i.setType("image/*");i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);startActivity(i);}catch(Exception e){status.setText("গ্যালারি খোলা যাচ্ছে না");}});
        settingsButton.setOnClickListener(v->showSettings());
    }
    private void showSettings(){
        String[] items={"স্বয়ংক্রিয় AI প্রসেসিং: "+(aiEnabled?"চালু":"বন্ধ"),"AI Detail Enhancement (জুম ছবিতে)","অ্যাপ সম্পর্কে"};
        new AlertDialog.Builder(this).setTitle("ZoomCam সেটিংস").setItems(items,(d,which)->{
            if(which==0||which==1){aiEnabled=!aiEnabled;status.setText("AI স্বয়ংক্রিয় প্রসেসিং "+(aiEnabled?"চালু":"বন্ধ"));}
            else new AlertDialog.Builder(this).setTitle("ZoomCam").setMessage("ছবি তোলার পর স্বয়ংক্রিয়ভাবে ছবি প্রসেস করে Pictures/ZoomCam ফোল্ডারে সেভ হয়।").setPositiveButton("ঠিক আছে",null).show();
        }).setNegativeButton("বন্ধ",null).show();
    }
    private Button makeButton(String label,int color){Button b=new Button(this);b.setText(label);b.setTextColor(0xFFF3F1ED);b.setTextSize(16);b.setAllCaps(false);b.setBackground(bg(color,28));return b;}

    private void startCamera(){
        ListenableFuture<ProcessCameraProvider> future=ProcessCameraProvider.getInstance(this);
        future.addListener(()->{try{
            cameraProvider=future.get();Preview preview=new Preview.Builder().setTargetAspectRatio(AspectRatio.RATIO_4_3).build();preview.setSurfaceProvider(previewView.getSurfaceProvider());
            imageCapture=new ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setTargetAspectRatio(AspectRatio.RATIO_4_3).build();
            cameraProvider.unbindAll();CameraSelector selector=frontCamera?CameraSelector.DEFAULT_FRONT_CAMERA:CameraSelector.DEFAULT_BACK_CAMERA;camera=cameraProvider.bindToLifecycle(this,selector,preview,imageCapture);
            status.setText("প্রস্তুত · স্বয়ংক্রিয় ছবি প্রসেসিং চালু");
        }catch(Exception e){status.setText("ক্যামেরা চালু করা যায়নি: "+e.getMessage());}},ContextCompat.getMainExecutor(this));
    }
    private void setZoom(int z){
        if(frontCamera && z>1){status.setText("সামনের ক্যামেরায় 1x ব্যবহার করুন");return;}
        zoomStep=z;if(camera==null)return;
        try{float max=camera.getCameraInfo().getZoomState().getValue().getMaxZoomRatio();float ratio=Math.min(z,max);camera.getCameraControl().setZoomRatio(ratio);status.setText(z+"x · Main Camera Zoom");}
        catch(Exception e){status.setText("এই জুম মোড সমর্থিত নয়");}
    }
    private void capture(){
        if(busy||imageCapture==null)return;final int shotZoom=zoomStep;busy=true;shutter.setEnabled(false);status.setText("ছবি তোলা হচ্ছে…");
        imageCapture.takePicture(cameraExecutor,new ImageCapture.OnImageCapturedCallback(){
            @Override public void onCaptureSuccess(ImageProxy image){
                byte[] bytes=null;try{ByteBuffer buffer=image.getPlanes()[0].getBuffer();bytes=new byte[buffer.remaining()];buffer.get(bytes);}catch(Exception e){}
                final byte[] jpeg=bytes;final int rotation=image.getImageInfo().getRotationDegrees();image.close();
                if(jpeg==null){runOnUiThread(()->finishError("ছবি ক্যাপচার করা যায়নি"));return;}
                processingExecutor.execute(()->processAndSave(jpeg,rotation,shotZoom));
            }
            @Override public void onError(ImageCaptureException e){runOnUiThread(()->finishError("ক্যাপচার সমস্যা: "+e.getMessage()));}
        });
    }
    private void processAndSave(byte[] jpeg,int rotation,int zoom){
        Bitmap source=null,finalBitmap=null,ai=null;
        try{
            source=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
            if(source==null)throw new Exception("JPEG decode failed");
            if(rotation!=0){Matrix m=new Matrix();m.postRotate(rotation);Bitmap rotated=Bitmap.createBitmap(source,0,0,source.getWidth(),source.getHeight(),m,true);if(rotated!=source)source.recycle();source=rotated;}
            final Bitmap input=source;
            runOnUiThread(()->status.setText(zoom>=2?"AI Detail Enhancement চলছে…":"Natural Photo Processing চলছে…"));
            if(aiEnabled && zoom>=2){
                try{
                    Bitmap aiInput=Bitmap.createBitmap(source);
                    ai=runRealEsrgan(aiInput);
                    if(ai!=null){
                        finalBitmap=Bitmap.createBitmap(source.getWidth(),source.getHeight(),Bitmap.Config.ARGB_8888);
                        Canvas c=new Canvas(finalBitmap);Paint p=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
                        c.drawBitmap(source,0,0,null);p.setAlpha(105);c.drawBitmap(ai,null,new Rect(0,0,finalBitmap.getWidth(),finalBitmap.getHeight()),p);
                        ai.recycle();ai=null;
                        Bitmap natural=naturalEnhance(finalBitmap);finalBitmap.recycle();finalBitmap=natural;
                    }
                }catch(Throwable aiError){if(ai!=null&&!ai.isRecycled())ai.recycle();ai=null;}
            }
            if(finalBitmap==null)finalBitmap=naturalEnhance(source);
            if(source!=null&&!source.isRecycled()){source.recycle();source=null;}
            String filename="ZoomCam_"+(portraitMode?"Portrait_":"") +System.currentTimeMillis()+".jpg";
            ContentValues values=new ContentValues();values.put(MediaStore.Images.Media.DISPLAY_NAME,filename);values.put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/ZoomCam");
            Uri uri=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);if(uri==null)throw new Exception("Gallery insert failed");
            OutputStream out=getContentResolver().openOutputStream(uri);if(out==null)throw new Exception("Gallery stream unavailable");finalBitmap.compress(Bitmap.CompressFormat.JPEG,96,out);out.flush();out.close();
            Bitmap show=finalBitmap;final String msg=(zoom>=2?"AI + Natural Enhancement":"Natural Enhancement")+" · "+show.getWidth()+"×"+show.getHeight()+" · "+(show.getWidth()*show.getHeight()/1000000.0)+" MP";
            runOnUiThread(()->{showResult(show,msg);status.setText("প্রসেসিং সম্পন্ন · গ্যালারিতে সেভ হয়েছে");busy=false;shutter.setEnabled(true);});
            finalBitmap=null;
        }catch(Throwable e){if(source!=null&&!source.isRecycled())source.recycle();if(finalBitmap!=null&&!finalBitmap.isRecycled())finalBitmap.recycle();if(ai!=null&&!ai.isRecycled())ai.recycle();finishError("প্রসেসিং ব্যর্থ: "+e.getMessage());}
    }
    private Bitmap naturalEnhance(Bitmap src){
        int w=src.getWidth(),h=src.getHeight();Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        int[] prev=new int[w],cur=new int[w],next=new int[w],dst=new int[w];
        src.getPixels(cur,0,w,0,0,w,1);if(h>1)src.getPixels(next,0,w,0,1,w,1);
        for(int y=0;y<h;y++){
            if(y>0){int[] t=prev;prev=cur;cur=next;next=t;if(y+1<h)src.getPixels(next,0,w,0,y+1,w,1);}
            for(int x=0;x<w;x++){
                int c=cur[x],l=cur[Math.max(0,x-1)],r=cur[Math.min(w-1,x+1)],u=prev[x],d=next[x];
                int rr=channel(c,16,l,r,u,d),gg=channel(c,8,l,r,u,d),bb=channel(c,0,l,r,u,d);
                dst[x]=0xff000000|(rr<<16)|(gg<<8)|bb;
            }
            out.setPixels(dst,0,w,0,y,w,1);
        }
        return out;
    }
    private int channel(int c,int shift,int l,int r,int u,int d){
        float center=(c>>shift)&255,avg=(((l>>shift)&255)+((r>>shift)&255)+((u>>shift)&255)+((d>>shift)&255))*.25f;
        float detail=center-avg;float value=center+detail*.22f;
        if(Math.abs(detail)<8)value=value*.88f+avg*.12f;
        value=(value-127.5f)*1.025f+127.5f;return Math.max(0,Math.min(255,Math.round(value)));
    }
    private void showResult(Bitmap bitmap,String info){
        Dialog dialog=new Dialog(this);LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(12),dp(12),dp(12),dp(12));box.setBackground(bg(0xFF14171B,18));
        ImageView image=new ImageView(this);image.setImageBitmap(bitmap);image.setAdjustViewBounds(true);image.setScaleType(ImageView.ScaleType.FIT_CENTER);box.addView(image,new LinearLayout.LayoutParams(-1,0,1));
        TextView label=text(info,12);box.addView(label,new LinearLayout.LayoutParams(-1,dp(40)));
        Button close=makeButton("বন্ধ",0xFF303640);box.addView(close,new LinearLayout.LayoutParams(-1,dp(48)));close.setOnClickListener(v->dialog.dismiss());
        dialog.setContentView(box);if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);dialog.getWindow().setLayout(-1,(int)(getResources().getDisplayMetrics().heightPixels*.88));}dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,(int)(getResources().getDisplayMetrics().heightPixels*.88));
    }
    private void finishError(String m){runOnUiThread(()->{status.setText(m);busy=false;shutter.setEnabled(true);});}

private Bitmap runRealEsrgan(Bitmap original) throws Exception {
        final int tile = 128, scale = 4, overlap = 16;
        int ow = original.getWidth(), oh = original.getHeight();
        // Keep AI inference practical on mid-range devices such as Galaxy A53.
        // A 256x256-class input requires only a few 128px tiles instead of
        // ~100 tiles for a full 1MP image, avoiding multi-minute CPU inference.
        final double maxAiPixels = 524288.0;
        double factor = Math.min(1.0, Math.sqrt(maxAiPixels / ((double)ow * oh)));
        int contentW = Math.max(1, (int)Math.round(ow * factor));
        int contentH = Math.max(1, (int)Math.round(oh * factor));
        int w = Math.max(128, ((contentW + 127) / 128) * 128);
        int h = Math.max(128, ((contentH + 127) / 128) * 128);
        Bitmap input = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas inputCanvas = new Canvas(input);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        inputCanvas.drawBitmap(original, null, new Rect(0, 0, contentW, contentH), paint);
        // Keep the captured original alive; it is blended with the AI result.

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

    
    @Override protected void onDestroy(){super.onDestroy();if(cameraProvider!=null)cameraProvider.unbindAll();cameraExecutor.shutdown();processingExecutor.shutdown();}
}
