package ru.localai.assistant

import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File

internal class LocalModelRunner(modelFile: File, cacheDirectory: File) : AutoCloseable {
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
                )
            )
        } catch (error: Exception) {
            engine.close()
            throw error
        }
    }

    fun respond(prompt: String): String {
        val answer = conversation.sendMessage(prompt).contents.toString().trim()
        check(answer.isNotEmpty()) { "Модель вернула пустой ответ." }
        return answer
    }

    override fun close() {
        if (::conversation.isInitialized) conversation.close()
        if (engine.isInitialized()) engine.close()
    }
}
