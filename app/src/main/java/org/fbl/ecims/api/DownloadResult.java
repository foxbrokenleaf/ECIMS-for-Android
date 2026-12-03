package org.fbl.ecims.api;

/** 二进制下载结果（Excel 导出等）。 */
public final class DownloadResult {

    public final byte[] data;
    public final String filename;
    public final String contentType;

    public DownloadResult(byte[] data, String filename, String contentType) {
        this.data = data;
        this.filename = filename;
        this.contentType = contentType;
    }
}
