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

import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.HttpHost;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.mistralai.MistralAiChatModel;
import org.springframework.ai.mistralai.MistralAiChatOptions;
import org.springframework.ai.mistralai.api.MistralAiApi;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.ReactorClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.http.HttpClient;

/**
 * The chat models of the testweb, built as an application builds them without Spring AI's auto-configuration.
 * <p>
 * Every model sends to the embedded {@link MockLlmServer}: no API key is needed and nothing leaves the machine. Except
 * Ollama, the clients take the mock as their HTTP proxy, so the provider's host in the base URL is the destination
 * that Pinpoint records. The models of Ollama, Mistral AI and DeepSeek send with the RestClient of their {@code *Api}
 * class, each over another HTTP client: Reactor Netty, the JDK HttpClient and Apache HttpClient 5.
 */
@Configuration
public class SpringAiTestwebConfiguration {
    static final String OPENAI_MODEL = "gpt-4o-mini";
    static final String ANTHROPIC_MODEL = "claude-sonnet-4-5";
    static final String OLLAMA_MODEL = "llama3.2";
    static final String MISTRAL_AI_MODEL = "mistral-small-latest";
    static final String DEEPSEEK_MODEL = "deepseek-chat";

    private static final String API_KEY = "testweb-key";

    @Bean(destroyMethod = "close")
    public MockLlmServer mockLlmServer() throws IOException {
        return MockLlmServer.start();
    }

    /**
     * Spring AI builds the SDK clients from the options: the blocking one for calls, the async one for streams.
     */
    @Bean
    public OpenAiChatModel openAiChatModel(MockLlmServer server) {
        return OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl("http://api.openai.com/v1")
                        .apiKey(API_KEY)
                        .proxy(server.proxy())
                        .maxRetries(0)
                        .model(OPENAI_MODEL)
                        .build())
                .build();
    }

    /**
     * Without an async client of the application, Spring AI streams with the raw-response API of the blocking client,
     * on a boundedElastic thread.
     */
    @Bean
    public AnthropicChatModel anthropicChatModel(MockLlmServer server) {
        return AnthropicChatModel.builder()
                .options(AnthropicChatOptions.builder()
                        .baseUrl("http://api.anthropic.com")
                        .apiKey(API_KEY)
                        .proxy(server.proxy())
                        .maxRetries(0)
                        .model(ANTHROPIC_MODEL)
                        .maxTokens(256)
                        .build())
                .build();
    }

    /**
     * Over Reactor Netty, sent to the mock directly: Reactor Netty would tunnel through an HTTP proxy (CONNECT), which
     * the mock does not serve. The destination is the mock's address.
     */
    @Bean
    public OllamaChatModel ollamaChatModel(MockLlmServer server) {
        final ReactorClientHttpRequestFactory requestFactory =
                new ReactorClientHttpRequestFactory(reactor.netty.http.client.HttpClient.create());
        return OllamaChatModel.builder()
                .ollamaApi(OllamaApi.builder()
                        .baseUrl(server.baseUrl())
                        .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                        .build())
                .options(OllamaChatOptions.builder().model(OLLAMA_MODEL).build())
                .build();
    }

    @Bean
    public MistralAiChatModel mistralAiChatModel(MockLlmServer server) {
        final HttpClient httpClient = HttpClient.newBuilder()
                .proxy(ProxySelector.of(server.address()))
                .build();
        return MistralAiChatModel.builder()
                .mistralAiApi(MistralAiApi.builder()
                        .baseUrl("http://api.mistral.ai")
                        .apiKey(API_KEY)
                        .restClientBuilder(RestClient.builder().requestFactory(new JdkClientHttpRequestFactory(httpClient)))
                        .build())
                .options(MistralAiChatOptions.builder().model(MISTRAL_AI_MODEL).build())
                .build();
    }

    @Bean
    public DeepSeekChatModel deepSeekChatModel(MockLlmServer server) {
        final InetSocketAddress proxy = server.address();
        final CloseableHttpClient httpClient = HttpClients.custom()
                .setProxy(new HttpHost("http", proxy.getAddress().getHostAddress(), proxy.getPort()))
                .build();
        return DeepSeekChatModel.builder()
                .deepSeekApi(DeepSeekApi.builder()
                        .baseUrl("http://api.deepseek.com")
                        .apiKey(API_KEY)
                        .restClientBuilder(RestClient.builder().requestFactory(new HttpComponentsClientHttpRequestFactory(httpClient)))
                        .build())
                .options(DeepSeekChatOptions.builder().model(DEEPSEEK_MODEL).build())
                .build();
    }
}
