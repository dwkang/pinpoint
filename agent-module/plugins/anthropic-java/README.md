# pinpoint-anthropic-java-plugin (prototype)

Pinpoint 4.x agent plugin for the official Anthropic Java SDK (`com.anthropic:anthropic-java`), **Messages**:
synchronous, streaming and `CompletableFuture`-based calls.

Target SDK range: **2.x – 3.x** (2.0.0 – 3.15.0, latest as of 2026-12-01). The instrumented classes, fields and method
descriptors were checked with `javap` to be identical in 2.0.0, 2.1.0, 2.2.0, 2.57.0, 2.58.0, 2.75.0, 3.0.0 and 3.15.0.
anthropic-java is generated like openai-java, so the plugin uses the same hooks as the openai-java plugin.

## How it works

Pinpoint interceptors cannot replace return values, so the SDK's responses are never wrapped. Instead:

| Call | Hook | How the result is observed |
|---|---|---|
| `messages().create(...)` | `MessageServiceImpl.create(MessageCreateParams, RequestOptions)` | The top-level method already returns the parsed `Message`, read in `after()`. |
| `...createStreaming(...)` | `MessageServiceImpl.createStreaming(...)` + `com.anthropic.core.http.StreamResponseKt$map$1` | State is stored on the returned `StreamResponse` wrapper (`addField`). When `stream()` is called, the wrapper's Kotlin-captured `$transform` is swapped (`addSetter`, final flag removed) for a transform that observes every `RawMessageStreamEvent` the caller receives. |
| async `create(...)` | `MessageServiceAsyncImpl.create(...)` | A `whenComplete` callback is attached to the returned future; the caller's future is untouched. |

The destination is the host of the client's base URL, so the Anthropic API, Amazon Bedrock and Google Vertex AI
backends and LLM gateways appear as separate nodes. It is read from the private `clientOptions` field (`addGetter`):

* `ClientOptions.baseUrl()`, which client builders fill from 2.58.0 on, whatever the HTTP client;
* before 2.58.0 it is null (2.2.0+) or missing (2.0.x/2.1.x), and the base URL of `AnthropicOkHttpClient` is in the
  backend of its HTTP client only: `ClientOptions.originalHttpClient` (from 2.2.0 on, wrapped in a
  `PhantomReachableClosingHttpClient`) → `OkHttpClient.backend` → `Backend.baseUrl()`, through three more getters.

### Stream completion

A Messages stream is `message_start`, content blocks (`content_block_start` / `_delta` / `_stop`), `message_delta`
(stop reason and final usage) and `message_stop`. It is completed exactly once, at the first of:

1. `message_stop`;
2. `close()` on the stream (`status=closed` if `message_delta` never arrived);
3. an exception thrown by the observed (outermost) transform: the event's JSON mapping, or `validate()` when
   `responseValidation=true` (`status=error`).

So completion does not depend on the caller closing the stream (`stream().forEach(...)` without
try-with-resources is common). `ping` events are dropped by the SDK and not counted.

I/O failures and SSE `error` events (e.g. `overloaded_error`) are thrown by the SDK's SSE reader, upstream of the
observed transform. They reach the caller but not the plugin (see Known limitations).

### Recording a completion event

Completions are recorded from plugin code (a transform, a future callback), not from an intercepted method.
`AsyncCompletionRecorder` replays the sequence of `AsyncContextTraceBlockSimpleAroundInterceptor`:

* If the parent trace is bound to the current thread (the caller iterates the stream on its own request thread),
  `continueAsyncTraceObject` returns that trace. The event is nested in the parent's current call stack. The parent is not
  closed, because `ScopeUtils.isAsyncTraceEndScope` is false for a non-async trace.
* Otherwise (e.g. an OkHttp dispatcher thread completing a future) a new async child trace is created and closed.

## Recorded data

Service types. They use the Database range, like `AWS_SDK_S3` (2810/2811) and `OPENAI` (2820/2821): the web server
map shows a code from the RPC range (9000–9999) as an UNKNOWN node unless an instrumented application accepted the call.

| Code | Name | Properties | Used for |
|---|---|---|---|
| 2830 | `ANTHROPIC` | terminal, recordStatistics, includeDestinationId | the request event |
| 2831 | `ANTHROPIC_INTERNAL` | – | stream / async completion event; without recordStatistics, its destination adds no server map statistics |

