package ru.localai.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class GitHubReleaseChecker {
    private static final String RELEASE_API =
            "https://api.github.com/repos/alexey17001700-coder/klient-raschet-okna/releases/latest";
    private static final Pattern VERSION = Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)$");

    static Release check(String currentVersion) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(RELEASE_API).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "LocalAI-Android");
        try {
            int responseCode = connection.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_NOT_FOUND) return null;
            if (responseCode < 200 || responseCode >= 300) {
                throw new IOException("GitHub вернул HTTP " + responseCode + ".");
            }
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[8 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (response.size() + count > 1_048_576) {
                        throw new IOException("Ответ GitHub слишком большой.");
                    }
                    response.write(buffer, 0, count);
                }
            }
            JSONObject release = new JSONObject(response.toString("UTF-8"));
            String tag = release.optString("tag_name", "");
            if (!isNewer(tag, currentVersion)) return null;

            JSONArray assets = release.optJSONArray("assets");
            String apkUrl = null;
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null || !asset.optString("name", "")
                            .toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) continue;
                    String candidate = asset.optString("browser_download_url", "");
                    URL parsed = new URL(candidate);
                    if ("https".equals(parsed.getProtocol())
                            && "github.com".equals(parsed.getHost())
                            && parsed.getPath().startsWith(
                                    "/alexey17001700-coder/klient-raschet-okna/releases/download/")) {
                        apkUrl = candidate;
                        break;
                    }
                }
            }
            if (apkUrl == null) {
                throw new IOException("В релизе " + tag + " не найден APK-файл.");
            }
            String notes = release.optString("body", "").trim();
            if (notes.length() > 1200) notes = notes.substring(0, 1200) + "…";
            return new Release(tag, apkUrl, notes);
        } catch (JSONException error) {
            throw new IOException("Не удалось прочитать информацию о релизе.", error);
        } finally {
            connection.disconnect();
        }
    }

    private static boolean isNewer(String latest, String current) throws IOException {
        Matcher latestMatcher = VERSION.matcher(latest);
        Matcher currentMatcher = VERSION.matcher(current);
        if (!latestMatcher.matches() || !currentMatcher.matches()) {
            throw new IOException("Не удалось распознать номер версии приложения.");
        }
        for (int i = 1; i <= 3; i++) {
            int latestPart;
            int currentPart;
            try {
                latestPart = Integer.parseInt(latestMatcher.group(i));
                currentPart = Integer.parseInt(currentMatcher.group(i));
            } catch (NumberFormatException error) {
                throw new IOException("Номер версии приложения слишком велик.", error);
            }
            if (latestPart != currentPart) return latestPart > currentPart;
        }
        return false;
    }

    static final class Release {
        final String version;
        final String apkUrl;
        final String notes;

        Release(String version, String apkUrl, String notes) {
            this.version = version;
            this.apkUrl = apkUrl;
            this.notes = notes;
        }
    }

    private GitHubReleaseChecker() {}
}
