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

import com.navercorp.pinpoint.bootstrap.plugin.test.ExpectedTrace;
import com.navercorp.pinpoint.bootstrap.plugin.test.PluginTestVerifier;
import com.navercorp.pinpoint.bootstrap.plugin.test.PluginTestVerifierHolder;
import com.navercorp.pinpoint.it.plugin.utils.AgentPath;
import com.navercorp.pinpoint.it.plugin.utils.PluginITConstants;
import com.navercorp.pinpoint.test.plugin.api.Dependency;
import com.navercorp.pinpoint.test.plugin.api.ImportPlugin;
import com.navercorp.pinpoint.test.plugin.api.JvmVersion;
import com.navercorp.pinpoint.test.plugin.api.PinpointAgent;
import com.navercorp.pinpoint.test.plugin.api.PluginForkedTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.tool.method.MethodToolCallback;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.annotation;
import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.anyAnnotationValue;
import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.event;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Runs the chat models of Spring AI 2.x against a local mock server, with the SDK plugins and the okhttp plugin
 * deployed beside this one: the call is recorded once, on the chat model's event, and the SDK's HTTP request stays in
 * the call tree without a server map link.
 */
@PluginForkedTest
@PinpointAgent(AgentPath.PATH)
@JvmVersion(17)
@ImportPlugin({"com.navercorp.pinpoint:pinpoint-spring-ai-plugin", "com.navercorp.pinpoint:pinpoint-openai-java-plugin",
        "com.navercorp.pinpoint:pinpoint-anthropic-java-plugin", "com.navercorp.pinpoint:pinpoint-okhttp-plugin"})
// Jackson 3, which Spring AI 2.x uses, needs jackson-annotations 2.21: without the Spring Boot BOM of an application,
// the 2.18 / 2.19 of the SDKs would be resolved.
@Dependency({"org.springframework.ai:spring-ai-openai:[2.0.2]", "org.springframework.ai:spring-ai-anthropic:[2.0.2]",
        "com.fasterxml.jackson.core:jackson-annotations:[2.21]", PluginITConstants.VERSION})
public class SpringAiIT {
    private static final String OK_HTTP_CLIENT_INTERNAL = "OK_HTTP_CLIENT_INTERNAL";
    private static final String SPRING_AI_TOOL = "SPRING_AI_TOOL";
    private static final String TOOL_NAME = "spring_ai.tool.name";

    private static final String PROVIDER_NAME = "gen_ai.provider.name";
    private static final String OPERATION_NAME = "gen_ai.operation.name";
    private static final String REQUEST_MODEL = "gen_ai.request.model";
    private static final String REQUEST_PARAMS = "gen_ai.request.params";
    private static final String RESPONSE_MODEL = "gen_ai.response.model";
    private static final String RESPONSE_ID = "gen_ai.response.id";
    private static final String INPUT_TOKENS = "gen_ai.usage.input_tokens";
    private static final String OUTPUT_TOKENS = "gen_ai.usage.output_tokens";
    private static final String CACHE_READ_TOKENS = "gen_ai.usage.cache_read.input_tokens";
    private static final String CACHE_WRITE_TOKENS = "gen_ai.usage.cache_write.input_tokens";
    private static final String FINISH_REASONS = "gen_ai.response.finish_reasons";
    private static final String STATUS = "gen_ai.status";
    private static final String ERROR_TYPE = "error.type";
    private static final String EXCEPTION_CHAIN_ID = "ExceptionChainId";

    private static final String OPENAI_MODEL = "gpt-4o-mini";
    private static final String ANTHROPIC_MODEL = "claude-sonnet-4-5";

    private static MockLlmServer server;

    @BeforeAll
    public static void beforeAll() throws Exception {
        server = MockLlmServer.start();
    }

