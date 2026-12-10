# pinpoint-spring-ai-plugin

Pinpoint 4.x agent plugin for **Spring AI 2.x**: the synchronous calls of `OpenAiChatModel` and `AnthropicChatModel`,
and the tools that Spring AI runs for the model. Checked against Spring AI 2.0.2.

## How it works

| Model | Hook | Service type |
|---|---|---|
| `org.springframework.ai.openai.OpenAiChatModel` | `internalCall(Prompt, ChatResponse)` | `OPENAI` |
| `org.springframework.ai.anthropic.AnthropicChatModel` | `internalCall(Prompt, ChatResponse)` | `ANTHROPIC` |
| `org.springframework.ai.tool.method.MethodToolCallback`, `org.springframework.ai.tool.function.FunctionToolCallback` | `call(String, ToolContext)` | `SPRING_AI_TOOL` |

In Spring AI 2.x `internalCall` sends one model request: `call(Prompt)` merges the model's default options into the
prompt and calls it once, and the tool loop runs in ChatClient's `ToolCallingAdvisor`. Each call is recorded on its own
span event with the service type of the provider's SDK plugin (the generic `LLM` type when that plugin is not deployed),
so it is the same server map node, and the same LLM statistics, as a call made with the SDK itself.

Spring AI 1.x is not traced. There `internalCall` also runs the tool calls and the next request, and the usage it
returns accumulates over them. A 1.x model has no SDK client field, which the plugin checks before it instruments.

The destination is the host of the base URL that the model's SDK client sends to, `clientOptions.baseUrl()`: Spring AI's
setup resolves the environment variables (`OPENAI_BASE_URL`, `ANTHROPIC_BASE_URL`), Azure and GitHub Models into it. The
client and its options are read reflectively, as a class takes one transformer and the SDK classes belong to the
openai-java and anthropic-java plugins. The call enters the client destination scope, so the okhttp plugin records the
SDK's HTTP request as `OK_HTTP_CLIENT_INTERNAL` and the server map does not draw the endpoint twice.

A tool call is an event of the call tree between the model requests: `SPRING_AI_TOOL` (5056), with the tool's name
(`spring_ai.tool.name`, 432), which the call tree shows as its argument. It is not a server map node and has no
statistics. `call(String)` delegates to the call with a `ToolContext`, which the `ToolCallingManager` calls, so a tool
call is one event. Its arguments and result are content of the conversation and are not captured.

## Recorded data

The `gen_ai.*` keys of commons `AnnotationKey`, all on the one event that completes the call, as the SDK plugins record
a synchronous call:

| Code | Name | Value |
|---|---|---|
| 421 | `gen_ai.request.model` | the model of the prompt's options |
| 426 | `gen_ai.request.params` | `stream=false`, `temperature`, `top_p`, `max_tokens` |
| 412 | `gen_ai.provider.name` | `openai` / `anthropic` |
| 413 | `gen_ai.operation.name` | `chat` |
| 419 | `gen_ai.status` | `completed` / `error` |
| 420 | `error.type` | the class of the exception |
| 422 / 427 | `gen_ai.response.model` / `gen_ai.response.id` | `ChatResponseMetadata` |
| 423 / 424 | `gen_ai.usage.input_tokens` / `gen_ai.usage.output_tokens` | `Usage`; for Anthropic the prompt tokens plus the cache reads and writes, which its `input_tokens` leaves out |
| 415 / 416 | `gen_ai.usage.cache_read.input_tokens` / `gen_ai.usage.cache_write.input_tokens` | `Usage` |
| 425 | `gen_ai.response.finish_reasons` | one per generation, in lower case |

Prompt and completion content is not captured.

## Configuration

```properties
profiler.spring.ai.enable=true
profiler.spring.ai.mark.error=true
```

## Known limitations

* Streams are not recorded by this plugin. Spring AI's only signal of a stream's end is the aggregate of a completed
  stream (`MessageAggregator`), so a stream that fails or is cancelled would not be counted. The SDK plugins record
  them: openai-java the async `createStreaming` that `OpenAiChatModel` subscribes to, anthropic-java the raw-response
  `createStreaming` that `AnthropicChatModel` calls on a `boundedElastic` thread, to which the reactor plugin carries the
  trace. An Anthropic model built with an async client streams through the async raw-response API, which is not traced.
* The other providers (Ollama, Mistral, DeepSeek, Google GenAI, Bedrock) are not traced.
* Only the tool callbacks of methods (`@Tool`) and functions are recorded: not the MCP ones (`SyncMcpToolCallback`,
  `AsyncMcpToolCallback`) or other implementations of `ToolCallback`.
* A tool that throws marks the transaction as failed (`profiler.spring.ai.mark.error`), also when Spring AI hands the
  error to the model as the tool's result.
* A model built with an SDK client that has no `clientOptions` field records no destination: its node is `UNKNOWN_LLM`.

## Verification

`agent-module/plugins-it/spring-ai-it` runs Spring AI 2.0.2 with the okhttp, openai-java and anthropic-java plugins
(and the reactor plugin, for the streams) against a local mock server (no API key): synchronous calls, streams and tools.
It needs JDK 17 and the agent built in `agent-module/agent/target`.

```bash
./mvnw verify -f agent-module/plugins-it -pl spring-ai-it -DskipITs=false
```
