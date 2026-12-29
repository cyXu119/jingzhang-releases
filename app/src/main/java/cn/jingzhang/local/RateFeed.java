package cn.jingzhang.local;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * 固定请求当天公布的整张参考汇率表，没有查询参数、请求体或账本输入。
 */
final class RateFeed {
    private static final String FEED = "https://api.frankfurter.dev/v2/providers/ecb/rates";
    private static final int TIMEOUT_MS = 8_000;
    private static final int LIMIT = 32 * 1024;
    private static final int BUFFER = 2048;

    private RateFeed() {}

    static String download() throws IOException {
        HttpsURLConnection web = (HttpsURLConnection) new URL(FEED).openConnection();
        try {
            web.setRequestMethod("GET");
            web.setRequestProperty("Accept", "application/json");
            web.setRequestProperty("User-Agent", "Jingzhang/1.0");
            web.setInstanceFollowRedirects(false);
            web.setUseCaches(false);
            web.setConnectTimeout(TIMEOUT_MS);
            web.setReadTimeout(TIMEOUT_MS);
            if (web.getResponseCode() != HttpsURLConnection.HTTP_OK || web.getContentLengthLong() > LIMIT) {
                throw new IOException("未获取到汇率表");
            }
            String type = web.getContentType();
            if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("application/json")) {
                throw new IOException("汇率表格式不符");
            }
            try (InputStream input = web.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] bytes = new byte[BUFFER];
                int size;
                while ((size = input.read(bytes)) != -1) {
                    if (data.size() + size > LIMIT) {
                        throw new IOException("汇率表过大");
                    }
                    data.write(bytes, 0, size);
                }
                return data.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            web.disconnect();
        }
    }
}
