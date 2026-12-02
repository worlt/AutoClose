/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 AutoClose contributors
 * See the repository LICENSE file for the complete license text.
 */

package com.autoclose.timer.update;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Reads stable GitHub Releases and downloads the APK asset without blocking the UI thread. */
public final class GitHubReleaseClient {
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final long MAX_RELEASE_JSON_BYTES = 1_000_000L;
    private static final long MAX_APK_BYTES = 300L * 1024L * 1024L;
    private static final Pattern REPOSITORY_PART = Pattern.compile("[A-Za-z0-9_.-]{1,100}");

    private GitHubReleaseClient() { }

    public static final class Release {
        public final String tagName;
        public final String title;
        public final String notes;
        public final String apkUrl;
        public final String apkName;
        public final long apkSize;
        public final String sha256;

        private Release(String tagName, String title, String notes, String apkUrl,
                        String apkName, long apkSize, String sha256) {
            this.tagName = tagName;
            this.title = title;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.apkName = apkName;
            this.apkSize = apkSize;
            this.sha256 = sha256;
        }
    }

    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    public static Release fetchLatestStableRelease(String owner, String repository) throws IOException {
        if (!isValidRepositoryPart(owner) || !isValidRepositoryPart(repository)) {
            throw new IOException("尚未配置有效的 GitHub 仓库地址。");
        }
        String endpoint = "https://api.github.com/repos/" + owner + "/" + repository + "/releases/latest";
        HttpURLConnection connection = openHttpsConnection(endpoint, "application/vnd.github+json");
        try {
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                throw new IOException("GitHub 仓库不存在，或仓库尚未发布正式版 Release。");
            }
            if (status == HttpURLConnection.HTTP_FORBIDDEN || status == 429) {
                throw new IOException("GitHub 暂时限制了请求，请稍后再试。");
            }
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub 返回异常状态：HTTP " + status);
            }
            String json = readLimited(connection.getInputStream(), MAX_RELEASE_JSON_BYTES);
            return parseRelease(json);
        } catch (JSONException e) {
            throw new IOException("GitHub Release 数据格式无法识别。", e);
        } finally {
            connection.disconnect();
        }
    }

    private static Release parseRelease(String json) throws JSONException, IOException {
        JSONObject release = new JSONObject(json);
        if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) {
            throw new IOException("最新发布项不是正式版 Release。");
        }
        String tag = release.optString("tag_name", "").trim();
        if (tag.isEmpty()) throw new IOException("GitHub Release 缺少版本标签。");
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) throw new IOException("这个 GitHub Release 没有 APK 文件。");

        JSONObject selected = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject candidate = assets.optJSONObject(i);
            if (candidate == null) continue;
            String name = candidate.optString("name", "");
            String url = candidate.optString("browser_download_url", "");
            if (name.toLowerCase(Locale.ROOT).endsWith(".apk") && isHttpsUrl(url)) {
                selected = candidate;
                break;
            }
        }
        if (selected == null) throw new IOException("Release 中没有可下载的 APK 安装包。");
        String name = selected.optString("name", "update.apk");
        long size = selected.optLong("size", -1L);
        if (size <= 0 || size > MAX_APK_BYTES) throw new IOException("APK 文件大小无效或超过安全限制。");
        String url = selected.optString("browser_download_url", "");
        String digest = selected.optString("digest", "");
        if (digest.startsWith("sha256:")) digest = digest.substring("sha256:".length());
        if (!digest.isEmpty() && !digest.matches("(?i)[0-9a-f]{64}")) digest = "";
        return new Release(tag, release.optString("name", tag), release.optString("body", ""),
                url, name, size, digest.toLowerCase(Locale.ROOT));
    }

    public static boolean isNewerVersion(String candidate, String current) {
        long[] candidateParts = parseNumericVersion(candidate);
        long[] currentParts = parseNumericVersion(current);
        if (candidateParts == null || currentParts == null) return false;
        int length = Math.max(candidateParts.length, currentParts.length);
        for (int i = 0; i < length; i++) {
            long candidatePart = i < candidateParts.length ? candidateParts[i] : 0;
            long currentPart = i < currentParts.length ? currentParts[i] : 0;
            if (candidatePart != currentPart) return candidatePart > currentPart;
        }
        return false;
    }

    private static long[] parseNumericVersion(String input) {
        if (input == null) return null;
        String value = input.trim().replaceFirst("^[vV]", "");
        if (value.isEmpty()) return null;
        String[] parts = value.split("\\.", -1);
        if (parts.length > 6) return null;
        long[] numbers = new long[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                if (!parts[i].matches("\\d{1,9}")) return null;
                numbers[i] = Long.parseLong(parts[i]);
            }
            return numbers;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static File downloadApk(Release release, File destination, ProgressListener progress)
            throws IOException {
        if (release == null || destination == null) throw new IOException("更新下载参数无效。");
        if (!isHttpsUrl(release.apkUrl)) throw new IOException("APK 下载地址不是安全的 HTTPS 地址。");
        File parent = destination.getParentFile();
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw new IOException("无法创建更新文件目录。");
        }
        File temporary = new File(parent, destination.getName() + ".part");
        if (temporary.exists() && !temporary.delete()) throw new IOException("无法清理上次未完成的更新文件。");

        HttpURLConnection connection = openHttpsConnection(release.apkUrl, "application/octet-stream");
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("APK 下载失败：HTTP " + status);
            String finalHost = connection.getURL().getHost().toLowerCase(Locale.ROOT);
            if (!finalHost.equals("github.com") && !finalHost.equals("release-assets.githubusercontent.com")) {
                throw new IOException("APK 下载被重定向到非 GitHub 文件服务器。");
            }
            long total = connection.getContentLengthLong();
            if (total > MAX_APK_BYTES || (total > 0 && total != release.apkSize)) {
                throw new IOException("下载文件大小与 GitHub Release 信息不一致。");
            }
            long downloaded = 0;
            long lastProgress = 0;
            MessageDigest digest = sha256Digest();
            byte[] buffer = new byte[32 * 1024];
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(temporary)) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    downloaded += count;
                    if (downloaded > MAX_APK_BYTES || downloaded > release.apkSize) {
                        throw new IOException("下载文件超过 GitHub 声明的大小。");
                    }
                    output.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    long now = System.currentTimeMillis();
                    if (progress != null && (now - lastProgress >= 250L || downloaded == release.apkSize)) {
                        progress.onProgress(downloaded, release.apkSize);
                        lastProgress = now;
                    }
                }
                output.getFD().sync();
            }
            if (downloaded != release.apkSize) throw new IOException("APK 下载不完整，请检查网络后重试。");
            if (!release.sha256.isEmpty() && !release.sha256.equals(toHex(digest.digest()))) {
                throw new IOException("APK 的 SHA-256 校验失败，已拒绝安装。");
            }
            if (destination.exists() && !destination.delete()) throw new IOException("无法替换旧更新文件。");
            if (!temporary.renameTo(destination)) throw new IOException("无法保存下载完成的 APK。");
            return destination;
        } catch (IOException | RuntimeException e) {
            if (temporary.exists()) temporary.delete();
            throw e;
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection openHttpsConnection(String address, String accept) throws IOException {
        URL url = new URL(address);
        if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("仅允许 HTTPS 请求。");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("User-Agent", "AutoClose-Android-Updater");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        return connection;
    }

    private static String readLimited(InputStream input, long maxBytes) throws IOException {
        StringBuilder value = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int count;
            long chars = 0;
            while ((count = reader.read(buffer)) != -1) {
                chars += count;
                if (chars > maxBytes) throw new IOException("GitHub 返回的数据过大，已停止读取。");
                value.append(buffer, 0, count);
            }
        }
        return value.toString();
    }

    private static boolean isValidRepositoryPart(String value) {
        return value != null && REPOSITORY_PART.matcher(value).matches()
                && !value.equals(".") && !value.equals("..");
    }

    private static boolean isHttpsUrl(String value) {
        try {
            return value != null && "https".equalsIgnoreCase(new URL(value).getProtocol());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static MessageDigest sha256Digest() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("系统不支持 SHA-256 校验。", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return result.toString();
    }
}
