package org.fbl.ecims.util;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.core.content.FileProvider;

import org.fbl.ecims.BuildConfig;
import org.fbl.ecims.api.ApiClient;
import org.fbl.ecims.api.ApiException;
import org.fbl.ecims.api.DownloadResult;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/**
 * Excel 导出：带 token 下载二进制响应，写入应用私有 exports 目录，
 * 再通过 FileProvider 交给 WPS / Excel 等应用打开。
 */
public final class Exports {

    public static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    public interface Callback {
        void onSaved(File file);

        void onError(ApiException error);
    }

    private Exports() {
    }

    public static void download(final Context context,
                                final ApiClient apiClient,
                                final String path,
                                final Map<String, String> params,
                                final Callback callback) {
        final Context appContext = context.getApplicationContext();
        Tasks.run(() -> {
            DownloadResult result = apiClient.download(path, params);
            if (result.data == null || result.data.length == 0) {
                throw new IOException("服务器返回空文件");
            }
            File dir = new File(appContext.getExternalFilesDir(null), "exports");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("无法创建导出目录");
            }
            File file = new File(dir, sanitize(result.filename));
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(result.data);
            }
            return file;
        }, new Tasks.Callback<File>() {
            @Override
            public void onSuccess(File value) {
                callback.onSaved(value);
            }

            @Override
            public void onError(ApiException error) {
                callback.onError(error);
            }
        });
    }

    /** @return 是否成功拉起查看器。 */
    public static boolean open(Context context, File file) {
        try {
            Uri uri = FileProvider.getUriForFile(context,
                    BuildConfig.APPLICATION_ID + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, XLSX_MIME);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String sanitize(String filename) {
        String name = filename == null ? "" : filename.trim();
        if (name.isEmpty()) {
            name = "labels-export.xlsx";
        }
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!name.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            name = name + ".xlsx";
        }
        return name;
    }
}
