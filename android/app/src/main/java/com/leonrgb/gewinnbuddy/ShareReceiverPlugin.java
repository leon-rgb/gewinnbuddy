package com.leonrgb.gewinnbuddy;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

@CapacitorPlugin(name = "ShareReceiver")
public class ShareReceiverPlugin extends Plugin {

    private static final int MAX_IMAGES = 3;
    private static final int MAX_DIMENSION_PX = 1600;
    private static final int JPEG_QUALITY = 84;

    private JSObject pendingShare = null;

    @Override
    protected void handleOnNewIntent(Intent intent) {
        super.handleOnNewIntent(intent);
        if (intent == null) {
            return;
        }
        JSObject extracted = extractShareFromIntent(intent);
        if (extracted != null && extracted.optBoolean("hasShare", false)) {
            if (hasListeners("shareReceived")) {
                notifyListeners("shareReceived", extracted);
            } else {
                pendingShare = extracted;
            }
        }
    }

    @PluginMethod
    public void consumePendingShare(PluginCall call) {
        if (pendingShare != null && pendingShare.optBoolean("hasShare", false)) {
            JSObject result = pendingShare;
            pendingShare = null;
            call.resolve(result);
            return;
        }

        Intent launchIntent = getActivity() != null ? getActivity().getIntent() : null;
        if (launchIntent != null) {
            JSObject extracted = extractShareFromIntent(launchIntent);
            if (extracted != null && extracted.optBoolean("hasShare", false)) {
                call.resolve(extracted);
                return;
            }
        }

        JSObject empty = new JSObject();
        empty.put("hasShare", false);
        empty.put("text", "");
        empty.put("images", new JSArray());
        call.resolve(empty);
    }

    @PluginMethod
    public void openInstagram(PluginCall call) {
        String url = call.getString("url", "");
        if (url != null) {
            url = url.trim();
        } else {
            url = "";
        }

        if (!url.isEmpty()) {
            Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            viewIntent.setPackage("com.instagram.android");
            viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                getContext().startActivity(viewIntent);
                call.resolve();
                return;
            } catch (ActivityNotFoundException ignored) {
                Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                browserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(browserIntent);
                call.resolve();
                return;
            }
        }

        Intent launchInstagram = getContext()
            .getPackageManager()
            .getLaunchIntentForPackage("com.instagram.android");

        if (launchInstagram != null) {
            launchInstagram.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(launchInstagram);
            call.resolve();
            return;
        }

        Intent fallbackBrowser = new Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.instagram.com/")
        );
        fallbackBrowser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(fallbackBrowser);
        call.resolve();
    }

    private JSObject extractShareFromIntent(Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return null;
        }

        String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (sharedText == null) {
            sharedText = "";
        } else {
            sharedText = sharedText.trim();
        }

        List<Uri> imageUris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri singleUri = getParcelableExtraCompat(intent, Intent.EXTRA_STREAM, Uri.class);
            if (singleUri != null) {
                imageUris.add(singleUri);
            }
        } else {
            ArrayList<Uri> multiUris = getParcelableArrayListExtraCompat(
                intent,
                Intent.EXTRA_STREAM,
                Uri.class
            );
            if (multiUris != null) {
                imageUris.addAll(multiUris);
            }
        }

        if (imageUris.isEmpty() && intent.getClipData() != null) {
            ClipData clipData = intent.getClipData();
            for (int i = 0; i < clipData.getItemCount() && imageUris.size() < MAX_IMAGES; i++) {
                ClipData.Item item = clipData.getItemAt(i);
                if (item.getUri() != null) {
                    imageUris.add(item.getUri());
                } else if (sharedText.isEmpty() && item.getText() != null) {
                    sharedText = item.getText().toString().trim();
                }
            }
        }

        JSArray encodedImages = new JSArray();
        for (int i = 0; i < imageUris.size() && encodedImages.length() < MAX_IMAGES; i++) {
            String base64 = readAndCompressImage(imageUris.get(i));
            if (base64 != null && !base64.isEmpty()) {
                encodedImages.put(base64);
            }
        }

        // Prevent re-processing on screen rotation or activity recreation
        intent.setAction(Intent.ACTION_MAIN);
        intent.removeExtra(Intent.EXTRA_TEXT);
        intent.removeExtra(Intent.EXTRA_STREAM);
        intent.setClipData(null);

        boolean hasShare = !sharedText.isEmpty() || encodedImages.length() > 0;
        JSObject payload = new JSObject();
        payload.put("hasShare", hasShare);
        payload.put("text", sharedText);
        payload.put("images", encodedImages);
        return payload;
    }

    private String readAndCompressImage(Uri uri) {
        ContentResolver resolver = getContext().getContentResolver();
        try {
            BitmapFactory.Options boundsOpts = new BitmapFactory.Options();
            boundsOpts.inJustDecodeBounds = true;
            try (InputStream boundsStream = resolver.openInputStream(uri)) {
                if (boundsStream == null) return null;
                BitmapFactory.decodeStream(boundsStream, null, boundsOpts);
            }

            int srcWidth = boundsOpts.outWidth;
            int srcHeight = boundsOpts.outHeight;
            if (srcWidth <= 0 || srcHeight <= 0) {
                return null;
            }

            int sampleSize = 1;
            int maxSrc = Math.max(srcWidth, srcHeight);
            while ((maxSrc / sampleSize) > MAX_DIMENSION_PX * 2) {
                sampleSize *= 2;
            }

            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = sampleSize;
            Bitmap decoded;
            try (InputStream decodeStream = resolver.openInputStream(uri)) {
                if (decodeStream == null) return null;
                decoded = BitmapFactory.decodeStream(decodeStream, null, decodeOpts);
            }
            if (decoded == null) {
                return null;
            }

            Bitmap scaled = decoded;
            int w = decoded.getWidth();
            int h = decoded.getHeight();
            int maxDim = Math.max(w, h);
            if (maxDim > MAX_DIMENSION_PX) {
                float ratio = (float) MAX_DIMENSION_PX / (float) maxDim;
                int targetW = Math.max(1, Math.round(w * ratio));
                int targetH = Math.max(1, Math.round(h * ratio));
                scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true);
                if (scaled != decoded) {
                    decoded.recycle();
                }
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos);
            scaled.recycle();
            return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
        } catch (Exception ignored) {
            return null;
        }
    }

    @SuppressWarnings({"deprecation", "unchecked"})
    private static <T> T getParcelableExtraCompat(Intent intent, String name, Class<T> clazz) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(name, clazz);
        }
        return (T) intent.getParcelableExtra(name);
    }

    @SuppressWarnings({"deprecation", "unchecked"})
    private static <T> ArrayList<T> getParcelableArrayListExtraCompat(
        Intent intent,
        String name,
        Class<T> clazz
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableArrayListExtra(name, clazz);
        }
        return (ArrayList<T>) intent.getParcelableArrayListExtra(name);
    }
}
