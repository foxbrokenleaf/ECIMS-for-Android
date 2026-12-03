package org.fbl.ecims.api;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 测试用的极简 HTTP 服务器（{@code java.net.ServerSocket} 实现）。
 *
 * <p>Android 单元测试的编译类路径下没有 {@code com.sun.net.httpserver}，
 * 所以这里手写请求解析，只覆盖联调需要的子集：一次请求/一次响应、Content-Length 请求体，
 * 支持 JSON 与二进制响应（Excel 导出测试）。
 */
final class TestHttpServer implements Closeable {

    static final class Request {
        String method;
        String path;
        String rawQuery;
        String body = "";
        final Map<String, String> headers = new LinkedHashMap<>();

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }

    private final ServerSocket serverSocket;
    private final Thread thread;
    private final AtomicReference<Request> lastRequest = new AtomicReference<>();
    private volatile int replyStatus = 200;
    private volatile byte[] replyPayload = "{}".getBytes(StandardCharsets.UTF_8);
    private volatile String replyContentType = "application/json; charset=utf-8";
    private final Map<String, String> replyHeaders = new LinkedHashMap<>();

    TestHttpServer() throws IOException {
        serverSocket = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        thread = new Thread(this::acceptLoop, "test-http-server");
        thread.setDaemon(true);
    }

    void start() {
        thread.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + serverSocket.getLocalPort();
    }

    Request lastRequest() {
        return lastRequest.get();
    }

    void reply(int status, String body) {
        replyBinary(status, body.getBytes(StandardCharsets.UTF_8),
                "application/json; charset=utf-8", null);
    }

    void replyBinary(int status, byte[] payload, String contentType, Map<String, String> headers) {
        this.replyStatus = status;
        this.replyPayload = payload == null ? new byte[0] : payload;
        this.replyContentType = contentType;
        this.replyHeaders.clear();
        if (headers != null) {
            this.replyHeaders.putAll(headers);
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                handle(socket);
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket socket) {
        try (Socket connection = socket) {
            connection.setSoTimeout(5_000);
            InputStream input = connection.getInputStream();
            String requestLine = readLine(input);
            if (requestLine == null) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 3) {
                return;
            }
            Request request = new Request();
            request.method = parts[0];
            String target = parts[1];
            int mark = target.indexOf('?');
            request.path = mark >= 0 ? target.substring(0, mark) : target;
            request.rawQuery = mark >= 0 ? target.substring(mark + 1) : null;

            String line;
            while ((line = readLine(input)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    request.headers.put(
                            line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }

            String contentLength = request.header("content-length");
            if (contentLength != null) {
                int length = Integer.parseInt(contentLength.trim());
                byte[] buffer = new byte[length];
                int offset = 0;
                while (offset < length) {
                    int read = input.read(buffer, offset, length - offset);
                    if (read < 0) {
                        break;
                    }
                    offset += read;
                }
                request.body = new String(buffer, 0, offset, StandardCharsets.UTF_8);
            }
            lastRequest.set(request);

            byte[] payload = replyPayload;
            OutputStream output = connection.getOutputStream();
            StringBuilder head = new StringBuilder()
                    .append("HTTP/1.1 ").append(replyStatus).append(' ')
                    .append(reason(replyStatus)).append("\r\n")
                    .append("Content-Type: ").append(replyContentType).append("\r\n")
                    .append("Content-Length: ").append(payload.length).append("\r\n");
            for (Map.Entry<String, String> entry : replyHeaders.entrySet()) {
                head.append(entry.getKey()).append(": ").append(entry.getValue()).append("\r\n");
            }
            head.append("Connection: close\r\n\r\n");
            output.write(head.toString().getBytes(StandardCharsets.US_ASCII));
            output.write(payload);
            output.flush();
        } catch (IOException ignored) {
            // 测试辅助：连接异常直接结束本次处理
        }
    }

    private static String reason(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 201:
                return "Created";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            default:
                return "Status";
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int value;
        boolean any = false;
        while ((value = input.read()) != -1) {
            any = true;
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                buffer.write(value);
            }
        }
        if (!any) {
            return null;
        }
        return buffer.toString("UTF-8");
    }
}
