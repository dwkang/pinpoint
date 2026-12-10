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
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.mistralai.MistralAiChatModel;
import org.springframework.ai.mistralai.MistralAiChatOptions;
import org.springframework.ai.mistralai.api.MistralAiApi;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.annotation;
import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.event;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The chat models of the providers without an SDK plugin, which send with an {@code *Api} class of Spring AI over a
 * RestClient: each call is one event of the generic LLM type, with the host of the base URL that the Api took. The HTTP
 * client under the RestClient records its request without a server map link, the JDK HttpClient on another thread too.
 */
@PluginForkedTest
@PinpointAgent(AgentPath.PATH)
@JvmVersion(17)
@ImportPlugin({"com.navercorp.pinpoint:pinpoint-spring-ai-plugin", "com.navercorp.pinpoint:pinpoint-jdk-httpclient-plugin",
        "com.navercorp.pinpoint:pinpoint-httpclient5-plugin"})
// Jackson 3, which Spring AI 2.x uses, needs jackson-annotations 2.21: without the Spring Boot BOM of an application,
// an older one would be resolved.
@Dependency({"org.springframework.ai:spring-ai-ollama:[2.0.2]", "org.springframework.ai:spring-ai-mistral-ai:[2.0.2]",
        "org.springframework.ai:spring-ai-deepseek:[2.0.2]", "org.apache.httpcomponents.client5:httpclient5:[5.5.2]",
        "com.fasterxml.jackson.core:jackson-annotations:[2.21]", PluginITConstants.VERSION})
public class SpringAiRestClientIT {
    private static final String[] NOT_LLM = {"ASYNC", "JDK_HTTP_CLIENT_INTERNAL", "HTTP_CLIENT_5_INTERNAL"};

    private static final String PROVIDER_NAME = "gen_ai.provider.name";
    private static final String OPERATION_NAME = "gen_ai.operation.name";
    private static final String REQUEST_MODEL = "gen_ai.request.model";
    private static final String REQUEST_PARAMS = "gen_ai.request.params";
    private static final String RESPONSE_MODEL = "gen_ai.response.model";
    private static final String RESPONSE_ID = "gen_ai.response.id";
    private static final String INPUT_TOKENS = "gen_ai.usage.input_tokens";
    private static final String OUTPUT_TOKENS = "gen_ai.usage.output_tokens";
    private static final String FINISH_REASONS = "gen_ai.response.finish_reasons";
    private static final String STATUS = "gen_ai.status";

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
    public void ollamaOverJdkHttpClient() throws Exception {
        final OllamaChatModel model = OllamaChatModel.builder()
                .ollamaApi(OllamaApi.builder()
                        .baseUrl(server.baseUrl())
                        .restClientBuilder(RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()))
                        .build())
                .options(OllamaChatOptions.builder().model("llama3.2").temperature(0.2).build())
                .build();

        final ChatResponse response = model.call(new Prompt("Say hello"));
        assertEquals("Hello", response.getResult().getOutput().getText());

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("LLM", internalCall(OllamaChatModel.class), null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, "llama3.2"),
                annotation(REQUEST_PARAMS, "stream=false, temperature=0.2"),
                annotation(PROVIDER_NAME, "ollama"),
                annotation(OPERATION_NAME, "chat"),
                annotation(STATUS, "completed"),
                annotation(RESPONSE_MODEL, "llama3.2"),
                annotation(INPUT_TOKENS, 21L),
                annotation(OUTPUT_TOKENS, 7L),
                annotation(FINISH_REASONS, "stop")));
        // the JDK HttpClient sends on another thread, still without a server map link: no JDK_HTTP_CLIENT event
        verifier.ignoreServiceType(NOT_LLM);
        verifier.verifyTraceCount(0);
    }

    @Test
    public void mistralOverHttpClient5() throws Exception {
        final MistralAiChatModel model = MistralAiChatModel.builder()
                .mistralAiApi(MistralAiApi.builder()
                        .baseUrl(server.baseUrl())
                        .apiKey("it-test-key")
                        .restClientBuilder(RestClient.builder().requestFactory(new HttpComponentsClientHttpRequestFactory()))
                        .build())
                .options(MistralAiChatOptions.builder().model("mistral-small-latest").temperature(0.2).build())
                .build();

        model.call(new Prompt("What is the weather in Seoul?"));

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("LLM", internalCall(MistralAiChatModel.class), null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, "mistral-small-latest"),
                // top_p: a default of MistralAiChatOptions
                annotation(REQUEST_PARAMS, "stream=false, temperature=0.2, top_p=1.0"),
                annotation(PROVIDER_NAME, "mistral_ai"),
                annotation(OPERATION_NAME, "chat"),
                annotation(STATUS, "completed"),
                annotation(RESPONSE_MODEL, "mistral-small-latest" + MockLlmServer.OPENAI_RESPONSE_SUFFIX),
                annotation(RESPONSE_ID, MockLlmServer.COMPLETION_ID),
                annotation(INPUT_TOKENS, 321L),
                annotation(OUTPUT_TOKENS, 45L),
                annotation(FINISH_REASONS, "tool_calls")));
        // no HTTP_CLIENT_5 event
        verifier.ignoreServiceType(NOT_LLM);
        verifier.verifyTraceCount(0);
    }

    @Test
    public void deepSeek() throws Exception {
        final DeepSeekChatModel model = DeepSeekChatModel.builder()
                .deepSeekApi(DeepSeekApi.builder()
                        .baseUrl(server.baseUrl())
                        .apiKey("it-test-key")
                        .restClientBuilder(RestClient.builder().requestFactory(new JdkClientHttpRequestFactory()))
                        .build())
                .options(DeepSeekChatOptions.builder().model("deepseek-chat").temperature(0.2).build())
                .build();

        model.call(new Prompt("What is the weather in Seoul?"));

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("LLM", internalCall(DeepSeekChatModel.class), null, server.hostAndPort(), server.host(),
                annotation(REQUEST_MODEL, "deepseek-chat"),
                annotation(REQUEST_PARAMS, "stream=false, temperature=0.2"),
                annotation(PROVIDER_NAME, "deepseek"),
                annotation(OPERATION_NAME, "chat"),
                annotation(STATUS, "completed"),
                annotation(RESPONSE_MODEL, "deepseek-chat" + MockLlmServer.OPENAI_RESPONSE_SUFFIX),
                annotation(RESPONSE_ID, MockLlmServer.COMPLETION_ID),
                annotation(INPUT_TOKENS, 321L),
                annotation(OUTPUT_TOKENS, 45L),
                annotation(FINISH_REASONS, "tool_calls")));
        verifier.ignoreServiceType(NOT_LLM);
        verifier.verifyTraceCount(0);
    }

    /**
     * Outside a call that records the destination, the JDK HttpClient keeps its server map link.
     */
    @Test
    public void jdkHttpClientOutsideAnLlmCall() throws Exception {
        final HttpRequest request = HttpRequest.newBuilder(URI.create(server.baseUrl() + "/api/chat"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"model\":\"llama3.2\"}"))
                .build();
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("JDK_HTTP_CLIENT",
                Class.forName("jdk.internal.net.http.MultiExchange").getDeclaredMethod("responseAsyncImpl"),
                null, null, server.hostAndPort(),
                annotation("http.url", server.baseUrl() + "/api/chat"),
                annotation("http.entity", "ContentLength: 20")));
    }

    private static Method internalCall(Class<?> chatModel) throws Exception {
        return chatModel.getDeclaredMethod("internalCall", Prompt.class, ChatResponse.class);
    }
}
