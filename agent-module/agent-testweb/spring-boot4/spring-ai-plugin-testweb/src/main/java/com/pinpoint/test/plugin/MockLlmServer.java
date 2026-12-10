/*
 * Copyright 2026 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.pinpoint.test.plugin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local stand-in for the chat APIs of OpenAI (and of the OpenAI-compatible Mistral AI and DeepSeek), Anthropic and
 * Ollama: no API key, no network access.
 * <p>
 * The response is chosen from the path and the request body:
 * <ul>
 *   <li>the model {@link #MODEL_RATE_LIMITED}: HTTP 429 with the provider's error body;</li>
 *   <li>{@code "stream":true}: the provider's Server-Sent Events, with the usage chunk that Spring AI asks OpenAI for;</li>
 *   <li>OpenAI with tools and no tool result yet: a call of the {@code get_weather} tool; with its result: the answer;</li>
 *   <li>otherwise: a text answer with its usage.</li>
 * </ul>
 * Requests in absolute form are accepted too, so the server is also the HTTP proxy of a client whose base URL names the
 * provider's host: that host stays the destination that Pinpoint records.
 */
public class MockLlmServer implements HttpHandler, AutoCloseable {
    static final String MODEL_RATE_LIMITED = "fail-model";
    static final String TOOL_NAME = "get_weather";

    private static final String OPENAI_RESPONSE_SUFFIX = "-2024-07-18";
    private static final String ANTHROPIC_RESPONSE_SUFFIX = "-20250929";
    /** So that a call takes a visible time on the call tree and the LLM charts. */
    private static final long RESPONSE_DELAY_MILLIS = 100;

    private static final Pattern MODEL = Pattern.compile("\"model\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern STREAM = Pattern.compile("\"stream\"\\s*:\\s*true");
    private static final Pattern INCLUDE_USAGE = Pattern.compile("\"include_usage\"\\s*:\\s*true");
    private static final Pattern TOOLS = Pattern.compile("\"tools\"\\s*:\\s*\\[\\s*\\{");
    private static final Pattern TOOL_RESULT = Pattern.compile("\"role\"\\s*:\\s*\"tool\"");

    private final HttpServer server;
    private final ExecutorService executor;

    private MockLlmServer(HttpServer server, ExecutorService executor) {
        this.server = server;
        this.executor = executor;
    }

