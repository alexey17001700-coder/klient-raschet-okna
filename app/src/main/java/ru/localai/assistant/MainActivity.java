package ru.localai.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.net.HttpURLConnection;

public final class MainActivity extends Activity {
    private static final int MODEL_PICK_REQUEST = 1001;
    private static final int INK = Color.rgb(27, 35, 44);
    private static final int MUTED = Color.rgb(109, 120, 132);
    private static final int CANVAS = Color.rgb(244, 247, 250);
    private static final int BLUE = Color.rgb(66, 104, 238);
    private static final String ACCESS_DOWNLOAD_MODEL = "access_download_model";
    private static final String ACCESS_IMPORT_MODEL = "access_import_model";
    private static final String ACCESS_EXTERNAL_LINKS = "access_external_links";
    private static final String ACCESS_SMS_DRAFTS = "access_sms_drafts";
    private static final String ACCESS_EMAIL_DRAFTS = "access_email_drafts";
    private static final String ACCESS_UPDATE_CHECKS = "access_update_checks";
    private static final String[] ACCESS_KEYS = {
            ACCESS_DOWNLOAD_MODEL,
            ACCESS_IMPORT_MODEL,
            ACCESS_EXTERNAL_LINKS,
            ACCESS_SMS_DRAFTS,
            ACCESS_EMAIL_DRAFTS,
            ACCESS_UPDATE_CHECKS
    };
    private LinearLayout content;
    private LinearLayout messages;
    private ScrollView scroll;
    private TextView modelStatus;
    private final List<ChatLine> chatHistory = new ArrayList<>();
    private final ExecutorService modelExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private LocalModelRunner modelRunner;
    private AtomicBoolean activeDownloadCancelled;
    private AtomicReference<HttpURLConnection> activeDownloadConnection =
            new AtomicReference<>();
    private boolean downloadInProgress;
    private boolean updateCheckInProgress;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        showChat();
        if (allows(ACCESS_UPDATE_CHECKS)) checkForUpdates(false);
    }

    private void showChat() {
        LinearLayout root = baseScreen();
        addHeader(root);

        modelStatus = text(modelFile().isFile()
                ? "Установлена: " + modelDisplayName()
                : "Скачайте и импортируйте модель .litertlm", 13, MUTED);
        modelStatus.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.addView(modelStatus);

        scroll = new ScrollView(this);
        messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(dp(16), dp(8), dp(16), dp(16));
        scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (chatHistory.isEmpty()) {
            chatHistory.add(new ChatLine(
                    "Чат работает локально после импорта совместимой модели .litertlm. Выберите модель в каталоге.",
                    false));
        }
        for (ChatLine line : chatHistory) displayMessage(line.text, line.user);

        LinearLayout toolRow = row();
        Button sms = button("Черновик SMS", Color.rgb(228, 233, 241));
        Button email = button("Черновик письма", Color.rgb(228, 233, 241));
        Button model = button("Модель", BLUE);
        sms.setTextColor(INK);
        email.setTextColor(INK);
        toolRow.addView(sms, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams emailParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        emailParams.leftMargin = dp(6);
        toolRow.addView(email, emailParams);
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(dp(82), dp(44));
        modelParams.leftMargin = dp(6);
        toolRow.addView(model, modelParams);
        sms.setOnClickListener(v -> requestMessageDraft(true));
        email.setOnClickListener(v -> requestMessageDraft(false));
        model.setOnClickListener(v -> showLibrary());
        root.addView(toolRow);

        LinearLayout composer = row();
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Напишите сообщение");
        input.setTextSize(15);
        input.setPadding(dp(14), 0, dp(14), 0);
        input.setBackground(background(Color.WHITE, 14, Color.rgb(226, 231, 238)));
        composer.addView(input, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button send = button("Отправить", BLUE);
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-2, dp(50));
        sendParams.leftMargin = dp(8);
        composer.addView(send, sendParams);
        send.setOnClickListener(v -> {
            String prompt = input.getText().toString().trim();
            if (prompt.isEmpty()) return;
            addMessage(prompt, true);
            input.setText("");
            ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(input.getWindowToken(), 0);
            if (!modelFile().isFile()) {
                addMessage("Сначала скачайте и импортируйте совместимый .litertlm файл во вкладке «Модели и инструменты».", false);
                return;
            }
            send.setEnabled(false);
            modelStatus.setText("Модель загружается или отвечает…");
            modelExecutor.execute(() -> {
                String result;
                boolean failed = false;
                try {
                    if (modelRunner == null) {
                        modelRunner = new LocalModelRunner(modelFile(), getCacheDir());
                    }
                    result = modelRunner.respond(prompt);
                } catch (Exception error) {
                    failed = true;
                    result = "Локальный запуск завершился ошибкой: " + error.getMessage();
                }
                String answer = result;
                boolean requestFailed = failed;
                mainHandler.post(() -> {
                    send.setEnabled(true);
                    modelStatus.setText(requestFailed ? "Ошибка запуска модели" : "Ответ создан на устройстве");
                    addMessage(answer, false);
                });
            });
        });
        root.addView(composer);
        root.addView(navigation("chat"));
        setContentView(root);
    }

    private void showLibrary() {
        LinearLayout root = baseScreen();
        addHeader(root);
        scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(20));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        addSectionTitle("Модели", "Скачайте Gemma прямо здесь или откройте страницу модели и импортируйте файл вручную.");
        for (ModelCatalog.Entry entry : ModelCatalog.MODELS) addCatalogCard(entry, true);
        addSectionTitle("Инструменты", "Открытые проекты и ссылки для самостоятельной установки.");
        for (ModelCatalog.Entry entry : ModelCatalog.TOOLS) addCatalogCard(entry, false);

        root.addView(navigation("library"));
        setContentView(root);
    }

    private void showSettings() {
        LinearLayout root = baseScreen();
        addHeader(root);
        ScrollView settingsScroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setPadding(dp(16), dp(12), dp(16), dp(24));
        body.setOrientation(LinearLayout.VERTICAL);
        settingsScroll.addView(body);

        addSectionTitle(body, "Безопасность", "Приложение не запрашивает доступ к SMS, почте, контактам, играм или GitHub.");
        addInfoCard(body, "Подтверждение действий",
                "SMS и письма открываются только как черновики во внешнем приложении. Перед открытием вы увидите адресата и точный текст; отправить сообщение можно только вручную.");
        addSectionTitle(body, "Инструкция помощника", "Базовые правила, которые будут переданы выбранной локальной модели.");
        addInfoCard(body, AssistantPolicy.SYSTEM_PROMPT, "Промпт");
        addSectionTitle(body, "Разрешения возможностей",
                "Отметьте, какие функции приложения разрешены. Настройки не отменяют системные подтверждения Android.");
        CheckBox allAccess = new CheckBox(this);
        allAccess.setText("Разрешить все возможности приложения");
        allAccess.setTextColor(INK);
        allAccess.setTextSize(15);
        allAccess.setChecked(allPermissionsAllowed());
        body.addView(allAccess);
        TextView allAccessNote = text(
                "Это включает перечисленные ниже функции, но не отключает подтверждение отправки сообщений, системные разрешения или защиту Android.",
                12, MUTED);
        allAccessNote.setPadding(dp(4), 0, dp(4), dp(10));
        body.addView(allAccessNote);
        addAccessToggle(body, "Скачивать модели из каталога", ACCESS_DOWNLOAD_MODEL, allAccess);
        addAccessToggle(body, "Импортировать файлы моделей", ACCESS_IMPORT_MODEL, allAccess);
        addAccessToggle(body, "Открывать внешние ссылки", ACCESS_EXTERNAL_LINKS, allAccess);
        addAccessToggle(body, "Создавать черновики SMS", ACCESS_SMS_DRAFTS, allAccess);
        addAccessToggle(body, "Создавать черновики электронной почты", ACCESS_EMAIL_DRAFTS, allAccess);
        addAccessToggle(body, "Проверять обновления при запуске", ACCESS_UPDATE_CHECKS, allAccess);
        bindFullAccessToggle(allAccess);
        Button checkUpdates = button("Проверить обновления", BLUE);
        LinearLayout.LayoutParams updateParams = new LinearLayout.LayoutParams(-1, dp(48));
        updateParams.topMargin = dp(8);
        updateParams.bottomMargin = dp(10);
        body.addView(checkUpdates, updateParams);
        checkUpdates.setOnClickListener(v -> checkForUpdates(true));
        addSectionTitle(body, "Статус", "Чат работает локально. Интернет используется только для загрузки модели и проверки GitHub Releases. SMS и почта доступны только как подтверждаемые черновики; играми и GitHub приложение не управляет.");

        root.addView(settingsScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(navigation("settings"));
        setContentView(root);
    }

    private LinearLayout baseScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CANVAS);
        root.setPadding(dp(16), dp(12), dp(16), dp(12));
        return root;
    }

    private void addHeader(LinearLayout root) {
        LinearLayout header = row();
        TextView mark = text("✦", 22, Color.WHITE);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(background(BLUE, 13, BLUE));
        header.addView(mark, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView title = text("Локальный ИИ", 21, INK);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.leftMargin = dp(10);
        titleParams.gravity = Gravity.CENTER_VERTICAL;
        header.addView(title, titleParams);
        root.addView(header);
    }

    private LinearLayout navigation(String selected) {
        LinearLayout nav = row();
        nav.setPadding(0, dp(10), 0, 0);
        String[] names = {"Чат", "Модели и инструменты", "Настройки"};
        String[] ids = {"chat", "library", "settings"};
        for (int i = 0; i < names.length; i++) {
            final String id = ids[i];
            Button item = button(names[i], selected.equals(id) ? BLUE : Color.rgb(228, 233, 241));
            item.setTextColor(selected.equals(id) ? Color.WHITE : INK);
            item.setTextSize(11);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
            if (i > 0) params.leftMargin = dp(6);
            nav.addView(item, params);
            item.setOnClickListener(v -> {
                if ("chat".equals(id)) showChat();
                else if ("library".equals(id)) showLibrary();
                else showSettings();
            });
        }
        return nav;
    }

    private void addCatalogCard(ModelCatalog.Entry entry, boolean model) {
        LinearLayout card = card();
        TextView name = text(entry.name, 16, INK);
        name.setTypeface(null, Typeface.BOLD);
        card.addView(name);
        TextView desc = text(entry.description, 13, MUTED);
        desc.setPadding(0, dp(6), 0, dp(5));
        card.addView(desc);
        if (model) {
            TextView state = text(modelFile().isFile()
                    ? modelDisplayName() + " · " + modelFile().length() / (1024 * 1024) + " МБ"
                    : "Не установлена · требуется файл .litertlm", 12, MUTED);
            card.addView(state);
            addCardButton(card, "Скачать модель на устройство", BLUE, v -> downloadModel());
            addCardButton(card, "Импортировать скачанную модель", BLUE, v -> chooseModelFile());
            addCardButton(card, "Скачать / открыть страницу модели", Color.rgb(228, 233, 241),
                    v -> openLink(entry.url)).setTextColor(INK);
            addCardButton(card, "Runtime на GitHub", Color.rgb(228, 233, 241),
                    v -> openLink(entry.secondaryUrl)).setTextColor(INK);
        } else {
            addCardButton(card, "Открыть GitHub", BLUE, v -> openLink(entry.url));
            TextView note = text(entry.secondaryUrl, 12, MUTED);
            note.setPadding(0, dp(7), 0, 0);
            card.addView(note);
        }
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = dp(10);
        content.addView(card, cardParams);
    }

    private Button addCardButton(LinearLayout card, String label, int color,
                                 View.OnClickListener listener) {
        Button action = button(label, color);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(46));
        params.topMargin = dp(9);
        card.addView(action, params);
        action.setOnClickListener(listener);
        return action;
    }

    private void openLink(String url) {
        if (!allows(ACCESS_EXTERNAL_LINKS)) {
            Toast.makeText(this, "Разрешите открытие внешних ссылок в настройках.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException exception) {
            Toast.makeText(this, "Не найдено приложение для открытия ссылки", Toast.LENGTH_LONG).show();
        }
    }

    private File modelFile() {
        return new File(new File(getFilesDir(), "models"), "selected-model.litertlm");
    }

    private void chooseModelFile() {
        if (!allows(ACCESS_IMPORT_MODEL)) {
            Toast.makeText(this, "Разрешите импорт моделей в настройках.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, MODEL_PICK_REQUEST);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == MODEL_PICK_REQUEST && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            copyModelFrom(data.getData());
        }
    }

    private void copyModelFrom(Uri source) {
        modelExecutor.execute(() -> {
            File temporary = temporaryModelFile();
            try {
                String name = displayName(source);
                if (!name.toLowerCase(Locale.ROOT).endsWith(".litertlm")) {
                    throw new IOException("Нужен файл с расширением .litertlm.");
                }
                ensureModelDirectory();
                long copied = 0;
                try (InputStream input = getContentResolver().openInputStream(source);
                     FileOutputStream output = new FileOutputStream(temporary)) {
                    if (input == null) throw new IOException("Не удалось открыть выбранный файл.");
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (new StatFs(temporary.getParent()).getAvailableBytes() < count) {
                            throw new IOException("Недостаточно свободного места для модели.");
                        }
                        output.write(buffer, 0, count);
                        copied += count;
                    }
                }
                if (copied == 0) throw new IOException("Выбран пустой файл.");
                installModel(temporary, name.substring(0, name.length() - ".litertlm".length()));
                mainHandler.post(() -> {
                    showLibrary();
                    Toast.makeText(this, "Модель импортирована. Первый запуск может занять время.",
                            Toast.LENGTH_LONG).show();
                });
            } catch (Exception error) {
                temporary.delete();
                mainHandler.post(() -> Toast.makeText(this,
                        "Импорт не выполнен: " + error.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void downloadModel() {
        if (!allows(ACCESS_DOWNLOAD_MODEL)) {
            Toast.makeText(this, "Разрешите скачивание моделей в настройках.", Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Перед загрузкой")
                .setMessage("Проверьте лицензию модели, размер файла и возможности телефона на странице модели. Скачивание начнётся только после вашего подтверждения.")
                .setNegativeButton("Отмена", null)
                .setNeutralButton("Открыть страницу", (dialog, which) ->
                        openLink("https://huggingface.co/litert-community/Gemma3-1B-IT"))
                .setPositiveButton("Я проверил — скачать", (dialog, which) ->
                        beginModelDownload())
                .show();
    }

    private void beginModelDownload() {
        if (downloadInProgress) return;
        downloadInProgress = true;
        AtomicBoolean cancelled = new AtomicBoolean(false);
        activeDownloadCancelled = cancelled;

        LinearLayout progressLayout = new LinearLayout(this);
        progressLayout.setOrientation(LinearLayout.VERTICAL);
        progressLayout.setPadding(dp(20), dp(12), dp(20), dp(4));
        TextView progressText = text("Подключение к репозиторию модели…", 13, MUTED);
        ProgressBar progressBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressLayout.addView(progressText);
        progressLayout.addView(progressBar);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Скачивание Gemma 3 · 1B")
                .setView(progressLayout)
                .setNegativeButton("Отменить", (d, which) -> cancelModelDownload(cancelled))
                .create();
        dialog.setCancelable(false);
        dialog.show();

        File temporary = temporaryModelFile();
        modelExecutor.execute(() -> {
            String failure = null;
            try {
                ensureModelDirectory();
                ModelDownloader.download(temporary, cancelled, activeDownloadConnection,
                        (downloaded, total) -> mainHandler.post(() -> {
                            if (!dialog.isShowing()) return;
                            if (total > 0) {
                                int progress = (int) Math.min(1000, downloaded * 1000 / total);
                                progressBar.setProgress(progress);
                                progressText.setText(String.format(Locale.getDefault(),
                                        "%.1f / %.1f МБ", downloaded / 1_000_000.0,
                                        total / 1_000_000.0));
                            } else {
                                progressText.setText(String.format(Locale.getDefault(),
                                        "Скачано %.1f МБ", downloaded / 1_000_000.0));
                            }
                        }));
                if (cancelled.get()) throw new IOException("Загрузка отменена.");
                installModel(temporary, "Gemma 3 · 1B");
            } catch (Exception error) {
                temporary.delete();
                failure = error.getMessage() == null ? error.getClass().getSimpleName()
                        : error.getMessage();
            }
            String result = failure;
            mainHandler.post(() -> {
                downloadInProgress = false;
                activeDownloadCancelled = null;
                if (dialog.isShowing()) dialog.dismiss();
                if (result == null) {
                    showLibrary();
                    Toast.makeText(this, "Модель скачана и установлена.", Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, "Загрузка не выполнена: " + result,
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void cancelModelDownload(AtomicBoolean cancelled) {
        cancelled.set(true);
        HttpURLConnection connection = activeDownloadConnection.getAndSet(null);
        if (connection != null) connection.disconnect();
    }

    private File temporaryModelFile() {
        return new File(new File(getFilesDir(), "models"), "selected-model.tmp");
    }

    private String modelDisplayName() {
        return getPreferences(MODE_PRIVATE).getString("model_name", "Локальная модель");
    }

    private void ensureModelDirectory() throws IOException {
        File directory = modelFile().getParentFile();
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("Не удалось создать каталог модели.");
        }
    }

    private void installModel(File temporary, String modelName) throws IOException {
        closeModelRunner();
        File destination = modelFile();
        File backup = new File(destination.getParentFile(), "selected-model.bak");
        if (backup.exists() && !backup.delete()) {
            throw new IOException("Не удалось подготовить замену модели.");
        }
        boolean hadPreviousModel = destination.exists();
        if (hadPreviousModel && !destination.renameTo(backup)) {
            throw new IOException("Не удалось сохранить предыдущую модель.");
        }
        if (!temporary.renameTo(destination)) {
            if (hadPreviousModel && !backup.renameTo(destination)) {
                throw new IOException("Новая модель не сохранена; предыдущая сохранена в резервной копии.");
            }
            throw new IOException("Не удалось сохранить модель во внутреннее хранилище.");
        }
        if (backup.exists()) backup.delete();
        getPreferences(MODE_PRIVATE).edit().putString("model_name", modelName).apply();
    }

    private String displayName(Uri uri) throws IOException {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) return cursor.getString(column);
            }
        }
        throw new IOException("Не удалось определить имя файла.");
    }

    private void closeModelRunner() {
        if (modelRunner != null) {
            modelRunner.close();
            modelRunner = null;
        }
    }

    private void requestMessageDraft(boolean sms) {
        String permission = sms ? ACCESS_SMS_DRAFTS : ACCESS_EMAIL_DRAFTS;
        if (!allows(permission)) {
            Toast.makeText(this, sms
                    ? "Разрешите создание SMS-черновиков в настройках."
                    : "Разрешите создание черновиков электронной почты в настройках.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), 0);
        EditText recipient = new EditText(this);
        recipient.setSingleLine(true);
        recipient.setHint(sms ? "Номер телефона" : "Адрес электронной почты");
        EditText body = new EditText(this);
        body.setHint("Текст сообщения");
        body.setMinLines(3);
        body.setGravity(Gravity.TOP);
        form.addView(recipient);
        form.addView(body);
        new AlertDialog.Builder(this)
                .setTitle(sms ? "Черновик SMS" : "Черновик письма")
                .setView(form)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Продолжить", (dialog, which) -> {
                    String address = recipient.getText().toString().trim();
                    String message = body.getText().toString().trim();
                    if (address.isEmpty() || message.isEmpty()
                            || (!sms && !android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches())) {
                        Toast.makeText(this, "Проверьте адресата и текст.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    String confirmation = "Открыть черновик для:\n" + address
                            + "\n\nТекст:\n" + message
                            + "\n\nПриложение само ничего не отправит.";
                    new AlertDialog.Builder(this)
                            .setTitle("Проверьте действие")
                            .setMessage(confirmation)
                            .setNegativeButton("Не открывать", null)
                            .setPositiveButton("Открыть черновик", (confirmDialog, confirmWhich) ->
                                    openMessageDraft(sms, address, message))
                            .show();
                })
                .show();
    }

    private void openMessageDraft(boolean sms, String address, String message) {
        Uri destination = Uri.fromParts(sms ? "smsto" : "mailto", address, null);
        Intent intent = new Intent(Intent.ACTION_SENDTO, destination);
        intent.putExtra(Intent.EXTRA_TEXT, message);
        if (!sms) intent.putExtra(Intent.EXTRA_SUBJECT, "Сообщение из Локального ИИ");
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(this, "На устройстве нет приложения для этого черновика.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean allows(String permission) {
        return getPreferences(MODE_PRIVATE).getBoolean(
                permission, ACCESS_UPDATE_CHECKS.equals(permission));
    }

    private boolean allPermissionsAllowed() {
        for (String permission : ACCESS_KEYS) {
            if (!allows(permission)) return false;
        }
        return true;
    }

    private void addAccessToggle(LinearLayout parent, String label, String permission,
                                 CheckBox allAccess) {
        CheckBox toggle = new CheckBox(this);
        toggle.setText(label);
        toggle.setTextColor(INK);
        toggle.setTextSize(14);
        toggle.setChecked(allows(permission));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean(permission, checked).apply();
            allAccess.setOnCheckedChangeListener(null);
            allAccess.setChecked(allPermissionsAllowed());
            bindFullAccessToggle(allAccess);
        });
        parent.addView(toggle);
    }

    private void bindFullAccessToggle(CheckBox allAccess) {
        allAccess.setOnCheckedChangeListener((button, checked) -> {
            android.content.SharedPreferences.Editor editor =
                    getPreferences(MODE_PRIVATE).edit();
            for (String permission : ACCESS_KEYS) editor.putBoolean(permission, checked);
            editor.apply();
            showSettings();
        });
    }

    private void checkForUpdates(boolean manual) {
        if (!allows(ACCESS_UPDATE_CHECKS)) {
            if (manual) Toast.makeText(this, "Разрешите проверку обновлений в настройках.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (updateCheckInProgress) return;
        updateCheckInProgress = true;
        modelExecutor.execute(() -> {
            GitHubReleaseChecker.Release release = null;
            String failure = null;
            try {
                release = GitHubReleaseChecker.check(BuildConfig.VERSION_NAME);
            } catch (IOException error) {
                failure = error.getMessage();
            }
            GitHubReleaseChecker.Release latest = release;
            String errorMessage = failure;
            mainHandler.post(() -> {
                updateCheckInProgress = false;
                if (isFinishing() || isDestroyed()) return;
                if (errorMessage != null) {
                    Toast.makeText(this, "Проверка обновлений не удалась: " + errorMessage,
                            Toast.LENGTH_LONG).show();
                } else if (latest == null) {
                    if (manual) Toast.makeText(this,
                            "Обновлений нет или релизы ещё не опубликованы.",
                            Toast.LENGTH_SHORT).show();
                } else {
                    showUpdateDialog(latest);
                }
            });
        });
    }

    private void showUpdateDialog(GitHubReleaseChecker.Release release) {
        String message = "Доступна версия " + release.version + ".";
        if (!release.notes.isEmpty()) message += "\n\n" + release.notes;
        message += "\n\nAPK откроется в браузере. Загрузку и установку подтвердите в Android.";
        new AlertDialog.Builder(this)
                .setTitle("Доступно обновление")
                .setMessage(message)
                .setNegativeButton("Пропустить", null)
                .setPositiveButton("Обновить", (dialog, which) -> openUpdateAsset(release))
                .show();
    }

    private void openUpdateAsset(GitHubReleaseChecker.Release release) {
        if (!allows(ACCESS_EXTERNAL_LINKS)) {
            Toast.makeText(this, "Разрешите открытие внешних ссылок в настройках.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.apkUrl)));
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(this, "Не найдено приложение для загрузки APK.",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        if (activeDownloadCancelled != null) cancelModelDownload(activeDownloadCancelled);
        modelExecutor.execute(this::closeModelRunner);
        modelExecutor.shutdown();
        super.onDestroy();
    }

    private void addMessage(String value, boolean user) {
        ChatLine line = new ChatLine(value, user);
        chatHistory.add(line);
        displayMessage(line.text, line.user);
    }

    private void displayMessage(String value, boolean user) {
        if (messages == null) return;
        TextView bubble = text(value, 15, user ? Color.WHITE : INK);
        bubble.setPadding(dp(14), dp(11), dp(14), dp(11));
        bubble.setBackground(background(user ? BLUE : Color.WHITE, 16,
                user ? BLUE : Color.rgb(226, 231, 238)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(0, 0, 0, dp(10));
        params.gravity = user ? Gravity.END : Gravity.START;
        bubble.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 3 / 4);
        messages.addView(bubble, params);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void addSectionTitle(String title, String subtitle) {
        addSectionTitle(content, title, subtitle);
    }

    private void addSectionTitle(LinearLayout parent, String title, String subtitle) {
        TextView heading = text(title, 20, INK);
        heading.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = dp(12);
        parent.addView(heading, headingParams);
        TextView sub = text(subtitle, 13, MUTED);
        sub.setPadding(0, dp(4), 0, dp(12));
        parent.addView(sub);
    }

    private void addInfoCard(LinearLayout parent, String value, String label) {
        LinearLayout box = card();
        if ("Промпт".equals(label)) {
            TextView title = text(label, 14, INK);
            title.setTypeface(null, Typeface.BOLD);
            box.addView(title);
        }
        TextView description = text(value, 13, MUTED);
        box.addView(description);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        parent.addView(box, params);
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(14), dp(14), dp(14));
        box.setBackground(background(Color.WHITE, 16, Color.rgb(230, 235, 241)));
        return box;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private Button button(String label, int color) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(12);
        button.setAllCaps(false);
        button.setBackground(background(color, 12, color));
        return button;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private GradientDrawable background(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (stroke != color) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class ChatLine {
        final String text;
        final boolean user;

        ChatLine(String text, boolean user) {
            this.text = text;
            this.user = user;
        }
    }
}
