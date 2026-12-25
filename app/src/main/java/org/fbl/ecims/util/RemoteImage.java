package org.fbl.ecims.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 下载并解码元件图片。项目没有引入 Glide / Coil，这里只处理详情顶部的静态图：
 * 限制响应大小并按下采样解码，避免大图拖垮内存。
 */
public final class RemoteImage {

    private static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;

    private RemoteImage() {
    }

    /**
     * @param token 同源媒体才传 token；外部 CDN 传 {@code null}，避免泄漏凭证
     * @param maxSide 解码后最长边的大致上限（px）
     */
    public static Bitmap fetch(String url, String token, int maxSide) throws IOException {
        if (url == null || url.trim().isEmpty()) {
            throw new IOException("empty image url");
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url.trim()).openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "image/*");
            if (token != null && !token.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status);
            }
            byte[] data;
            try (InputStream input = connection.getInputStream()) {
                data = readFully(input, MAX_BYTES);
            }
            if (data.length == 0) {
                throw new IOException("empty image");
            }

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw new IOException("not an image");
            }
            int sample = 1;
            int limit = Math.max(1, maxSide);
            while (sample < 64
                    && (bounds.outWidth / sample > limit || bounds.outHeight / sample > limit)) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (bitmap == null) {
                throw new IOException("decode failed");
            }
            return bitmap;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] readFully(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("image too large");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }
}