Annotation keys (**sandbox 940–956, 965 and 968, prototype values; replace before upstreaming**). Names follow the
OpenTelemetry GenAI semantic conventions where one exists, `anthropic.*` otherwise. The `gen_ai.*` keys and
`error.type` are shared with the openai-java plugin and defined in commons `AnnotationKey`; the `anthropic.*` keys are
in this plugin's `type-provider.yml`. "call" marks what the request event records when it completes the call (see
below).

| Code | Name | Request event | Completion event |
|---|---|---|---|
| 950 | `gen_ai.request.model` | ✓ | ✓ |
| 955 | `gen_ai.request.params` | ✓ `stream, temperature, top_p, top_k (2.x), max_tokens, thinking, tools(count)` | |
| 940 | `gen_ai.provider.name` (`anthropic`) | call | ✓ |
| 941 | `gen_ai.operation.name` (`chat`) | call | ✓ |
| 942 | `gen_ai.request.stream` (`true`, streams only; not shown in the call tree) | call | stream |
| 947 | `gen_ai.status` (`completed` / `closed` / `error`) | call | ✓ |
| 948 | `error.type` (the exception class; not shown in the call tree, which shows the exception) | call | ✓ |
| 968 | `anthropic.stream.events` | | stream |
| 945 | `gen_ai.response.time_to_first_chunk` (seconds, to the first `content_block_delta`) | | stream |
| 946 | `gen_ai.client.operation.duration` (seconds, from the request start) | | ✓ |
| 951 | `gen_ai.response.model` | sync | ✓ |
| 956 | `gen_ai.response.id` | sync | ✓ |
| 954 | `gen_ai.response.finish_reasons` (the `stop_reason`) | sync | ✓ |
| 965 | `anthropic.response.tool_use` (count of `tool_use` blocks) | sync | ✓ |
| 952 / 953 | `gen_ai.usage.input_tokens` / `output_tokens` | sync | ✓ (stream: output tokens once `message_delta` arrived) |
| 943 | `gen_ai.usage.cache_read.input_tokens` (`cache_read_input_tokens`) | sync | ✓ |
| 944 | `gen_ai.usage.cache_write.input_tokens` (`cache_creation_input_tokens`) | sync | ✓ |

963 (`anthropic.usage.cache_read_input_tokens`), 964 (`anthropic.usage.cache_creation_input_tokens`), 966
(`anthropic.stream.ttft_ms`), 967 (`anthropic.duration_ms`) and 969 (`anthropic.status`) were replaced by the shared
keys 943, 944, 945, 946 and 947: do not reuse them.

`gen_ai.usage.input_tokens` is every input token, as the semantic conventions define it and as the openai-java plugin
(`prompt_tokens`) and the SDK's own OpenTelemetry spans report it: the API's `input_tokens` plus
`cache_read_input_tokens` and `cache_creation_input_tokens`, which are also recorded on their own (943, 944). In a
stream, the input and cache counts come from `message_start`, superseded by the cumulative ones of `message_delta` when
the API sends them there.

`thinking` in `gen_ai.request.params` is `enabled(budget_tokens=N)`, `disabled`, or the name of a type added in 3.x
(`adaptive`, `between_tools`), taken from the union's `toString()` because the plugin is compiled against 2.2.0.

### The call

Each call is recorded once, on the span event that completes it, so that it reads from that one event:
`gen_ai.provider.name` (recorded once per call, it marks that event), `gen_ai.operation.name`, the request model,
`gen_ai.request.stream`, `gen_ai.status`, `error.type` when the call failed, the response and its usage.

