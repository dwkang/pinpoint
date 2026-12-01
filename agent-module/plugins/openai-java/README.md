# pinpoint-openai-java-plugin (prototype)

Pinpoint 4.x agent plugin for the official OpenAI Java SDK (`com.openai:openai-java`), **Chat Completions**:
synchronous, streaming and `CompletableFuture`-based calls.

Target SDK range: **3.x – 4.x**. The instrumented classes, fields and method descriptors were checked with `javap`
to be identical in 3.0.0, 3.7.1, 4.0.0 and 4.114.0 (latest as of 2026-11-30).

## How it works

Pinpoint interceptors cannot replace return values, so the SDK's responses are never wrapped. Instead:

| Call | Hook | How the result is observed |
|---|---|---|
| `chat().completions().create(...)` | `ChatCompletionServiceImpl.create(ChatCompletionCreateParams, RequestOptions)` | The top-level method already returns the parsed `ChatCompletion`, read in `after()`. |
| `...createStreaming(...)` | `ChatCompletionServiceImpl.createStreaming(...)` + `com.openai.core.http.StreamResponseKt$map$1` | State is stored on the returned `StreamResponse` wrapper (`addField`). When `stream()` is called, the wrapper's Kotlin-captured `$transform` is swapped (`addSetter`, final flag removed) for a transform that observes every `ChatCompletionChunk` the caller receives. |
| async `create(...)` | `ChatCompletionServiceAsyncImpl.create(...)` | A `whenComplete` callback is attached to the returned future; the caller's future is untouched. |

The destination is taken from the private `clientOptions` field (`addGetter`) → `baseUrl()` host, so
OpenAI, Azure OpenAI and OpenAI-compatible gateways appear as separate nodes.

### Stream completion

A stream is completed exactly once, at the first of:

1. a chunk carrying `usage` (the final chunk when `stream_options.include_usage=true`);
2. `finish_reason` seen for all `n` choices, when `include_usage` was not requested;
3. `close()` on the stream (`status=closed` if the final chunk never arrived);
4. an exception thrown by the observed (outermost) transform: the chunk's JSON mapping, or `validate()` when
   `responseValidation=true` (`status=error`).

So completion does not depend on the caller closing the stream (`stream().forEach(...)` without
try-with-resources is common).

I/O failures and SSE `error` events are thrown by the SDK's SSE reader, upstream of the observed transform. They reach
the caller but not the plugin (see Known limitations).

### Recording a completion event

Completions are recorded from plugin code (a transform, a future callback), not from an intercepted method.
`AsyncCompletionRecorder` replays the sequence of `AsyncContextTraceBlockSimpleAroundInterceptor`:

* If the parent trace is bound to the current thread (the caller iterates the stream on its own request thread),
  `continueAsyncTraceObject` returns that trace. The event is nested in the parent's current call stack. The parent is not
  closed, because `ScopeUtils.isAsyncTraceEndScope` is false for a non-async trace.
* Otherwise (e.g. an OkHttp dispatcher thread completing a future) a new async child trace is created and closed.

## Recorded data

Service types. They use the Database range, like `AWS_SDK_S3` (2810/2811): the web server map shows a code from the
RPC range (9000–9999) as an UNKNOWN node unless an instrumented application accepted the call.

| Code | Name | Properties | Used for |
|---|---|---|---|
| 2820 | `OPENAI` | terminal, recordStatistics, includeDestinationId | the request event |
| 2821 | `OPENAI_INTERNAL` | – | stream / async completion event |

Annotation keys (**sandbox 950–962, prototype values; replace before upstreaming**). Names follow the OpenTelemetry
GenAI semantic conventions where one exists, `openai.*` otherwise. The `gen_ai.*` keys (950–956) are shared with the
anthropic-java plugin and defined in commons `AnnotationKey`; the `openai.*` keys are in this plugin's `type-provider.yml`.

