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

package com.navercorp.pinpoint.it.plugin.spring.ai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Answers the chat requests of the OpenAI and Anthropic SDKs with fixed JSON, on the loopback address.
 */
public class MockLlmServer implements HttpHandler, AutoCloseable {
    static final String MODEL_RATE_LIMITED = "fail-model";
    static final String OPENAI_RESPONSE_SUFFIX = "-2024-07-18";
    static final String ANTHROPIC_RESPONSE_SUFFIX = "-20250929";
    static final String COMPLETION_ID = "chatcmpl-it-sync";
    static final String MESSAGE_ID = "msg_it_sync";
    static final String COMPLETION_STREAM_ID = "chatcmpl-it-stream";
    static final String MESSAGE_STREAM_ID = "msg_it_stream";
    /** role, "Hello", " world", finish_reason stop, and the usage chunk, which Spring AI asks for (include_usage) */
    static final int COMPLETION_STREAM_CHUNKS = 5;
    /** message_start, content_block_start, two text deltas, content_block_stop, message_delta, message_stop */
    static final int MESSAGE_STREAM_EVENTS = 7;

    private static final Pattern MODEL = Pattern.compile("\"model\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern STREAM = Pattern.compile("\"stream\"\\s*:\\s*true");
    private static final Pattern INCLUDE_USAGE = Pattern.compile("\"include_usage\"\\s*:\\s*true");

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

    public String host() {
        return server.getAddress().getAddress().getHostAddress();
    }

    public String hostAndPort() {
        return host() + ":" + server.getAddress().getPort();
    }

    /**
     * Anthropic's base URL, to which the SDK adds /v1/messages.
     */
    public String baseUrl() {
        return "http://" + hostAndPort();
    }

    /**
     * OpenAI's base URL, to which the SDK adds /chat/completions.
     */
    public String openAiBaseUrl() {
        return baseUrl() + "/v1";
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
                send(exchange, 200, completion(model));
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

    private static String completion(String model) {
        return "{\"id\":\"" + COMPLETION_ID + "\",\"object\":\"chat.completion\",\"created\":1764460800,"
                + "\"model\":\"" + model + OPENAI_RESPONSE_SUFFIX + "\",\"system_fingerprint\":\"fp_it\","
                + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":null,\"refusal\":null,"
                + "\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"get_weather\","
                + "\"arguments\":\"{\\\"city\\\":\\\"Seoul\\\"}\"}}]},\"logprobs\":null,\"finish_reason\":\"tool_calls\"}],"
                + "\"usage\":{\"prompt_tokens\":321,\"completion_tokens\":45,\"total_tokens\":366,"
                + "\"prompt_tokens_details\":{\"cached_tokens\":128,\"audio_tokens\":0}}}";
    }

    private static String message(String model) {
        return "{\"id\":\"" + MESSAGE_ID + "\",\"type\":\"message\",\"role\":\"assistant\","
                + "\"model\":\"" + model + ANTHROPIC_RESPONSE_SUFFIX + "\",\"content\":["
                + "{\"type\":\"text\",\"text\":\"Let me check.\",\"citations\":null},"
                + "{\"type\":\"tool_use\",\"id\":\"toolu_it_1\",\"name\":\"get_weather\",\"input\":{\"city\":\"Seoul\"}}"
                + "],\"stop_reason\":\"tool_use\",\"stop_sequence\":null,\"usage\":{\"input_tokens\":321,"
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
            events.add("data: {\"id\":\"" + COMPLETION_STREAM_ID + "\",\"object\":\"chat.completion.chunk\",\"created\":1764460800,"
                    + "\"model\":\"" + model + OPENAI_RESPONSE_SUFFIX + "\",\"choices\":[],"
                    + "\"usage\":{\"prompt_tokens\":210,\"completion_tokens\":37,\"total_tokens\":247}}\n\n");
        }
        events.add("data: [DONE]\n\n");
        return events;
    }

    private static String chunk(String model, String delta, String finishReason) {
        final String reason = finishReason == null ? "null" : "\"" + finishReason + "\"";
        return "{\"id\":\"" + COMPLETION_STREAM_ID + "\",\"object\":\"chat.completion.chunk\",\"created\":1764460800,"
                + "\"model\":\"" + model + OPENAI_RESPONSE_SUFFIX + "\",\"system_fingerprint\":\"fp_it\","
                + "\"choices\":[{\"index\":0,\"delta\":" + delta + ",\"logprobs\":null,\"finish_reason\":" + reason + "}]}";
    }

    private static List<String> messageStream(String model) {
        return List.of(
                event("message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"" + MESSAGE_STREAM_ID + "\","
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
}
