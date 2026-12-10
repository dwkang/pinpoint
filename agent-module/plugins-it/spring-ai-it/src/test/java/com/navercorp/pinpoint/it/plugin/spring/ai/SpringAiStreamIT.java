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
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;

import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.annotation;
import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.anyAnnotationValue;
import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.event;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Streams of the Spring AI 2.x chat models: the spring-ai plugin records none, the SDK plugins record each call once,
 * on the request event and on the event that the end of the stream records. Anthropic opens its stream on a
 * boundedElastic thread, to which the reactor plugin carries the trace, as it does in an application.
 */
@PluginForkedTest
@PinpointAgent(AgentPath.PATH)
@JvmVersion(17)
@ImportPlugin({"com.navercorp.pinpoint:pinpoint-spring-ai-plugin", "com.navercorp.pinpoint:pinpoint-openai-java-plugin",
        "com.navercorp.pinpoint:pinpoint-anthropic-java-plugin", "com.navercorp.pinpoint:pinpoint-okhttp-plugin",
        "com.navercorp.pinpoint:pinpoint-reactor-plugin"})
// Jackson 3, which Spring AI 2.x uses, needs jackson-annotations 2.21: without the Spring Boot BOM of an application,
// the 2.18 / 2.19 of the SDKs would be resolved.
@Dependency({"org.springframework.ai:spring-ai-openai:[2.0.2]", "org.springframework.ai:spring-ai-anthropic:[2.0.2]",
        "com.fasterxml.jackson.core:jackson-annotations:[2.21]", PluginITConstants.VERSION})
public class SpringAiStreamIT {
    private static final String[] NOT_LLM = {"ASYNC", "REACTOR", "REACTOR_SCHEDULER", "OK_HTTP_CLIENT_INTERNAL"};

    private static final String PROVIDER_NAME = "gen_ai.provider.name";
    private static final String OPERATION_NAME = "gen_ai.operation.name";
    private static final String REQUEST_MODEL = "gen_ai.request.model";
    private static final String REQUEST_PARAMS = "gen_ai.request.params";
    private static final String REQUEST_STREAM = "gen_ai.request.stream";
    private static final String RESPONSE_MODEL = "gen_ai.response.model";
    private static final String RESPONSE_ID = "gen_ai.response.id";
    private static final String INPUT_TOKENS = "gen_ai.usage.input_tokens";
    private static final String OUTPUT_TOKENS = "gen_ai.usage.output_tokens";
    private static final String CACHE_READ_TOKENS = "gen_ai.usage.cache_read.input_tokens";
    private static final String FINISH_REASONS = "gen_ai.response.finish_reasons";
    private static final String TIME_TO_FIRST_CHUNK = "gen_ai.response.time_to_first_chunk";
    private static final String OPERATION_DURATION = "gen_ai.client.operation.duration";
    private static final String STATUS = "gen_ai.status";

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

    /**
     * openai-java records the async createStreaming that Spring AI subscribes to; the stream completes on the usage
     * chunk, which Spring AI asks for by default (include_usage).
     */
    @Test
    public void openAi() throws Exception {
        final OpenAiChatModel model = OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl(server.openAiBaseUrl())
                        .apiKey("it-test-key")
                        .model(OPENAI_MODEL)
                        .temperature(0.2)
                        .maxTokens(256)
                        .maxRetries(0)
                        .build())
                .build();

        final List<ChatResponse> responses = model.stream(new Prompt("Say hello")).collectList().block(Duration.ofSeconds(10));
        assertFalse(responses == null || responses.isEmpty());

