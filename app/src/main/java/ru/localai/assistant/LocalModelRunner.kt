package ru.localai.assistant

import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.tool
import org.json.JSONObject
import java.io.File

internal data class SavedTurn(val role: String, val text: String)

internal data class ModelReply(
    val text: String,
    val thinking: String,
    val toolName: String?,
    val argumentsJson: String?,
)

@OptIn(ExperimentalApi::class)
internal class LocalModelRunner(
    modelFile: File,
    cacheDirectory: File,
    history: List<SavedTurn>,
) : AutoCloseable {
    private val engine = Engine(
        EngineConfig(
            modelPath = modelFile.absolutePath,
            cacheDir = cacheDirectory.absolutePath,
        )
    )
    private lateinit var conversation: Conversation

    init {
        engine.initialize()
        try {
            conversation = engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(AssistantPolicy.SYSTEM_PROMPT),
                    initialMessages = history.map { turn ->
                        if (turn.role == "user") Message.user(turn.text) else Message.model(turn.text)
                    },
                    tools = listOf(tool(AgentToolSchemas())),
                    automaticToolCalling = false,
                )
            )
        } catch (error: Exception) {
            engine.close()
            throw error
        }
    }

    fun respond(prompt: String, thinkingEnabled: Boolean): ModelReply {
        val message = conversation.sendMessage(
            prompt,
            thinkingConfig = ThinkingConfig(enableThinking = thinkingEnabled, thinkingTokenBudget = 512),
        )
        val nativeCall = message.toolCalls.firstOrNull()
        if (nativeCall != null) {
            return ModelReply(
                message.contents.toString().trim(),
                message.channels.values.joinToString("\n").trim(),
                nativeCall.name,
                JSONObject(nativeCall.arguments).toString(),
            )
        }

        fun cancel() {
            if (::conversation.isInitialized) conversation.cancelProcess()
        }

        val answer = message.contents.toString().trim()
        check(answer.isNotEmpty()) { "Модель вернула пустой ответ." }
        val fallback = parseFallbackCall(answer)
        return if (fallback == null) {
            ModelReply(answer, message.channels.values.joinToString("\n").trim(), null, null)
        } else {
            ModelReply(
                fallback.first,
                message.channels.values.joinToString("\n").trim(),
                fallback.second,
                fallback.third,
            )
        }
    }

    private fun parseFallbackCall(text: String): Triple<String, String, String>? {
        val candidate = text.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        if (!candidate.startsWith("{") || !candidate.endsWith("}")) return null
        return try {
            val json = JSONObject(candidate)
            val name = json.optString("tool", json.optString("name", ""))
            if (name.isBlank() || !AgentToolSchemas.ALLOWED_NAMES.contains(name)) return null
            val args = json.optJSONObject("arguments") ?: json.optJSONObject("args") ?: JSONObject()
            Triple(json.optString("message", "Предложено действие модели."), name, args.toString())
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        if (::conversation.isInitialized) conversation.close()
        if (engine.isInitialized()) engine.close()
    }
}
