# spring-ai-plugin-testweb

Calls the chat models of Spring AI 2.0.2 (OpenAI, Anthropic, Ollama, Mistral AI, DeepSeek) for each call pattern that
the spring-ai plugin traces, and the streams that the openai-java and anthropic-java plugins trace for Spring AI. The
models are built as an application builds them without Spring AI's auto-configuration
(`SpringAiTestwebConfiguration`). Spring Boot 4, JDK 17.

The app starts a local mock of the chat APIs (JSON and SSE responses). No API key is needed and no request leaves the
machine. The clients of OpenAI, Anthropic, Mistral AI and DeepSeek take the mock as their HTTP proxy, so the hosts of
their base URLs (`api.openai.com`, `api.anthropic.com`, `api.mistral.ai`, `api.deepseek.com`) are the destinations in
Pinpoint. Ollama sends over Reactor Netty, which would tunnel through an HTTP proxy (CONNECT), so it sends to the mock
directly: its destination is the mock's address, `127.0.0.1:<port>`.

`spring-boot:start` attaches the agent built in `agent-module/agent/target`, so build the agent first.

## Install
```
$ ./mvnw -pl agent-module/agent-testweb/spring-boot4/spring-ai-plugin-testweb install -Dmaven.test.skip=true
```

## Run
```
$ ./mvnw -pl agent-module/agent-testweb/spring-boot4/spring-ai-plugin-testweb spring-boot:start
```
You can then access here: http://localhost:18082/

## Stop
```
$ ./mvnw -pl agent-module/agent-testweb/spring-boot4/spring-ai-plugin-testweb spring-boot:stop
```

## Endpoints

| Path | Call | HTTP client | Expected in Pinpoint |
|---|---|---|---|
| `/openai/call` | `OpenAiChatModel.call` | OkHttp | OPENAI event of the spring-ai plugin |
| `/openai/call-error` | `call` of the model `fail-model`, HTTP 429 | OkHttp | OPENAI event with `status=error` and `RateLimitException`; the endpoint answers 500 |
| `/openai/stream` | `stream` | OkHttp (async client) | OPENAI event on `createStreaming` and OPENAI_INTERNAL `status=completed` (openai-java plugin) |
| `/openai/tools` | `ChatClient` with a `@Tool` | OkHttp | two OPENAI events, `tool_calls` then `stop`, with a SPRING_AI_TOOL event (`get_weather`) between them |
| `/anthropic/call` | `AnthropicChatModel.call` | OkHttp | ANTHROPIC event of the spring-ai plugin |
| `/anthropic/stream` | `stream` | OkHttp (raw response, on `boundedElastic`) | ANTHROPIC event on `createStreaming` and ANTHROPIC_INTERNAL `status=completed` (anthropic-java plugin) |
| `/ollama/call` | `OllamaChatModel.call` | Reactor Netty | LLM event, destination `127.0.0.1` |
| `/mistral-ai/call` | `MistralAiChatModel.call` | JDK HttpClient | LLM event, destination `api.mistral.ai` |
| `/deepseek/call` | `DeepSeekChatModel.call` | Apache HttpClient 5 | LLM event, destination `api.deepseek.com` |

Under each LLM event the HTTP client records the request as `*_INTERNAL`: it stays in the call tree, and the server map
draws no extra node for the endpoint.

## Expected counts

One round of the nine endpoints makes 10 LLM calls, 1 of them an error, in 9 transactions:

| Server map node | Type | Calls | Errors |
|---|---|---|---|
| `api.openai.com` | OPENAI | 5 | 1 |
| `api.anthropic.com` | ANTHROPIC | 2 | 0 |
| `api.mistral.ai` | LLM | 1 | 0 |
| `api.deepseek.com` | LLM | 1 | 0 |
| `127.0.0.1` | LLM | 1 | 0 |

The links of the server map, the LLM statistics (`groupBy=serverAddress`) and the scatter, heatmap and drag of each LLM
node count the same calls, and the server map has no other node behind the application.

```
for round in 1 2 3 4 5; do
  for ep in /openai/call /openai/call-error /openai/stream /openai/tools /anthropic/call /anthropic/stream \
            /ollama/call /mistral-ai/call /deepseek/call; do
    curl -s -o /dev/null --max-time 20 "http://localhost:18082${ep}"
  done
done
```
