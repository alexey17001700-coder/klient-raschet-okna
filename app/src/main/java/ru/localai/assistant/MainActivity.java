package ru.localai.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.speech.RecognizerIntent;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.accessibility.AccessibilityManager;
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
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.net.HttpURLConnection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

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
    private static final String PREF_CONFIRM_ACTIONS = "confirm_agent_actions";
    private static final String PREF_SPEAK_REPLIES = "speak_replies";
    private static final String PREF_CHAT_HISTORY = "agent_chat_history";
    private static final String PREF_THINKING = "agent_thinking";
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
    private volatile LocalModelRunner modelRunner;
    private SpeechRecognizer speechRecognizer;
    private TextToSpeech textToSpeech;
    private EditText chatInput;
    private TextView tokenCounter;
    private Button nextStepButton;
    private Button pauseButton;
    private boolean agentActive;
    private boolean agentPaused;
    private boolean modelBusy;
    private int chatSessionGeneration;
    private String pendingAccessibilityRequest;
    private boolean resultReceiverRegistered;
    private boolean agentHasUiSnapshot;
    private String agentSnapshotPackage = "";
    private long agentSnapshotTime;
    private BroadcastReceiver agentResultReceiver;
    private AtomicBoolean activeDownloadCancelled;
    private AtomicReference<HttpURLConnection> activeDownloadConnection =
            new AtomicReference<>();
    private boolean downloadInProgress;
    private boolean updateCheckInProgress;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        loadChatHistory();
        registerAgentResultReceiver();
        textToSpeech = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech.setLanguage(Locale.forLanguageTag("ru-RU"));
            }
        });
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
        CheckBox thinking = new CheckBox(this);
        thinking.setText("Thinking (если поддерживается моделью)");
        thinking.setTextColor(INK);
        thinking.setTextSize(13);
        thinking.setChecked(getPreferences(MODE_PRIVATE).getBoolean(PREF_THINKING, false));
        thinking.setOnCheckedChangeListener((button, checked) ->
                getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_THINKING, checked).apply());
        root.addView(thinking);

        scroll = new ScrollView(this);
        messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(dp(16), dp(8), dp(16), dp(16));
        scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        for (ChatLine line : chatHistory) displayMessage(line.text, line.user);

        LinearLayout sessionRow = row();
        Button newChat = button("Новый чат", Color.rgb(228, 233, 241));
        newChat.setTextColor(INK);
        Button startAgent = button("Запустить агента", BLUE);
        sessionRow.addView(newChat, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        startParams.leftMargin = dp(6);
        sessionRow.addView(startAgent, startParams);
        root.addView(sessionRow);
        newChat.setOnClickListener(v -> startNewChat());
        startAgent.setOnClickListener(v -> startAgentSession());

        LinearLayout composer = row();
        chatInput = new EditText(this);
        chatInput.setSingleLine(false);
        chatInput.setMinLines(1);
        chatInput.setMaxLines(4);
        chatInput.setHint("Напишите сообщение");
        chatInput.setTextSize(15);
        chatInput.setPadding(dp(14), dp(8), dp(14), dp(8));
        chatInput.setBackground(background(Color.WHITE, 14, Color.rgb(226, 231, 238)));
        composer.addView(chatInput, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button voice = button("🎙", Color.rgb(228, 233, 241));
        voice.setTextColor(INK);
        LinearLayout.LayoutParams voiceParams = new LinearLayout.LayoutParams(dp(48), dp(50));
        voiceParams.leftMargin = dp(6);
        composer.addView(voice, voiceParams);
        Button send = button("Отправить", BLUE);
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-2, dp(50));
        sendParams.leftMargin = dp(8);
        composer.addView(send, sendParams);
        voice.setOnClickListener(v -> beginVoiceInput());
        send.setOnClickListener(v -> submitChatMessage());
        root.addView(composer);
        LinearLayout agentControls = row();
        nextStepButton = button("Следующий шаг", Color.rgb(228, 233, 241));
        nextStepButton.setTextColor(INK);
        pauseButton = button("Пауза", Color.rgb(228, 233, 241));
        pauseButton.setTextColor(INK);
        Button stopAgent = button("Стоп", Color.rgb(255, 232, 232));
        stopAgent.setTextColor(Color.rgb(160, 30, 30));
        agentControls.addView(nextStepButton, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams pauseParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        pauseParams.leftMargin = dp(6);
        agentControls.addView(pauseButton, pauseParams);
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(dp(72), dp(44));
        stopParams.leftMargin = dp(6);
        agentControls.addView(stopAgent, stopParams);
        root.addView(agentControls);
        nextStepButton.setEnabled(false);
        nextStepButton.setOnClickListener(v -> requestNextAgentStep());
        pauseButton.setEnabled(false);
        pauseButton.setOnClickListener(v -> toggleAgentPause());
        stopAgent.setOnClickListener(v -> stopAgentSession("Остановлено пользователем."));
        tokenCounter = text("", 11, MUTED);
        root.addView(tokenCounter);
        updateTokenCounter();
        root.addView(navigation("chat"));
        setContentView(root);
        updateAgentControls();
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
        addSectionTitle(body, "Личный помощник",
                "Accessibility запрашивается только для чтения дерева или выполнения подтверждённого действия.");
        Button accessibilitySettings = button(
                isAccessibilityEnabled() ? "Accessibility включён · настройки" : "Включить Accessibility",
                isAccessibilityEnabled() ? Color.rgb(228, 233, 241) : BLUE);
        if (isAccessibilityEnabled()) accessibilitySettings.setTextColor(INK);
        addSettingsButton(body, accessibilitySettings);
        accessibilitySettings.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (android.content.ActivityNotFoundException error) {
                Toast.makeText(this, "Не удалось открыть настройки Accessibility.",
                        Toast.LENGTH_LONG).show();
            }
        });
        CheckBox confirmEach = new CheckBox(this);
        confirmEach.setText("Запрашивать подтверждение каждого действия");
        confirmEach.setTextColor(INK);
        confirmEach.setChecked(getPreferences(MODE_PRIVATE)
                .getBoolean(PREF_CONFIRM_ACTIONS, true));
        confirmEach.setOnCheckedChangeListener((button, checked) ->
                getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_CONFIRM_ACTIONS, checked).apply());
        body.addView(confirmEach);
        TextView confirmationNote = text(
                "Даже если выключить эту настройку, нажатия, ввод текста и запуск приложений всегда требуют подтверждения. Без подтверждения могут выполняться только чтение экрана и finish.",
                12, MUTED);
        confirmationNote.setPadding(dp(4), 0, dp(4), dp(10));
        body.addView(confirmationNote);
        CheckBox speakReplies = new CheckBox(this);
        speakReplies.setText("Озвучивать ответы локальной модели");
        speakReplies.setTextColor(INK);
        speakReplies.setChecked(getPreferences(MODE_PRIVATE).getBoolean(PREF_SPEAK_REPLIES, false));
        speakReplies.setOnCheckedChangeListener((button, checked) ->
                getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_SPEAK_REPLIES, checked).apply());
        body.addView(speakReplies);
        Button microphonePermission = button("Разрешение микрофона", Color.rgb(228, 233, 241));
        microphonePermission.setTextColor(INK);
        addSettingsButton(body, microphonePermission);
        microphonePermission.setOnClickListener(v -> requestMicrophonePermission());
        Button notificationPermission = button("Уведомления и служба агента", Color.rgb(228, 233, 241));
        notificationPermission.setTextColor(INK);
        addSettingsButton(body, notificationPermission);
        notificationPermission.setOnClickListener(v -> requestNotificationPermission());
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

    private void addSettingsButton(LinearLayout parent, Button button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(46));
        params.bottomMargin = dp(8);
        parent.addView(button, params);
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
            if (entry.name.startsWith("Gemma 4")) {
                addCardButton(card, "Импортировать Gemma 4 E4B .litertlm", BLUE,
                        v -> chooseModelFile());
                addCardButton(card, "Найти модель", Color.rgb(228, 233, 241),
                        v -> openLink(entry.url)).setTextColor(INK);
            } else {
                addCardButton(card, "Скачать модель на устройство", BLUE, v -> downloadModel());
                addCardButton(card, "Импортировать скачанную модель", BLUE, v -> chooseModelFile());
                addCardButton(card, "Скачать / открыть страницу модели", Color.rgb(228, 233, 241),
                        v -> openLink(entry.url)).setTextColor(INK);
            }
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

    private void submitChatMessage() {
        String prompt = chatInput == null ? "" : chatInput.getText().toString().trim();
        if (prompt.isEmpty()) return;
        chatInput.setText("");
        hideKeyboard(chatInput);
        addMessage(prompt, true);
        requestModelResponse(prompt);
    }

    private void requestModelResponse(String prompt) {
        if (!modelFile().isFile()) {
            addMessage("Сначала импортируйте совместимый .litertlm-файл во вкладке «Модели и инструменты».",
                    false);
            return;
        }
        setChatBusy(true);
        if (modelStatus != null) modelStatus.setText("Локальная модель отвечает…");
        List<SavedTurn> history = new ArrayList<>();
        for (int i = 0; i < Math.max(0, chatHistory.size() - 1); i++) {
            ChatLine line = chatHistory.get(i);
            if (!line.text.isEmpty()) history.add(new SavedTurn(line.user ? "user" : "assistant", line.text));
        }
        boolean thinkingEnabled = getPreferences(MODE_PRIVATE).getBoolean(PREF_THINKING, false);
        int sessionGeneration = chatSessionGeneration;
        modelExecutor.execute(() -> {
            ModelReply reply = null;
            String failure = null;
            try {
                if (modelRunner == null) {
                    modelRunner = new LocalModelRunner(modelFile(), getCacheDir(), history);
                }
                reply = modelRunner.respond(prompt, thinkingEnabled);
            } catch (Exception error) {
                if (modelRunner != null) {
                    try {
                        modelRunner.close();
                    } catch (Exception ignored) {
                        // Keep the original inference error for the chat log.
                    }
                    modelRunner = null;
                }
                failure = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            }
            ModelReply result = reply;
            String errorMessage = failure;
            mainHandler.post(() -> {
                if (sessionGeneration != chatSessionGeneration) return;
                setChatBusy(false);
                if (modelStatus != null) modelStatus.setText(errorMessage == null
                        ? "Ответ создан на устройстве" : "Ошибка запуска модели");
                if (errorMessage != null) {
                    addMessage("Локальный запуск завершился ошибкой: " + errorMessage, false);
                    return;
                }
                String answer = result.getText().isEmpty() && result.getToolName() != null
                        ? "Предлагается инструмент " + result.getToolName() + "." : result.getText();
                addMessage(answer, false, result.getThinking());
                if (!answer.isEmpty()
                        && getPreferences(MODE_PRIVATE).getBoolean(PREF_SPEAK_REPLIES, false)
                        && textToSpeech != null) {
                    textToSpeech.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "assistant-reply");
                }
                if (result.getToolName() != null) {
                    try {
                        JSONObject args = new JSONObject(result.getArgumentsJson() == null
                                ? "{}" : result.getArgumentsJson());
                        showActionCard(result.getToolName(), args);
                    } catch (JSONException error) {
                        addMessage("Инструмент не предложен: неверный JSON аргументов.", false);
                    }
                }
                nextStepButton.setEnabled(agentActive && !agentPaused
                        && result.getToolName() == null);
            });
        });
    }

    private void startNewChat() {
        chatSessionGeneration++;
        modelBusy = false;
        stopAgentSession(null);
        chatHistory.clear();
        getPreferences(MODE_PRIVATE).edit().remove(PREF_CHAT_HISTORY).apply();
        modelExecutor.execute(this::closeModelRunner);
        showChat();
    }

    private void startAgentSession() {
        String task = chatInput == null ? "" : chatInput.getText().toString().trim();
        if (task.isEmpty()) {
            Toast.makeText(this, "Сначала напишите задачу.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            pendingAgentTask = task;
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 503);
            return;
        }
        beginAgentSession(task);
    }

    private String pendingAgentTask;

    private void beginAgentSession(String task) {
        if (!modelFile().isFile()) {
            addMessage("Сначала импортируйте совместимый .litertlm-файл.", false);
            return;
        }
        agentActive = true;
        agentPaused = false;
        agentHasUiSnapshot = false;
        agentSnapshotPackage = "";
        Intent service = new Intent(this, AgentForegroundService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service);
        else startService(service);
        chatInput.setText("");
        addMessage(task, true);
        requestModelResponse(task);
        updateAgentControls();
    }

    private void requestNextAgentStep() {
        if (!agentActive || agentPaused) return;
        nextStepButton.setEnabled(false);
        String prompt = "Используй результаты предыдущих подтверждённых действий. Предложи ровно один следующий инструмент или вызови finish. Если нужно понять экран, сначала вызови get_ui_tree. Не выполняй действие самостоятельно.";
        addMessage(prompt, true);
        requestModelResponse(prompt);
    }

    private void toggleAgentPause() {
        if (!agentActive) return;
        agentPaused = !agentPaused;
        updateAgentControls();
        addMessage(agentPaused ? "Агент поставлен на паузу." : "Агент продолжен. Следующий шаг запускается вручную.",
                false);
    }

    private void stopAgentSession(String reason) {
        if (agentActive && modelRunner != null) {
            try {
                modelRunner.cancel();
            } catch (Exception ignored) {
                // A model that is not decoding has nothing to cancel.
            }
        }
        agentActive = false;
        agentPaused = false;
        stopService(new Intent(this, AgentForegroundService.class));
        updateAgentControls();
        if (reason != null && !reason.isEmpty()) addMessage(reason, false);
    }

    private void updateAgentControls() {
        if (nextStepButton == null || pauseButton == null) return;
        nextStepButton.setEnabled(agentActive && !agentPaused && !modelBusy);
        pauseButton.setEnabled(agentActive && !modelBusy);
        pauseButton.setText(agentPaused ? "Продолжить" : "Пауза");
    }

    private void setChatBusy(boolean busy) {
        modelBusy = busy;
        if (chatInput != null) chatInput.setEnabled(!busy);
        updateAgentControls();
    }

    private void showActionCard(String toolName, JSONObject rawArguments) {
        ToolRegistry.Tool tool = ToolRegistry.get(toolName);
        if (tool == null) {
            addMessage("Неизвестный инструмент отклонён: " + toolName, false);
            return;
        }
        final JSONObject arguments;
        try {
            arguments = tool.validate(rawArguments);
        } catch (JSONException error) {
            addMessage("Предложенное действие отклонено: " + error.getMessage(), false);
            return;
        }
        LinearLayout box = card();
        TextView title = text("Агент хочет: " + tool.name(), 15, INK);
        title.setTypeface(null, Typeface.BOLD);
        box.addView(title);
        box.addView(text(tool.description(), 12, MUTED));
        TextView argsView = text(arguments.toString(), 12, INK);
        argsView.setPadding(0, dp(8), 0, dp(8));
        box.addView(argsView);
        LinearLayout buttons = row();
        Button execute = button("Выполнить", BLUE);
        Button cancel = button("Отмена", Color.rgb(228, 233, 241));
        cancel.setTextColor(INK);
        buttons.addView(execute, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        cancelParams.leftMargin = dp(8);
        buttons.addView(cancel, cancelParams);
        box.addView(buttons);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = dp(10);
        messages.addView(box, cardParams);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));

        execute.setOnClickListener(v -> {
            addMessage("Подтверждено: " + tool.name() + " " + arguments, false);
            execute.setEnabled(false);
            cancel.setEnabled(false);
            ToolRegistry.execute(this, tool.name(), arguments);
        });
        cancel.setOnClickListener(v -> {
            execute.setEnabled(false);
            cancel.setEnabled(false);
            addMessage("Действие отменено: " + tool.name(), false);
            nextStepButton.setEnabled(agentActive && !agentPaused);
        });

        boolean readOnly = "get_ui_tree".equals(toolName) || "finish".equals(toolName);
        boolean confirmEach = getPreferences(MODE_PRIVATE).getBoolean(PREF_CONFIRM_ACTIONS, true);
        if (!confirmEach && readOnly) execute.performClick();
    }

    void executeToolFromRegistry(String toolName, JSONObject arguments) {
        if ("finish".equals(toolName)) {
            String reason = arguments.optString("reason", "Задача завершена.");
            addMessage("Агент завершил задачу: " + reason, false);
            stopAgentSession(null);
            return;
        }

        void addToolLog(String text) {
            addMessage(text, false);
        }
        if (!"get_ui_tree".equals(toolName) && !isUiSnapshotCurrent()) {
            addMessage("Действие не выполнено: сначала запросите актуальное UI-дерево.",
                    false);
            nextStepButton.setEnabled(agentActive && !agentPaused);
            return;
        }
        if ("open_app".equals(toolName)) {
            agentHasUiSnapshot = false;
            agentSnapshotPackage = "";
            openApp(arguments.optString("package_name", ""));
            return;
        }
        if (!"get_ui_tree".equals(toolName)) agentHasUiSnapshot = false;
        if (!isAccessibilityEnabled()) {
            addMessage("Accessibility выключен. Включите сервис в настройках и повторите шаг.",
                    false);
            nextStepButton.setEnabled(agentActive && !agentPaused);
            return;
        }
        String requestId = UUID.randomUUID().toString();
        Intent request = new Intent(AgentProtocol.REQUEST);
        request.setPackage(getPackageName());
        request.putExtra(AgentProtocol.EXTRA_REQUEST_ID, requestId);
        request.putExtra(AgentProtocol.EXTRA_TOOL, toolName);
        try {
            if (!"get_ui_tree".equals(toolName)) {
                arguments.put("expected_package", agentSnapshotPackage);
            }
        } catch (JSONException error) {
            addMessage("Действие отклонено: не удалось проверить активное приложение.", false);
            nextStepButton.setEnabled(agentActive && !agentPaused);
            return;
        }
        request.putExtra(AgentProtocol.EXTRA_ARGUMENTS, arguments.toString());
        pendingAccessibilityRequests.put(requestId, toolName);
        sendBroadcast(request);
        mainHandler.postDelayed(() -> {
            if (pendingAccessibilityRequests.remove(requestId) != null) {
                addMessage("Accessibility не ответил на запрос. Проверьте, что сервис включён.",
                        false);
                nextStepButton.setEnabled(agentActive && !agentPaused);
            }
        }, 8000);
    }

    private final java.util.Map<String, String> pendingAccessibilityRequests =
            new java.util.HashMap<>();

    private void openApp(String packageName) {
        if (!packageName.matches("[A-Za-z0-9._]{3,255}")) {
            addMessage("Запуск приложения отклонён: неверный package name.", false);
            return;
        }
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch == null) {
                addMessage("Приложение не найдено или в нём нет launcher Activity: " + packageName,
                        false);
            } else {
                startActivity(launch);
                addMessage("Android получил запрос открыть приложение " + packageName + ".", false);
            }
        } catch (SecurityException | android.content.ActivityNotFoundException error) {
            addMessage("Не удалось открыть приложение: " + error.getMessage(), false);
        }
        nextStepButton.setEnabled(agentActive && !agentPaused);
    }

    private boolean isUiSnapshotCurrent() {
        return agentHasUiSnapshot && !agentSnapshotPackage.isEmpty()
                && SystemClock.elapsedRealtime() - agentSnapshotTime <= 60_000;
    }

    private void registerAgentResultReceiver() {
        agentResultReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String toolName = intent.getStringExtra(AgentProtocol.EXTRA_TOOL);
                if ("stop_agent".equals(toolName)) {
                    stopAgentSession("Сессию остановили кнопкой в уведомлении.");
                    return;
                }
                String requestId = intent.getStringExtra(AgentProtocol.EXTRA_REQUEST_ID);
                String completedTool = requestId == null ? null
                        : pendingAccessibilityRequests.remove(requestId);
                if (completedTool == null) return;
                boolean success = intent.getBooleanExtra(AgentProtocol.EXTRA_SUCCESS, false);
                String result = intent.getStringExtra(AgentProtocol.EXTRA_RESULT);
                String log = (success ? "Результат: " : "Ошибка: ")
                        + (result == null || result.isEmpty()
                        ? (success ? "действие выполнено." : "действие не выполнено.") : result);
                if (log.length() > 6000) log = log.substring(0, 6000) + "… (обрезано)";
                addMessage(log, false);
                if (success && "get_ui_tree".equals(completedTool)) {
                    try {
                        JSONObject tree = new JSONObject(result);
                        agentSnapshotPackage = tree.optString("packageName", "");
                        agentHasUiSnapshot = !agentSnapshotPackage.isEmpty();
                        agentSnapshotTime = SystemClock.elapsedRealtime();
                    } catch (JSONException error) {
                        agentHasUiSnapshot = false;
                        agentSnapshotPackage = "";
                        addMessage("UI-дерево не удалось прочитать как JSON.", false);
                    }
                } else if (!"get_ui_tree".equals(completedTool)) {
                    agentHasUiSnapshot = false;
                    agentSnapshotPackage = "";
                }
                nextStepButton.setEnabled(agentActive && !agentPaused);
            }
        };
        IntentFilter filter = new IntentFilter(AgentProtocol.RESULT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(agentResultReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(agentResultReceiver, filter);
        }
        resultReceiverRegistered = true;
    }

    private boolean isAccessibilityEnabled() {
        AccessibilityManager manager = (AccessibilityManager)
                getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (manager == null) return false;
        for (AccessibilityServiceInfo service : manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (service.getResolveInfo() != null && service.getResolveInfo().serviceInfo != null
                    && getPackageName().equals(service.getResolveInfo().serviceInfo.packageName)
                    && AgentAccessibilityService.class.getName().equals(
                    service.getResolveInfo().serviceInfo.name)) return true;
        }
        return false;
    }

    private void requestMicrophonePermission() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 501);
        } else {
            Toast.makeText(this, "Разрешение микрофона уже выдано.", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 502);
        } else {
            Toast.makeText(this, "Разрешение уведомлений уже выдано.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 501) {
            Toast.makeText(this, grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    ? "Микрофон разрешён." : "Микрофон не разрешён.",
                    Toast.LENGTH_SHORT).show();
        } else if (requestCode == 502) {
            Toast.makeText(this, grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    ? "Уведомления разрешены." : "Уведомления не разрешены.",
                    Toast.LENGTH_SHORT).show();
        } else if (requestCode == 503) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    && pendingAgentTask != null) {
                String task = pendingAgentTask;
                pendingAgentTask = null;
                beginAgentSession(task);
            } else {
                pendingAgentTask = null;
                Toast.makeText(this, "Для запуска агента разрешите уведомления.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void beginVoiceInput() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 501);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "На устройстве нет доступного распознавания речи.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (speechRecognizer != null) speechRecognizer.destroy();
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onError(int error) {
                Toast.makeText(MainActivity.this, "Распознавание речи не выполнено (" + error + ").",
                        Toast.LENGTH_SHORT).show();
            }
            @Override public void onResults(Bundle results) {
                ArrayList<String> recognized = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (recognized != null && !recognized.isEmpty() && chatInput != null) {
                    chatInput.setText(recognized.get(0));
                    chatInput.setSelection(chatInput.length());
                }
            }
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });
        Intent request = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        request.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        request.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        request.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        speechRecognizer.startListening(request);
    }

    private void hideKeyboard(View view) {
        Object service = getSystemService(Context.INPUT_METHOD_SERVICE);
        if (service instanceof InputMethodManager) {
            ((InputMethodManager) service).hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private void loadChatHistory() {
        String stored = getPreferences(MODE_PRIVATE).getString(PREF_CHAT_HISTORY, "[]");
        try {
            JSONArray array = new JSONArray(stored);
            for (int i = Math.max(0, array.length() - 80); i < array.length(); i++) {
                JSONObject entry = array.getJSONObject(i);
                chatHistory.add(new ChatLine(entry.optString("text", ""),
                        entry.optBoolean("user", false), entry.optString("thinking", "")));
            }
        } catch (JSONException error) {
            getPreferences(MODE_PRIVATE).edit().remove(PREF_CHAT_HISTORY).apply();
            chatHistory.clear();
        }
    }

    private void persistChatHistory() {
        JSONArray array = new JSONArray();
        int start = Math.max(0, chatHistory.size() - 80);
        for (int i = start; i < chatHistory.size(); i++) {
            ChatLine line = chatHistory.get(i);
            JSONObject item = new JSONObject();
            try {
                item.put("text", line.text);
                item.put("user", line.user);
                item.put("thinking", line.thinking);
            } catch (JSONException ignored) {
                continue;
            }
            array.put(item);
        }
        getPreferences(MODE_PRIVATE).edit().putString(PREF_CHAT_HISTORY, array.toString()).apply();
    }

    private void updateTokenCounter() {
        if (tokenCounter == null) return;
        int characters = 0;
        for (ChatLine line : chatHistory) characters += line.text.length();
        tokenCounter.setText("Контекст: ≈" + Math.max(0, characters / 4)
                + " токенов (оценка по длине текста)");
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
        if (modelRunner != null) {
            try {
                modelRunner.cancel();
            } catch (Exception ignored) {
                // Closing the runner below is still safe if there is no active decode.
            }
        }
        modelExecutor.execute(this::closeModelRunner);
        modelExecutor.shutdown();
        stopService(new Intent(this, AgentForegroundService.class));
        if (resultReceiverRegistered) unregisterReceiver(agentResultReceiver);
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (textToSpeech != null) textToSpeech.shutdown();
        super.onDestroy();
    }

    private void addMessage(String value, boolean user) {
        addMessage(value, user, "");
    }

    private void addMessage(String value, boolean user, String thinking) {
        ChatLine line = new ChatLine(value, user, thinking == null ? "" : thinking);
        chatHistory.add(line);
        displayMessage(line.text, line.user);
        persistChatHistory();
        updateTokenCounter();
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
        ChatLine line = findDisplayedLine(value, user);
        if (line != null && !line.thinking.isEmpty()) {
            LinearLayout thought = new LinearLayout(this);
            thought.setOrientation(LinearLayout.VERTICAL);
            Button toggle = button("Показать ход мыслей", Color.rgb(228, 233, 241));
            toggle.setTextColor(INK);
            TextView detail = text(line.thinking, 12, MUTED);
            detail.setVisibility(View.GONE);
            detail.setPadding(dp(10), dp(6), dp(10), dp(6));
            toggle.setOnClickListener(v -> {
                boolean show = detail.getVisibility() != View.VISIBLE;
                detail.setVisibility(show ? View.VISIBLE : View.GONE);
                toggle.setText(show ? "Скрыть ход мыслей" : "Показать ход мыслей");
            });
            thought.addView(toggle);
            thought.addView(detail);
            LinearLayout.LayoutParams thoughtParams =
                    new LinearLayout.LayoutParams(-1, -2);
            thoughtParams.bottomMargin = dp(8);
            messages.addView(thought, thoughtParams);
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private ChatLine findDisplayedLine(String value, boolean user) {
        for (int i = chatHistory.size() - 1; i >= 0; i--) {
            ChatLine line = chatHistory.get(i);
            if (line.user == user && line.text.equals(value)) return line;
        }
        return null;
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
        final String thinking;

        ChatLine(String text, boolean user) {
            this(text, user, "");
        }

        ChatLine(String text, boolean user, String thinking) {
            this.text = text;
            this.user = user;
            this.thinking = thinking;
        }
    }
}
