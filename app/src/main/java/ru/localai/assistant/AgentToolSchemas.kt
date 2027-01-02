package ru.localai.assistant

import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolSet
import com.google.ai.edge.litertlm.ExperimentalApi

@OptIn(ExperimentalApi::class)
internal class AgentToolSchemas : ToolSet {
    @Tool(description = "Получить снимок дерева элементов активного экрана. Ничего не нажимает.")
    fun get_ui_tree(): String = "Ожидает подтверждения пользователя."

    @Tool(description = "Нажать на элемент по node_id из последнего снимка get_ui_tree.")
    fun tap_node(@ToolParam(description = "Идентификатор узла из актуального дерева.") node_id: String): String =
        "Ожидает подтверждения пользователя."

    @Tool(description = "Нажать по координатам последнего видимого экрана.")
    fun tap(
        @ToolParam(description = "X в пикселях экрана.") x: Int,
        @ToolParam(description = "Y в пикселях экрана.") y: Int,
    ): String = "Ожидает подтверждения пользователя."

    @Tool(description = "Выполнить один свайп между двумя координатами экрана.")
    fun swipe(
        @ToolParam(description = "Начальная координата X.") start_x: Int,
        @ToolParam(description = "Начальная координата Y.") start_y: Int,
        @ToolParam(description = "Конечная координата X.") end_x: Int,
        @ToolParam(description = "Конечная координата Y.") end_y: Int,
    ): String = "Ожидает подтверждения пользователя."

    @Tool(description = "Ввести текст в текущее активное редактируемое поле.")
    fun input_text(@ToolParam(description = "Текст для ввода.") text: String): String =
        "Ожидает подтверждения пользователя."

    @Tool(description = "Выполнить системное действие «Назад».")
    fun press_back(): String = "Ожидает подтверждения пользователя."

    @Tool(description = "Открыть приложение по package name.")
    fun open_app(@ToolParam(description = "Package name установленного приложения.") package_name: String): String =
        "Ожидает подтверждения пользователя."

    @Tool(description = "Завершить текущую задачу без дополнительных действий.")
    fun finish(@ToolParam(description = "Краткое объяснение результата.") reason: String): String =
        "Задача завершена."

    companion object {
        val ALLOWED_NAMES = setOf(
            "get_ui_tree", "tap_node", "tap", "swipe", "input_text",
            "press_back", "open_app", "finish",
        )
    }
}
