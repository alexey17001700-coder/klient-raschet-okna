package ru.localai.assistant;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

final class ModelDownloader {
    private static final String MODEL_ID = "litert-community/Gemma3-1B-IT";
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final long PROGRESS_INTERVAL_BYTES = 2 * 1024 * 1024;

    interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    static String download(File destination, AtomicBoolean cancelled,
                           AtomicReference<HttpURLConnection> activeConnection,
                           ProgressListener progressListener) throws IOException {
        String fileName = findModelFile(cancelled, activeConnection);
        String encodedName = Uri.encode(fileName, "/");
        URL url = new URL("https://huggingface.co/" + MODEL_ID
                + "/resolve/main/" + encodedName + "?download=true");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(30_000);
        connection.setReadTimeout(60_000);
        connection.setInstanceFollowRedirects(true);
        activeConnection.set(connection);
        try {
            if (cancelled.get()) throw new IOException("Загрузка отменена.");
            int responseCode = connection.getResponseCode();
            if (responseCode < 200 || responseCode >= 300) {
                throw new IOException("Сервер модели вернул HTTP " + responseCode + ".");
            }
            long totalBytes = connection.getContentLengthLong();
            long downloadedBytes = 0;
            long lastProgressBytes = 0;
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (cancelled.get()) throw new IOException("Загрузка отменена.");
                    if (destination.getParentFile().getUsableSpace() < count) {
                        throw new IOException("Недостаточно свободного места для модели.");
                    }
                    output.write(buffer, 0, count);
                    downloadedBytes += count;
                    if (downloadedBytes - lastProgressBytes >= PROGRESS_INTERVAL_BYTES) {
                        progressListener.onProgress(downloadedBytes, totalBytes);
                        lastProgressBytes = downloadedBytes;
                    }
                }
            }
            if (cancelled.get()) throw new IOException("Загрузка отменена.");
            if (downloadedBytes == 0) throw new IOException("Сервер вернул пустой файл модели.");
            progressListener.onProgress(downloadedBytes, totalBytes);
            return fileName;
        } finally {
            activeConnection.compareAndSet(connection, null);
            connection.disconnect();
        }
    }

    private static String findModelFile(AtomicBoolean cancelled,
                                        AtomicReference<HttpURLConnection> activeConnection)
            throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                "https://huggingface.co/api/models/" + MODEL_ID + "?blobs=true"
        ).openConnection();
        connection.setConnectTimeout(20_000);
        connection.setReadTimeout(30_000);
        connection.setRequestProperty("Accept", "application/json");
        activeConnection.set(connection);
        try {
            if (cancelled.get()) throw new IOException("Загрузка отменена.");
            int responseCode = connection.getResponseCode();
            if (responseCode < 200 || responseCode >= 300) {
                throw new IOException("Не удалось получить список файлов модели (HTTP "
                        + responseCode + ").");
            }
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[8 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (cancelled.get()) throw new IOException("Загрузка отменена.");
                    body.write(buffer, 0, count);
                }
            }
            JSONObject model = new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
            JSONArray siblings = model.optJSONArray("siblings");
            if (siblings == null) throw new IOException("Сервер не вернул список файлов модели.");
            List<String> candidates = new ArrayList<>();
            for (int i = 0; i < siblings.length(); i++) {
                JSONObject sibling = siblings.optJSONObject(i);
                if (sibling == null) continue;
                String name = sibling.optString("rfilename", "");
                if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".litertlm")) {
                    candidates.add(name);
                }
            }
            if (candidates.isEmpty()) {
                throw new IOException("В репозитории нет .litertlm файла, совместимого с этим runtime.");
            }
            if (candidates.size() > 1) {
                List<String> quantized = new ArrayList<>();
                for (String candidate : candidates) {
                    String normalized = candidate.toLowerCase(java.util.Locale.ROOT);
                    if (normalized.contains("int4") || normalized.contains("q4")) {
                        quantized.add(candidate);
                    }
                }
                if (quantized.size() == 1) return quantized.get(0);
                throw new IOException("В репозитории несколько вариантов модели; выберите файл вручную.");
            }
            Collections.sort(candidates);
            return candidates.get(0);
        } catch (JSONException error) {
            throw new IOException("Не удалось прочитать список файлов модели.", error);
        } finally {
            activeConnection.compareAndSet(connection, null);
            connection.disconnect();
        }
    }

    private ModelDownloader() {}
}