    public static MockLlmServer start() throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
            final Thread thread = new Thread(runnable, "mock-llm-server");
            thread.setDaemon(true);
            return thread;
        });
        final MockLlmServer mock = new MockLlmServer(server, executor);
        server.createContext("/", mock);
        server.setExecutor(executor);
        server.start();
        return mock;
    }

    /**
     * The base URL of the server itself, for a client without a proxy.
     */
    public String baseUrl() {
        final InetSocketAddress address = server.getAddress();
        return "http://" + address.getAddress().getHostAddress() + ":" + address.getPort();
    }

    /**
     * Routes the requests of a client for any host to this server.
     */
    public Proxy proxy() {
        return new Proxy(Proxy.Type.HTTP, server.getAddress());
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            final String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            final String path = exchange.getRequestURI().getPath();
            final String model = find(body);
            final boolean stream = STREAM.matcher(body).find();
            sleep(RESPONSE_DELAY_MILLIS);
            if (path.endsWith("/chat/completions")) {
                if (MODEL_RATE_LIMITED.equals(model)) {
                    rateLimited(exchange, "{\"error\":{\"message\":\"Rate limit reached (simulated)\",\"type\":\"requests\","
                            + "\"param\":null,\"code\":\"rate_limit_exceeded\"}}");
                    return;
                }
                if (stream) {
                    sendEvents(exchange, completionStream(model, INCLUDE_USAGE.matcher(body).find()));
                    return;
                }
                if (TOOL_RESULT.matcher(body).find()) {
                    send(exchange, 200, completion(model, "{\"role\":\"assistant\",\"content\":\"It is sunny in Seoul.\"}", "stop"));
                } else if (TOOLS.matcher(body).find()) {
                    send(exchange, 200, completion(model, "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_1\","
                            + "\"type\":\"function\",\"function\":{\"name\":\"" + TOOL_NAME + "\","
                            + "\"arguments\":\"{\\\"city\\\":\\\"Seoul\\\"}\"}}]}", "tool_calls"));
                } else {
                    send(exchange, 200, completion(model, "{\"role\":\"assistant\",\"content\":\"Hello\"}", "stop"));
                }
            } else if (path.endsWith("/v1/messages")) {
                if (MODEL_RATE_LIMITED.equals(model)) {
                    rateLimited(exchange, "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\","
                            + "\"message\":\"Rate limit reached (simulated)\"}}");
                    return;
                }
                if (stream) {
                    sendEvents(exchange, messageStream(model));
                    return;
                }
                send(exchange, 200, message(model));
            } else if (path.endsWith("/api/chat")) {
                send(exchange, 200, ollamaChat(model));
            } else {
                send(exchange, 404, "{\"error\":{\"message\":\"Unknown path " + path + "\"}}");
            }
        } finally {
            exchange.close();
        }
    }

    private static String completion(String model, String message, String finishReason) {
        return "{\"id\":\"chatcmpl-testweb\",\"object\":\"chat.completion\",\"created\":1764460800,"
                + "\"model\":\"" + model + OPENAI_RESPONSE_SUFFIX + "\",\"system_fingerprint\":\"fp_testweb\","
                + "\"choices\":[{\"index\":0,\"message\":" + message + ",\"logprobs\":null,\"finish_reason\":\"" + finishReason + "\"}],"
                + "\"usage\":{\"prompt_tokens\":321,\"completion_tokens\":45,\"total_tokens\":366,"
                + "\"prompt_tokens_details\":{\"cached_tokens\":128,\"audio_tokens\":0}}}";
    }

    private static String message(String model) {
        return "{\"id\":\"msg_testweb\",\"type\":\"message\",\"role\":\"assistant\","
                + "\"model\":\"" + model + ANTHROPIC_RESPONSE_SUFFIX + "\",\"content\":["
                + "{\"type\":\"text\",\"text\":\"Hello\",\"citations\":null}"
                + "],\"stop_reason\":\"end_turn\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":321,"
                + "\"cache_creation_input_tokens\":64,\"cache_read_input_tokens\":128,\"output_tokens\":45,"
                + "\"service_tier\":\"standard\"}}";
    }

    private static String ollamaChat(String model) {
        return "{\"model\":\"" + model + "\",\"created_at\":\"2026-12-10T00:00:00Z\","
                + "\"message\":{\"role\":\"assistant\",\"content\":\"Hello\"},\"done_reason\":\"stop\",\"done\":true,"
                + "\"total_duration\":1000,\"load_duration\":10,\"prompt_eval_count\":21,\"prompt_eval_duration\":100,"
                + "\"eval_count\":7,\"eval_duration\":100}";
    }

    private static List<String> completionStream(String model, boolean includeUsage) {
        final List<String> events = new ArrayList<>(List.of(
                "data: " + chunk(model, "{\"role\":\"assistant\",\"content\":\"\",\"refusal\":null}", null) + "\n\n",
                "data: " + chunk(model, "{\"content\":\"Hello\"}", null) + "\n\n",
                "data: " + chunk(model, "{\"content\":\" world\"}", null) + "\n\n",
                "data: " + chunk(model, "{}", "stop") + "\n\n"));
        if (includeUsage) {
            events.add("data: {\"id\":\"chatcmpl-testweb-stream\",\"object\":\"chat.completion.chunk\",\"created\":1764460800,"
                    + "\"model\":\"" + model + OPENAI_RESPONSE_SUFFIX + "\",\"choices\":[],"
                    + "\"usage\":{\"prompt_tokens\":210,\"completion_tokens\":37,\"total_tokens\":247}}\n\n");
        }
        events.add("data: [DONE]\n\n");
        return events;
    }

    private static String chunk(String model, String delta, String finishReason) {
        final String reason = finishReason == null ? "null" : "\"" + finishReason + "\"";
        return "{\"id\":\"chatcmpl-testweb-stream\",\"object\":\"chat.completion.chunk\",\"created\":1764460800,"
                + "\"model\":\"" + model + OPENAI_RESPONSE_SUFFIX + "\",\"system_fingerprint\":\"fp_testweb\","
                + "\"choices\":[{\"index\":0,\"delta\":" + delta + ",\"logprobs\":null,\"finish_reason\":" + reason + "}]}";
    }

    private static List<String> messageStream(String model) {
        return List.of(
                event("message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_testweb_stream\","
                        + "\"type\":\"message\",\"role\":\"assistant\",\"model\":\"" + model + ANTHROPIC_RESPONSE_SUFFIX + "\","
                        + "\"content\":[],\"stop_reason\":null,\"stop_sequence\":null,\"usage\":{\"input_tokens\":210,"
                        + "\"cache_creation_input_tokens\":0,\"cache_read_input_tokens\":100,\"output_tokens\":1}}}"),
                event("content_block_start", "{\"type\":\"content_block_start\",\"index\":0,"
                        + "\"content_block\":{\"type\":\"text\",\"text\":\"\",\"citations\":null}}"),
                event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,"
                        + "\"delta\":{\"type\":\"text_delta\",\"text\":\"Hello\"}}"),
                event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":0,"
                        + "\"delta\":{\"type\":\"text_delta\",\"text\":\" world\"}}"),
                event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}"),
                event("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\","
                        + "\"stop_sequence\":null},\"usage\":{\"output_tokens\":37}}"),
                event("message_stop", "{\"type\":\"message_stop\"}"));
    }

    private static String event(String name, String data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    private static void sendEvents(HttpExchange exchange, List<String> events) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            for (String event : events) {
                out.write(event.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    private static void rateLimited(HttpExchange exchange, String json) throws IOException {
        exchange.getResponseHeaders().set("x-should-retry", "false");
        send(exchange, 429, json);
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        final byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String find(String body) {
        final Matcher matcher = MODEL.matcher(body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
