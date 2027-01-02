package ru.localai.assistant;

final class AgentProtocol {
    static final String REQUEST = "ru.localai.assistant.action.AGENT_REQUEST";
    static final String RESULT = "ru.localai.assistant.action.AGENT_RESULT";
    static final String EXTRA_TOOL = "tool";
    static final String EXTRA_ARGUMENTS = "arguments";
    static final String EXTRA_RESULT = "result";
    static final String EXTRA_SUCCESS = "success";
    static final String EXTRA_REQUEST_ID = "request_id";

    private AgentProtocol() {}
}