    @AfterAll
    public static void afterAll() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    public void openAi() throws Exception {
        final ChatResponse response = openAiModel(OPENAI_MODEL).call(new Prompt("What is the weather in Seoul?"));
        assertEquals(MockLlmServer.COMPLETION_ID, response.getMetadata().getId());

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(httpRequest(server.openAiBaseUrl() + "/chat/completions", 200));
        verifier.ignoreServiceType(OK_HTTP_CLIENT_INTERNAL);
        // the only event left: the openai-java plugin records nothing for the raw-response API that Spring AI uses
        verifier.verifyTrace(event("OPENAI", internalCall(OpenAiChatModel.class), null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, OPENAI_MODEL),
                annotation(REQUEST_PARAMS, "stream=false, temperature=0.2, max_tokens=256"),
                annotation(PROVIDER_NAME, "openai"),
                annotation(OPERATION_NAME, "chat"),
                annotation(STATUS, "completed"),
                annotation(RESPONSE_MODEL, OPENAI_MODEL + MockLlmServer.OPENAI_RESPONSE_SUFFIX),
                annotation(RESPONSE_ID, MockLlmServer.COMPLETION_ID),
                annotation(INPUT_TOKENS, 321L),
                annotation(OUTPUT_TOKENS, 45L),
                annotation(CACHE_READ_TOKENS, 128L),
                annotation(FINISH_REASONS, "tool_calls")));
        verifier.verifyTraceCount(0);
    }

    @Test
    public void openAiError() throws Exception {
        final OpenAiChatModel model = openAiModel(MockLlmServer.MODEL_RATE_LIMITED);
        final RuntimeException error = assertThrows(RuntimeException.class, () -> model.call(new Prompt("Hello")));

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(httpRequest(server.openAiBaseUrl() + "/chat/completions", 429));
        verifier.ignoreServiceType(OK_HTTP_CLIENT_INTERNAL);
        verifier.verifyTrace(event("OPENAI", internalCall(OpenAiChatModel.class), error, null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, MockLlmServer.MODEL_RATE_LIMITED),
                annotation(REQUEST_PARAMS, "stream=false, temperature=0.2, max_tokens=256"),
                annotation(PROVIDER_NAME, "openai"),
                annotation(OPERATION_NAME, "chat"),
                annotation(STATUS, "error"),
                annotation(ERROR_TYPE, error.getClass().getName()),
                // added by the agent's exception trace (profiler.exceptiontrace.enable=true in the default profile)
                annotation(EXCEPTION_CHAIN_ID, anyAnnotationValue())));
        verifier.verifyTraceCount(0);
    }

    @Test
    public void anthropic() throws Exception {
        final AnthropicChatModel model = AnthropicChatModel.builder()
                .options(AnthropicChatOptions.builder()
                        .baseUrl(server.baseUrl())
                        .apiKey("it-test-key")
                        .model(ANTHROPIC_MODEL)
                        .maxTokens(256)
                        .maxRetries(0)
                        .build())
                .build();

        final ChatResponse response = model.call(new Prompt("What is the weather in Seoul?"));
        assertEquals(MockLlmServer.MESSAGE_ID, response.getMetadata().getId());

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(httpRequest(server.baseUrl() + "/v1/messages", 200));
        verifier.ignoreServiceType(OK_HTTP_CLIENT_INTERNAL);
        verifier.verifyTrace(event("ANTHROPIC", internalCall(AnthropicChatModel.class), null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, ANTHROPIC_MODEL),
                annotation(REQUEST_PARAMS, "stream=false, max_tokens=256"),
                annotation(PROVIDER_NAME, "anthropic"),
                annotation(OPERATION_NAME, "chat"),
                annotation(STATUS, "completed"),
                annotation(RESPONSE_MODEL, ANTHROPIC_MODEL + MockLlmServer.ANTHROPIC_RESPONSE_SUFFIX),
                annotation(RESPONSE_ID, MockLlmServer.MESSAGE_ID),
                // input_tokens 321, which leaves out the cache reads (128) and writes (64)
                annotation(INPUT_TOKENS, 321L + 128L + 64L),
                annotation(OUTPUT_TOKENS, 45L),
                annotation(CACHE_READ_TOKENS, 128L),
                annotation(CACHE_WRITE_TOKENS, 64L),
                annotation(FINISH_REASONS, "tool_use")));
        verifier.verifyTraceCount(0);
    }

    /**
     * A tool call is an event of the call tree with the tool's name, once: call(String) delegates to the call with a
     * ToolContext, which the ToolCallingManager calls.
     */
    @Test
    public void tools() throws Exception {
        final ToolCallback weather = tool(ToolCallbacks.from(new WeatherTools()), "getWeather");
        final ToolCallback time = FunctionToolCallback.builder("get_time", (TimeRequest request) -> "12:00 in " + request.zone())
                .description("The time in a zone")
                .inputType(TimeRequest.class)
                .build();

        weather.call("{\"city\":\"Seoul\"}");
        time.call("{\"zone\":\"Asia/Seoul\"}", new ToolContext(Map.of()));

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyTrace(event(SPRING_AI_TOOL, toolCall(MethodToolCallback.class), annotation(TOOL_NAME, "getWeather")));
        verifier.verifyTrace(event(SPRING_AI_TOOL, toolCall(FunctionToolCallback.class), annotation(TOOL_NAME, "get_time")));
        verifier.verifyTraceCount(0);
    }

    @Test
    public void toolError() throws Exception {
        final ToolCallback failing = tool(ToolCallbacks.from(new WeatherTools()), "failingTool");
        final ToolExecutionException error = assertThrows(ToolExecutionException.class, () -> failing.call("{\"city\":\"Seoul\"}"));

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyTrace(event(SPRING_AI_TOOL, toolCall(MethodToolCallback.class), error,
                annotation(TOOL_NAME, "failingTool"),
                annotation(EXCEPTION_CHAIN_ID, anyAnnotationValue())));
        verifier.verifyTraceCount(0);
    }

    public static class WeatherTools {
        @Tool(description = "The weather in a city")
        public String getWeather(String city) {
            return "sunny in " + city;
        }

        @Tool(description = "A tool that fails")
        public String failingTool(String city) {
            throw new IllegalStateException("Tool failed (simulated)");
        }
    }

    public record TimeRequest(String zone) {
    }

    private static ToolCallback tool(ToolCallback[] callbacks, String name) {
        return Arrays.stream(callbacks)
                .filter(callback -> name.equals(callback.getToolDefinition().name()))
                .findFirst()
                .orElseThrow();
    }

    private static Method toolCall(Class<?> callbackClass) throws Exception {
        return callbackClass.getDeclaredMethod("call", String.class, ToolContext.class);
    }

    private static OpenAiChatModel openAiModel(String model) {
        return OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl(server.openAiBaseUrl())
                        .apiKey("it-test-key")
                        .model(model)
                        .temperature(0.2)
                        .maxTokens(256)
                        .maxRetries(0)
                        .build())
                .build();
    }

    private static Method internalCall(Class<?> chatModel) throws Exception {
        return chatModel.getDeclaredMethod("internalCall", Prompt.class, ChatResponse.class);
    }

    private static ExpectedTrace httpRequest(String url, int status) throws Exception {
        // OK_HTTP_CLIENT would add the endpoint to the server map again, as an UNKNOWN node beside the LLM node
        return event(OK_HTTP_CLIENT_INTERNAL,
                Class.forName("okhttp3.internal.http.BridgeInterceptor").getDeclaredMethod("intercept", Class.forName("okhttp3.Interceptor$Chain")),
                null, null, server.hostAndPort(),
                annotation("http.url", url),
                annotation("http.status.code", status));
    }
}