        final ExpectedTrace completion = event("OPENAI_INTERNAL", "OpenAI Chat Completion Stream", null, server.hostAndPort(), server.host(),
                annotation(PROVIDER_NAME, "openai"),
                annotation(OPERATION_NAME, "chat"),
                annotation(REQUEST_MODEL, OPENAI_MODEL),
                annotation(REQUEST_STREAM, true),
                annotation(STATUS, "completed"),
                annotation("openai.stream.chunks", MockLlmServer.COMPLETION_STREAM_CHUNKS),
                annotation(TIME_TO_FIRST_CHUNK, anyAnnotationValue()),
                annotation(OPERATION_DURATION, anyAnnotationValue()),
                annotation(RESPONSE_MODEL, OPENAI_MODEL + MockLlmServer.OPENAI_RESPONSE_SUFFIX),
                annotation(RESPONSE_ID, MockLlmServer.COMPLETION_STREAM_ID),
                annotation(FINISH_REASONS, "stop"),
                annotation(INPUT_TOKENS, 210L),
                annotation(OUTPUT_TOKENS, 37L));
        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.awaitTrace(completion, 20, 5000);
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("OPENAI", sdkMethod("com.openai.services.async.chat.ChatCompletionServiceAsyncImpl",
                        "com.openai.models.chat.completions.ChatCompletionCreateParams", "com.openai.core.RequestOptions"),
                null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, OPENAI_MODEL),
                annotation(REQUEST_PARAMS, "stream=true, temperature=0.2, max_tokens=256, include_usage=true")));
        verifier.verifyDiscreteTrace(completion);
        // nothing else: no event of the spring-ai plugin, and no second record of the call
        verifier.ignoreServiceType(NOT_LLM);
        verifier.verifyTraceCount(0);
    }

    /**
     * anthropic-java records the createStreaming of the raw-response API that Spring AI calls on a boundedElastic
     * thread; the stream completes on message_stop.
     */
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

        final List<ChatResponse> responses = model.stream(new Prompt("Say hello")).collectList().block(Duration.ofSeconds(10));
        assertFalse(responses == null || responses.isEmpty());

        final ExpectedTrace completion = event("ANTHROPIC_INTERNAL", "Anthropic Messages Stream", null, server.hostAndPort(), server.host(),
                annotation(PROVIDER_NAME, "anthropic"),
                annotation(OPERATION_NAME, "chat"),
                annotation(REQUEST_MODEL, ANTHROPIC_MODEL),
                annotation(REQUEST_STREAM, true),
                annotation(STATUS, "completed"),
                annotation("anthropic.stream.events", MockLlmServer.MESSAGE_STREAM_EVENTS),
                annotation(TIME_TO_FIRST_CHUNK, anyAnnotationValue()),
                annotation(OPERATION_DURATION, anyAnnotationValue()),
                annotation(RESPONSE_MODEL, ANTHROPIC_MODEL + MockLlmServer.ANTHROPIC_RESPONSE_SUFFIX),
                annotation(RESPONSE_ID, MockLlmServer.MESSAGE_STREAM_ID),
                annotation(FINISH_REASONS, "end_turn"),
                // message_start: 210 input + 100 cache read; message_delta: 37 output
                annotation(INPUT_TOKENS, 310L),
                annotation(OUTPUT_TOKENS, 37L),
                annotation(CACHE_READ_TOKENS, 100L));
        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.awaitTrace(completion, 20, 5000);
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("ANTHROPIC", sdkMethod("com.anthropic.services.blocking.MessageServiceImpl$WithRawResponseImpl",
                        "com.anthropic.models.messages.MessageCreateParams", "com.anthropic.core.RequestOptions"),
                null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, ANTHROPIC_MODEL),
                annotation(REQUEST_PARAMS, "stream=true, max_tokens=256")));
        verifier.verifyDiscreteTrace(completion);
        verifier.ignoreServiceType(NOT_LLM);
        verifier.verifyTraceCount(0);
    }

    private static Method sdkMethod(String className, String paramsClass, String requestOptionsClass) throws Exception {
        return Class.forName(className).getDeclaredMethod("createStreaming", Class.forName(paramsClass), Class.forName(requestOptionsClass));
    }
}
