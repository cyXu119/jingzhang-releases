package cn.jingzhang.local;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.ProtocolException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HttpsURLConnection;

/**
 * 单独下载公开版本信息和 APK，无需接触本地账本或 GitHub 登录凭证。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class UpdateDownload {
    /**
     * 公开版本信息最多读取 256 KiB。
     */
    private static final int MAX_METADATA = 256 * 1024;

    /**
     * 即使服务器持续发送少量字节也会结束传输。
     */
    private static final long MAX_DURATION = TimeUnit.MINUTES.toNanos(2);

    /**
     * 网络请求的连接和单次读取超时，单位为毫秒。
     */
    private static final int TIMEOUT_MS = 15_000;

    /**
     * 跳转仍须走官方 HTTPS 域名。
     */
    private static final String HTTPS = "https";

    /**
     * 部分资源节点使用 307 临时重定向。
     */
    private static final int TEMPORARY_REDIRECT = 307;

    private UpdateDownload() {}

    /**
     * 读取公开的最新正式版，不跟随接口重定向。
     *
     * @throws IOException 网络请求失败
     * @throws JSONException 未获取到完整的发布信息
     */
    static GitHubRelease latest() throws IOException, JSONException {
        HttpsURLConnection web = open(URI.create(GitHubRelease.LATEST), "application/vnd.github+json");
        try {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            read(web, data, MAX_METADATA);
            return GitHubRelease.parse(data.toString(StandardCharsets.UTF_8.name()));
        } finally {
            web.disconnect();
        }
    }

    /**
     * 仅向私有缓存文件写入，写完验证长度和摘要，失败时由调用方清理。
     *
     * @throws IOException 网络异常或实际文件不匹配
     */
    static void fetch(GitHubRelease release, File target) throws IOException {
        HttpsURLConnection web = open(URI.create(release.url()), "application/octet-stream");
        try {
            int status = web.getResponseCode();
            if (status == HttpsURLConnection.HTTP_MOVED_TEMP || status == TEMPORARY_REDIRECT) {
                URI location = assetLocation(web.getHeaderField("Location"));
                web.disconnect();
                web = open(location, "application/octet-stream");
            }
            MessageDigest digest = sha256();
            try (OutputStream output = new DigestOutputStream(new FileOutputStream(target), digest)) {
                long bytes = read(web, output, release.size());
                String hash = String.format(Locale.ROOT, "%064x", new BigInteger(1, digest.digest()));
                if (bytes != release.size() || !release.sha256().equals(hash)) {
                    throw new ProtocolException("安装包与发布信息不一致");
                }
            }
        } finally {
            web.disconnect();
        }
    }

    /**
     * GitHub 会为附件生成短效的下载链接，只接受官方资源域名。
     *
     * @throws ProtocolException 地址不属于受信任的下载服务
     */
    static URI assetLocation(String location) throws ProtocolException {
        URI uri;
        try {
            uri = URI.create(location == null ? "" : location);
        } catch (IllegalArgumentException invalid) {
            throw new ProtocolException("下载地址格式错误");
        }
        String host = uri.getHost();
        boolean allowed = "release-assets.githubusercontent.com".equals(host)
            || "objects.githubusercontent.com".equals(host)
            || "github-releases.githubusercontent.com".equals(host);
        boolean trustedOrigin = allowed && host.equals(uri.getRawAuthority());
        if (!trustedOrigin || !HTTPS.equals(uri.getScheme())) {
            throw new ProtocolException("下载地址不受信任");
        }
        return uri;
    }

    /**
     * 使用系统 HTTPS 验证，禁用缓存和自动跳转。
     *
     * @throws IOException 连接初始化失败
     */
    private static HttpsURLConnection open(URI uri, String accept) throws IOException {
        HttpsURLConnection web = (HttpsURLConnection) uri.toURL().openConnection();
        web.setInstanceFollowRedirects(false);
        web.setUseCaches(false);
        web.setConnectTimeout(TIMEOUT_MS);
        web.setReadTimeout(TIMEOUT_MS);
        web.setRequestProperty("User-Agent", "Jingzhang-Update");
        web.setRequestProperty("Accept", accept);
        web.setRequestProperty("Accept-Encoding", "identity");
        return web;
    }

    /**
     * 按实际接收的字节数限制传输，支持分块响应。
     *
     * @throws IOException 响应无效、超限或已停止下载
     */
    private static long read(HttpsURLConnection web, OutputStream output, long limit) throws IOException {
        if (web.getResponseCode() != HttpsURLConnection.HTTP_OK) {
            throw new IOException("GitHub 暂未提供此版本");
        }
        if (web.getContentLengthLong() > limit) {
            throw new ProtocolException("文件超出大小限制");
        }
        long start = System.nanoTime();
        long total = 0;
        try (InputStream input = web.getInputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted() || System.nanoTime() - start > MAX_DURATION) {
                    throw new InterruptedIOException("传输已停止");
                }
                total += count;
                if (total > limit) {
                    throw new ProtocolException("下载内容超出限制");
                }
                output.write(buffer, 0, count);
            }
        }
        return total;
    }

    /**
     * 使用 Android 内置的 SHA-256 实现。
     */
    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("无法验证下载内容", unavailable);
        }
    }
}
