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
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.http.client.ReactorClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import reactor.core.publisher.Mono;
import reactor.netty.ByteBufFlux;
import reactor.netty.http.client.HttpClient;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.function.BiPredicate;

import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.annotation;
import static com.navercorp.pinpoint.bootstrap.plugin.test.Expectations.event;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A RestClient on Reactor Netty, as in a WebFlux application: Reactor Netty sends on its event loop, which takes the
 * client destination scope of the caller through the HttpClientHandler, so the request of an LLM call has no server map
 * link, while any other request keeps it.
 */
@PluginForkedTest
@PinpointAgent(AgentPath.PATH)
@JvmVersion(17)
@ImportPlugin({"com.navercorp.pinpoint:pinpoint-spring-ai-plugin", "com.navercorp.pinpoint:pinpoint-reactor-netty-plugin",
        "com.navercorp.pinpoint:pinpoint-reactor-plugin"})
// Jackson 3, which Spring AI 2.x uses, needs jackson-annotations 2.21: without the Spring Boot BOM of an application,
// an older one would be resolved.
@Dependency({"org.springframework.ai:spring-ai-ollama:[2.0.2]", "io.projectreactor.netty:reactor-netty-http:[1.3.9]",
        "com.fasterxml.jackson.core:jackson-annotations:[2.21]", PluginITConstants.VERSION})
public class SpringAiReactorNettyIT {
    private static final String[] NOT_LLM = {"ASYNC", "REACTOR", "REACTOR_SCHEDULER", "REACTOR_NETTY_INTERNAL",
            "REACTOR_NETTY_CLIENT_INTERNAL"};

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
    public void ollamaOverReactorNetty() throws Exception {
        final OllamaChatModel model = OllamaChatModel.builder()
                .ollamaApi(OllamaApi.builder()
                        .baseUrl(server.baseUrl())
                        .restClientBuilder(RestClient.builder().requestFactory(new ReactorClientHttpRequestFactory()))
                        .build())
                .options(OllamaChatOptions.builder().model("llama3.2").temperature(0.2).build())
                .build();

        final ChatResponse response = model.call(new Prompt("Say hello"));
        assertEquals("Hello", response.getResult().getOutput().getText());

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        verifier.verifyDiscreteTrace(event("LLM", internalCall(), null, server.hostAndPort(), server.host(),
                annotation("gen_ai.request.model", "llama3.2"),
                annotation("gen_ai.request.params", "stream=false, temperature=0.2"),
                annotation("gen_ai.provider.name", "ollama"),
                annotation("gen_ai.operation.name", "chat"),
                annotation("gen_ai.status", "completed"),
                annotation("gen_ai.response.model", "llama3.2"),
                annotation("gen_ai.usage.input_tokens", 21L),
                annotation("gen_ai.usage.output_tokens", 7L),
                annotation("gen_ai.response.finish_reasons", "stop")));
        // no REACTOR_NETTY_CLIENT event, though the request is sent on the event loop
        verifier.ignoreServiceType(NOT_LLM);
        verifier.verifyTraceCount(0);
    }

    /**
     * Outside a call that records the destination, Reactor Netty keeps its server map link.
     */
    @Test
    public void reactorNettyOutsideAnLlmCall() throws Exception {
        HttpClient.create()
                .post()
                .uri(server.baseUrl() + "/api/chat")
                .send(ByteBufFlux.fromString(Mono.just("{\"model\":\"llama3.2\"}")))
                .responseContent()
                .aggregate()
                .asString()
                .block(Duration.ofSeconds(10));

        final PluginTestVerifier verifier = PluginTestVerifierHolder.getInstance();
        verifier.printCache();
        final Method send = Class.forName("reactor.netty.http.client.HttpClientOperations")
                .getDeclaredMethod("followRedirectPredicate", BiPredicate.class);
        verifier.verifyDiscreteTrace(event("REACTOR_NETTY_CLIENT", send, null, null, server.hostAndPort(),
                // the reactor-netty plugin records the URL without its scheme
                annotation("http.url", server.hostAndPort() + "/api/chat")));
    }

    private static Method internalCall() throws Exception {
        return OllamaChatModel.class.getDeclaredMethod("internalCall", Prompt.class, ChatResponse.class);
    }
}