| Code | Name | Request event | Completion event |
|---|---|---|---|
| 950 | `gen_ai.request.model` | ✓ | |
| 951 | `gen_ai.response.model` | sync | ✓ |
| 952 / 953 | `gen_ai.usage.input_tokens` / `output_tokens` | sync | ✓ (stream only with `include_usage`) |
| 954 | `gen_ai.response.finish_reasons` | sync | ✓ |
| 955 | `gen_ai.request.params` | ✓ `stream, temperature, top_p, max_(completion_)tokens, n, tools(count), include_usage` | |
| 956 | `gen_ai.response.id` | sync | ✓ |
| 957 | `openai.usage.cached_tokens` | sync | ✓ |
| 958 | `openai.response.tool_calls` (count) | sync | |
| 959 | `openai.stream.ttft_ms` | | stream |
| 960 | `openai.duration_ms` (from request start) | | ✓ |
| 961 | `openai.stream.chunks` | | stream |
| 962 | `openai.status` (`completed` / `closed` / `error`) | | ✓ |

Prompt and completion **content is not captured**.

## Configuration

```properties
profiler.openai.enable=true
profiler.openai.stream.enable=true   # stream completion tracking (request event is always recorded)
profiler.openai.async.enable=true
profiler.openai.mark.error=true
```

## Build

Part of `agent-module/plugins`, packaged into the agent by `agent-module/plugins/assembly`.

```bash
./mvnw -pl agent-module/plugins/openai-java -am install -DskipTests
```

## Verification

Integration tests: `agent-module/plugins-it/openai-java-it` runs the real SDK (OkHttp client) against a local mock
server (JSON and SSE responses, no API key) for openai-java 3.0.0 – 3.0.3, 3.7.1, 4.0.0 and 4.114.0. They need the
agent built in `agent-module/agent/target`.

```bash
./mvnw verify -f agent-module/plugins-it -pl openai-java-it -DskipITs=false
```

| Scenario | Result |
|---|---|
| sync `create` | model, params, response model, finish reason, tool calls, input/output/cached tokens |
| sync error (HTTP 429) | exception recorded on the OPENAI event |
| stream, `include_usage`, `count()` **without close** | completed on the usage chunk, tokens recorded |
| stream, no `include_usage`, try-with-resources | completed on `finish_reason`; later `close()` is a no-op |
| stream, caller stops after 2 chunks | `status=closed`, `chunks=2` |
| stream with `responseValidation=true`, Azure resource URL | two nested `StreamResponseKt$map$1`, the outer one observed; Azure deployment path used; destination `my-resource.openai.azure.com:8443` |
| async `create` | completion in an async child trace (OkHttp dispatcher thread) linked by async id |
| SSE `error` event mid-stream | `status=closed`, `chunks=2`, no exception (known limitation) |

`javap` on openai-java-core 3.0.0, 3.7.1, 4.0.0 and 4.114.0 confirmed that `StreamResponseKt$map$1` has
`final kotlin.jvm.functions.Function1 $transform` and `stream()` reads it on every call; both service
implementations have a private `clientOptions` field and the intercepted descriptors; every SDK method the plugin
calls resolves with the same descriptor.

## Known limitations

* Calling the **raw-response API** (`withRawResponse().create(...)`) directly is not traced.
* Completion events are recorded at the moment of completion. The stream/async duration is in `openai.duration_ms`,
  not in the event's own elapsed time.
* I/O failures and SSE `error` events mid-stream are not recorded as `status=error`. The stream is recorded as
  `closed`, without the exception, when the caller closes the `StreamResponse`, and not at all if it is never closed
  (closing only the `java.util.stream.Stream` returned by `stream()` does not count).
* `openai.stream.ttft_ms` is taken when the caller's stream pipeline receives the first chunk, so it includes any delay
  before the caller starts consuming.
* The okhttp plugin still records its own `OK_HTTP_CLIENT` child event. It also propagates Pinpoint headers to the external
  host, which duplicates the destination in the server map and sends trace headers to a third party.
* Not covered yet: Responses API, Embeddings, async streaming (`AsyncStreamResponse`), opt-in content capture.
* `stream_options.include_usage` is not injected into requests. Without it, streamed token usage is unknown.
