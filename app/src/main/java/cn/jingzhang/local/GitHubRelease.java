package cn.jingzhang.local;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只接受静账发布仓库中与正式版标签对应的安装包。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class GitHubRelease {
    /**
     * 公开仓库只放安装包和说明。
     */
    private static final String REPOSITORY = "cyXu119/jingzhang-releases";

    /**
     * 不携带用户名、令牌或本机版本号的固定查询地址。
     */
    static final String LATEST = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";

    /**
     * 下载地址从已知仓库和数字版本生成。
     */
    private static final String DOWNLOAD = "https://github.com/" + REPOSITORY + "/releases/download/";

    /**
     * 三段数字分别比较，避免把 0.10.0 排在 0.9.0 前面。
     */
    private static final Pattern VERSION = Pattern.compile(
        "(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})");

    /**
     * GitHub 在附件上传后给出的 SHA-256 摘要。
     */
    private static final Pattern DIGEST = Pattern.compile("sha256:[0-9a-f]{64}");

    /**
     * 只有 GitHub 完成上传后才允许下载。
     */
    private static final String UPLOADED = "uploaded";

    /**
     * 弹窗只展示短说明，给安装操作留出空间。
     */
    private static final int NOTE_LIMIT = 420;

    /**
     * 拒收超过 32 MiB 的附件。
     */
    private static final long MAX_BYTES = 32L * 1024 * 1024;

    /**
     * 供手机展示及比对安装包的版本名。
     */
    private final String version;

    /**
     * 安装包的字节数。
     */
    private final long size;

    /**
     * 安装包摘要的小写十六进制值。
     */
    private final String sha256;

    /**
     * 只按纯文本展示的更新说明。
     */
    private final String notes;

    /**
     * 所有字段都来自同一个已核对的附件。
     */
    private GitHubRelease(String version, long size, String sha256, String notes) {
        this.version = version;
        this.size = size;
        this.sha256 = sha256;
        this.notes = notes;
    }

    /**
     * 校验正式版和附件信息，忽略仓库自动生成的压缩包。
     *
     * @param json GitHub 最新正式版接口的响应
     * @return 已核对名称、来源、长度和摘要的发布信息
     * @throws JSONException 版本或安装包信息不完整
     */
    static GitHubRelease parse(String json) throws JSONException {
        JSONObject release = new JSONObject(json);
        String tag = release.getString("tag_name");
        if (!Boolean.FALSE.equals(release.opt("draft")) || !Boolean.FALSE.equals(release.opt("prerelease"))) {
            throw new JSONException("仅支持正式版");
        }
        if (!tag.startsWith("v") || !VERSION.matcher(tag.substring(1)).matches()) {
            throw new JSONException("版本号格式不符");
        }
        String version = tag.substring(1);
        JSONArray assets = release.getJSONArray("assets");
        JSONObject apk = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (fileName(version).equals(asset.optString("name"))) {
                if (apk != null) {
                    throw new JSONException("安装包不唯一");
                }
                apk = asset;
            }
        }
        if (apk == null || !UPLOADED.equals(apk.optString("state"))) {
            throw new JSONException("安装包尚未发布");
        }
        return verified(version, apk, release.isNull("body") ? "" : release.getString("body"));
    }

    /**
     * 仅允许当前版本的固定下载地址，不使用响应指定的任意链接。
     *
     * @throws JSONException 附件不符合发布约定
     */
    private static GitHubRelease verified(String version, JSONObject apk, String body) throws JSONException {
        if (!download(version).equals(apk.getString("browser_download_url"))) {
            throw new JSONException("安装包来源不符");
        }
        Object count = apk.get("size");
        if (!(count instanceof Integer || count instanceof Long)) {
            throw new JSONException("文件大小格式不符");
        }
        long size = apk.getLong("size");
        String digest = apk.getString("digest");
        boolean validSize = size > 0 && size <= MAX_BYTES;
        if (!validSize || !DIGEST.matcher(digest).matches()) {
            throw new JSONException("安装包校验信息不符");
        }
        String notes = body.trim();
        if (notes.length() > NOTE_LIMIT) {
            notes = notes.substring(0, NOTE_LIMIT) + "…";
        }
        return new GitHubRelease(version, size, digest.substring("sha256:".length()), notes);
    }

    /**
     * 只有两个版本号都有效且目标更高时才提供更新。
     */
    static boolean newer(String candidate, String installed) {
        if (candidate == null || installed == null) {
            return false;
        }
        Matcher next = VERSION.matcher(candidate);
        Matcher current = VERSION.matcher(installed);
        if (!next.matches() || !current.matches()) {
            return false;
        }
        for (int i = 1; i <= next.groupCount(); i++) {
            int left = Integer.parseInt(next.group(i));
            int right = Integer.parseInt(current.group(i));
            if (left != right) {
                return left > right;
            }
        }
        return false;
    }

    /**
     * 发布时保留构建产物的标准文件名。
     */
    private static String fileName(String version) {
        return "Jingzhang-" + version + ".apk";
    }

    /**
     * 下载时固定标签，避免检查和下载之间发版导致错取其他版本。
     */
    private static String download(String version) {
        return DOWNLOAD + "v" + version + "/" + fileName(version);
    }

    String url() {
        return download(version);
    }

    String version() {
        return version;
    }

    long size() {
        return size;
    }

    String sha256() {
        return sha256;
    }

    String notes() {
        return notes;
    }
}
