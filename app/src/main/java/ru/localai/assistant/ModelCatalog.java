package ru.localai.assistant;

import java.util.Arrays;
import java.util.List;

final class ModelCatalog {
    static final List<Entry> MODELS = Arrays.asList(
            new Entry(
                    "Gemma 3 · 1B",
                    "Компактная модель LiteRT-LM для Android. Проверьте размер файла, лицензию и свободную память перед загрузкой.",
                    "https://huggingface.co/litert-community/Gemma3-1B-IT",
                    "https://github.com/google-ai-edge/LiteRT-LM"
            )
    );

    static final List<Entry> TOOLS = Arrays.asList(
            new Entry(
                    "LiteRT-LM",
                    "Официальный runtime локальных моделей для Android.",
                    "https://github.com/google-ai-edge/LiteRT-LM",
                    "Открыть исходный код"
            ),
            new Entry(
                    "AI Edge Gallery",
                    "Открытое Android-приложение с on-device AI примерами.",
                    "https://github.com/google-ai-edge/gallery",
                    "Примеры Android"
            ),
            new Entry(
                    "GitHub Mobile",
                    "Официальное приложение для просмотра репозиториев и уведомлений.",
                    "https://github.com/mobile",
                    "Публикация и изменение кода здесь не выполняются."
            )
    );

    static final class Entry {
        final String name;
        final String description;
        final String url;
        final String secondaryUrl;

        Entry(String name, String description, String url, String secondaryUrl) {
            this.name = name;
            this.description = description;
            this.url = url;
            this.secondaryUrl = secondaryUrl;
        }
    }

    private ModelCatalog() {}
}
