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
| `withRawResponse().createStreaming(...)` | `MessageServiceImpl$WithRawResponseImpl.createStreaming(...)` | The raw-response API returns the response before parsing it: the plugin parses it when the call returns, as `createStreaming` does right after the raw call (the parsed `StreamResponse` is memoized and not read yet), and stores the state on it. `createStreaming` calls the raw one, so both share an interceptor scope and only the outermost records the call. |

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
2. the end of the stream, or `close()` on it (`status=closed` if `message_delta` never arrived);
3. an exception thrown by the observed (outermost) transform: the event's JSON mapping, or `validate()` when
   `responseValidation=true` (`status=error`);
4. an exception that the SDK throws while it reads the stream: an I/O failure, an SSE `error` event such as
   `overloaded_error` (`status=error`, with the exception and `error.type`).

So completion does not depend on the caller closing the stream (`stream().forEach(...)` without
try-with-resources is common). `ping` events are dropped by the SDK and not counted.

I/O failures and SSE `error` events are thrown by the SDK's SSE reader, upstream of the observed transform, which
never sees them. So when `stream()` is called the plugin also swaps the stream that the outermost wrapper maps (its
captured `$this_map`) for a `FailureObservingStreamResponse`: it hands the SDK's elements on, and passes what reading
the next one throws to the stream state before rethrowing it as it is. Only reading is observed: an exception of the
caller's own code that consumes the stream is thrown above it, and does not fail the call.

### Recording a completion event

Completions are recorded from plugin code (a transform, a future callback), not from an intercepted method.
`AsyncCompletionRecorder` replays the sequence of `AsyncContextTraceBlockSimpleAroundInterceptor`:

* If the parent trace is bound to the current thread (the caller iterates the stream on its own request thread),
  `continueAsyncTraceObject` returns that trace. The event is nested in the parent's current call stack. The parent is not
  closed, because `ScopeUtils.isAsyncTraceEndScope` is false for a non-async trace.
* Otherwise (e.g. an OkHttp dispatcher thread completing a future) a new async child trace is created and closed.

## Recorded data

Service types. They use the LLM range (3000–3999), like `OPENAI` (3100/3101): the web server map draws them as LLM
nodes, with the SLOW histogram (5s / 15s / 30s / Slow). 2830/2831 were their prototype codes in the Database range.

| Code | Name | Properties | Used for |
|---|---|---|---|
| 3200 | `ANTHROPIC` | terminal, recordStatistics, includeDestinationId | the request event |
| 3201 | `ANTHROPIC_INTERNAL` | – | stream / async completion event; without recordStatistics, its destination adds no server map statistics |

Annotation keys. Names follow the OpenTelemetry GenAI semantic conventions where one exists, `anthropic.*` otherwise.
The `gen_ai.*` keys and `error.type` (412–427) are shared with the openai-java plugin and defined in commons
`AnnotationKey`; the `anthropic.*` keys (430–431) are in this plugin's `type-provider.yml`. "call" marks what the
request event records when it completes the call (see below).

| Code | Name | Request event | Completion event |
|---|---|---|---|
| 421 | `gen_ai.request.model` | ✓ | ✓ |
| 426 | `gen_ai.request.params` | ✓ `stream, temperature, top_p, top_k (2.x), max_tokens, thinking, tools(count)` | |
| 412 | `gen_ai.provider.name` (`anthropic`) | call | ✓ |
| 413 | `gen_ai.operation.name` (`chat`) | call | ✓ |
| 414 | `gen_ai.request.stream` (`true`, streams only; not shown in the call tree) | call | stream |
| 419 | `gen_ai.status` (`completed` / `closed` / `error`) | call | ✓ |
| 420 | `error.type` (the exception class; not shown in the call tree, which shows the exception) | call | ✓ |
| 431 | `anthropic.stream.events` | | stream |
| 417 | `gen_ai.response.time_to_first_chunk` (seconds, to the first `content_block_delta`) | | stream |
| 418 | `gen_ai.client.operation.duration` (seconds, from the request start) | | ✓ |
| 422 | `gen_ai.response.model` | sync | ✓ |
| 427 | `gen_ai.response.id` | sync | ✓ |
| 425 | `gen_ai.response.finish_reasons` (the `stop_reason`) | sync | ✓ |
| 430 | `anthropic.response.tool_use` (count of `tool_use` blocks) | sync | ✓ |
| 423 / 424 | `gen_ai.usage.input_tokens` / `output_tokens` | sync | ✓ (stream: output tokens once `message_delta` arrived) |
| 415 | `gen_ai.usage.cache_read.input_tokens` (`cache_read_input_tokens`) | sync | ✓ |
| 416 | `gen_ai.usage.cache_write.input_tokens` (`cache_creation_input_tokens`) | sync | ✓ |

940–969 (the `AnnotationKey` sandbox) were the prototype codes of these keys and of the keys they replaced: do not reuse
them.

`gen_ai.usage.input_tokens` is every input token, as the semantic conventions define it and as the openai-java plugin
(`prompt_tokens`) and the SDK's own OpenTelemetry spans report it: the API's `input_tokens` plus
`cache_read_input_tokens` and `cache_creation_input_tokens`, which are also recorded on their own (415, 416). In a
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
| raw-response `createStreaming` | likewise |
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
| raw-response `createStreaming`, parsed and read to its end | completed on `message_stop`, as `createStreaming`; one request event |
| SSE `error` event mid-stream | `status=error` with the `SseException` and `error.type`, when it is thrown; `events=2`; later `close()` is a no-op |

`javap` on anthropic-java-core 2.0.0 – 3.15.0 confirmed that `StreamResponseKt$map$1` has
`final kotlin.jvm.functions.Function1 $transform` and `final StreamResponse $this_map`, and `stream()` reads them on
every call; both service
implementations have a private `clientOptions` field and the intercepted descriptors; every SDK method the plugin
calls resolves with the same descriptor, except `ClientOptions.baseUrl()` (2.2.0+) and
`MessageCreateParams.temperature()/topP()/topK()` (removed in 3.0.0), which are called behind a flag that the first
`NoSuchMethodError` sets.

## Known limitations

* Calling the **raw-response API** directly is traced for `createStreaming` only, not for `create`.
* Completion events are recorded at the moment of completion. The stream/async duration is in
  `gen_ai.client.operation.duration`, not in the event's own elapsed time.
* A stream that the caller abandons before its end without closing the `StreamResponse` is not recorded at all, and
  neither is its call (closing only the `java.util.stream.Stream` returned by `stream()` does not count). An exception
  of the caller's own code that consumes the stream does not fail the call: the stream is `closed` when the caller
  closes it.
* `gen_ai.response.time_to_first_chunk` is taken when the caller's stream pipeline receives the first `content_block_delta`, so it
  includes any delay before the caller starts consuming.
* With the SDK's own OpenTelemetry tracing turned on (3.x, `OpenTelemetryOptions` with a tracer provider), the SDK wraps
  the stream in its own class: only the request event is recorded for streams.
* Before 2.58.0, the destination of a client with an HTTP client other than the SDK's OkHttp one is not recorded.
* The okhttp plugin records its own child event as `OK_HTTP_CLIENT_INTERNAL`: the call enters the client destination
  scope, so the server map does not draw the destination twice. The okhttp plugin still propagates Pinpoint headers to
  the external host, which sends trace headers to a third party.
* Not covered yet: the beta Messages API (`client.beta().messages()`, `BetaMessage`) and its tool runner, token
  counting, Message Batches, async streaming (`AsyncStreamResponse`) and the async raw-response `createStreaming`,
  opt-in content capture.