| Call | Recorded on |
|---|---|
| synchronous `create` | the request event (`ANTHROPIC`), in `after()` |
| `createStreaming` | the `ANTHROPIC_INTERNAL` event recorded when the stream ends, with the end point, destination and request model of the request event |
| async `create` | the `ANTHROPIC_INTERNAL` event recorded when the future completes, likewise |
| a call that throws, or a stream that is not observed (`profiler.anthropic.stream.enable=false`, or wrapped by the SDK's own OpenTelemetry tracing) | the request event: no usage, and no `gen_ai.status` when the end is not observed |

A completion event starts when the call ends: the call started `gen_ai.client.operation.duration` before it. A
collector `TraceService` can read each call from these annotations, e.g. for statistics, without parsing
provider-specific keys or joining the request event.

Prompt and completion **content is not captured**.

## Configuration

```properties
profiler.anthropic.enable=true
profiler.anthropic.stream.enable=true   # stream completion tracking (request event is always recorded)
profiler.anthropic.async.enable=true
profiler.anthropic.mark.error=true
```

## Build

Part of `agent-module/plugins`, packaged into the agent by `agent-module/plugins/assembly`.

```bash
./mvnw -pl agent-module/plugins/anthropic-java -am install -DskipTests
```

## Verification

Integration tests: `agent-module/plugins-it/anthropic-java-it` runs the real SDK (OkHttp client) against a local mock
server (JSON and SSE responses, no API key) for anthropic-java 2.0.0, 2.57.0, 2.75.0, 3.0.0 and 3.15.0: one 2.x
version per way of finding the base URL (missing `ClientOptions.baseUrl()`, null, set), the last 2.x, and the first
and latest 3.x (no sampling parameters). They need the agent built in `agent-module/agent/target`.

```bash
./mvnw verify -f agent-module/plugins-it -pl anthropic-java-it -DskipITs=false
```

| Scenario | Result |
|---|---|
| sync `create` with 3 tools and extended thinking | model, params (temperature on 2.x only), response model, stop reason, 2 `tool_use`, input/output/cache tokens |
| sync error (HTTP 429) | exception recorded on the ANTHROPIC event |
| stream, `count()` **without close**, with a `ping` | completed on `message_stop`, 7 events, tokens recorded |
| stream with a `tool_use` block, try-with-resources | `tool_use=1`; the input and cache counts of `message_delta` supersede `message_start`'s; later `close()` is a no-op |
| stream, caller stops after 2 events | `status=closed`, `events=2`, input tokens of `message_start`, no output tokens, no TTFT |
| stream with `responseValidation=true`, gateway base URL | two nested `StreamResponseKt$map$1`, the outer one observed; destination `llm-gateway.example.com:8443` |
| async `create` | completion in an async child trace (OkHttp dispatcher thread) linked by async id |
| SSE `error` event mid-stream | `status=closed`, `events=2`, no exception (known limitation) |

`javap` on anthropic-java-core 2.0.0 – 3.15.0 confirmed that `StreamResponseKt$map$1` has
`final kotlin.jvm.functions.Function1 $transform` and `stream()` reads it on every call; both service
implementations have a private `clientOptions` field and the intercepted descriptors; every SDK method the plugin
calls resolves with the same descriptor, except `ClientOptions.baseUrl()` (2.2.0+) and
`MessageCreateParams.temperature()/topP()/topK()` (removed in 3.0.0), which are called behind a flag that the first
`NoSuchMethodError` sets.

## Known limitations

* Calling the **raw-response API** (`withRawResponse().create(...)`) directly is not traced.
* Completion events are recorded at the moment of completion. The stream/async duration is in
  `gen_ai.client.operation.duration`, not in the event's own elapsed time.
* I/O failures and SSE `error` events mid-stream are not recorded as `status=error`. The stream is recorded as
  `closed`, without the exception, when the caller closes the `StreamResponse`, and not at all if it is never closed
  (closing only the `java.util.stream.Stream` returned by `stream()` does not count).
* `gen_ai.response.time_to_first_chunk` is taken when the caller's stream pipeline receives the first `content_block_delta`, so it
  includes any delay before the caller starts consuming.
* With the SDK's own OpenTelemetry tracing turned on (3.x, `OpenTelemetryOptions` with a tracer provider), the SDK wraps
  the stream in its own class: only the request event is recorded for streams.
* Before 2.58.0, the destination of a client with an HTTP client other than the SDK's OkHttp one is not recorded.
* The okhttp plugin still records its own `OK_HTTP_CLIENT` child event. It also propagates Pinpoint headers to the external
  host, which duplicates the destination in the server map and sends trace headers to a third party.
* Not covered yet: the beta Messages API (`client.beta().messages()`, `BetaMessage`) and its tool runner, token
  counting, Message Batches, async streaming (`AsyncStreamResponse`), opt-in content capture.
