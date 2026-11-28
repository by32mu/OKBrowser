package com.bigfre.manager.browser;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLSocketFactory;

/** 极简 WebDAV 客户端：只做单个备份文件的 PUT / GET / 目录创建。 */
final class WebDavSync {

    static final String FILE_NAME = "x_browser_backup.json";
    /** 备份统一放进这个子目录，避免部分服务（如坚果云）根目录不能直接写文件。 */
    static final String SUB_DIR = "OKBrowser";
    private static final int TIMEOUT = 15000;

    private WebDavSync() {
    }

    static String dirUrl(String base) {
        String b = base == null ? "" : base.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        return b + "/" + SUB_DIR;
    }

    static String fileUrl(String base) {
        return dirUrl(base) + "/" + FILE_NAME;
    }

    static void upload(String base, String user, String pass, String json) throws IOException {
        if (base == null || base.trim().isEmpty()) {
            throw new IOException("请填写 WebDAV 地址");
        }
        String dir = base.trim();
        mkcol(dir, user, pass);
        mkcol(dirUrl(base), user, pass);
        HttpURLConnection conn = open(fileUrl(base), user, pass);
        conn.setRequestMethod("PUT");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(data.length);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(data);
        }
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            throw new IOException("上传失败，HTTP " + code + hint(code));
        }
        conn.disconnect();
    }

    /** 返回云端备份内容，文件不存在时返回 null。 */
    static String download(String base, String user, String pass) throws IOException {
        if (base == null || base.trim().isEmpty()) {
            throw new IOException("请填写 WebDAV 地址");
        }
        HttpURLConnection conn = open(fileUrl(base), user, pass);
        conn.setRequestMethod("GET");
        int code = conn.getResponseCode();
        if (code == 404) {
            conn.disconnect();
            return null;
        }
        if (code < 200 || code >= 300) {
            throw new IOException("下载失败，HTTP " + code + hint(code));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = conn.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
        conn.disconnect();
        return out.toString("UTF-8");
    }

    private static String hint(int code) {
        switch (code) {
            case 401:
                return "（账号或密码错误）";
            case 403:
                return "（没有写入权限）";
            case 404:
                return "（路径不存在，请检查地址）";
            case 405:
                return "（服务器不允许该操作）";
            case 409:
                return "（上级目录不存在）";
            case 507:
                return "（云端空间不足）";
            default:
                return "";
        }
    }

    /**
     * 用原始 Socket 发 MKCOL：HttpURLConnection 只允许标准方法，MKCOL 会直接抛
     * ProtocolException，导致目录一直建不出来、PUT 报 409。
     */
    private static void mkcol(String dir, String user, String pass) {
        Socket socket = null;
        try {
            URL u = new URL(normalize(dir));
            boolean https = "https".equalsIgnoreCase(u.getProtocol());
            String host = u.getHost();
            int port = u.getPort() == -1 ? (https ? 443 : 80) : u.getPort();
            String path = u.getFile();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), TIMEOUT);
            socket.setSoTimeout(TIMEOUT);
            if (https) {
                socket = ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(socket, host, port, true);
            }
            StringBuilder req = new StringBuilder();
            req.append("MKCOL ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append("\r\n");
            req.append("User-Agent: OKBrowser-WebDAV\r\n");
            if (user != null && !user.isEmpty()) {
                String token = user + ":" + (pass == null ? "" : pass);
                req.append("Authorization: Basic ")
                        .append(Base64.encodeToString(token.getBytes(StandardCharsets.UTF_8),
                                Base64.NO_WRAP))
                        .append("\r\n");
            }
            req.append("Content-Length: 0\r\n");
            req.append("Connection: close\r\n\r\n");
            OutputStream os = socket.getOutputStream();
            os.write(req.toString().getBytes(StandardCharsets.UTF_8));
            os.flush();
            // 只需读掉状态行；201 新建成功、405 已存在都无需额外处理
            InputStream in = socket.getInputStream();
            StringBuilder line = new StringBuilder();
            int b;
            while ((b = in.read()) != -1 && b != '\n' && line.length() < 64) {
                if (b != '\r') {
                    line.append((char) b);
                }
            }
        } catch (Exception ignored) {
            // 目录已存在或服务端不允许创建，交给后续 PUT 报错
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String normalize(String url) {
        String u = url == null ? "" : url.trim();
        if (!u.contains("://")) {
            u = "https://" + u;
        }
        return u;
    }

    private static HttpURLConnection open(String url, String user, String pass)
            throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(normalize(url)).openConnection();
        conn.setConnectTimeout(TIMEOUT);
        conn.setReadTimeout(TIMEOUT);
        conn.setRequestProperty("User-Agent", "OKBrowser-WebDAV");
        if (user != null && !user.isEmpty()) {
            String token = user + ":" + (pass == null ? "" : pass);
            conn.setRequestProperty("Authorization",
                    "Basic " + Base64.encodeToString(
                            token.getBytes(StandardCharsets.UTF_8),
                            Base64.NO_WRAP));
        }
        return conn;
    }
}
