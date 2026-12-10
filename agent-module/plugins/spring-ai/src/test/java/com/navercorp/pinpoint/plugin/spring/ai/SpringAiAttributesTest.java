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

package com.navercorp.pinpoint.plugin.spring.ai;

import com.navercorp.pinpoint.bootstrap.context.SpanEventRecorder;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

public class SpringAiAttributesTest {

    @Test
    public void openAiResponse() {
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        SpringAiAttributes.recordResponse(recorder, response("TOOL_CALLS", new DefaultUsage(321, 45, 366, null, 128L, null)), false);

        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_RESPONSE_MODEL, "gpt-4o-mini-2024-07-18");
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_RESPONSE_ID, "chatcmpl-1");
        // OpenAI's prompt_tokens counts the cached tokens already
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS, 321L);
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS, 45L);
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS, 128L);
        verify(recorder, never()).recordAttribute(eq(AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS), anyLong());
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS, "tool_calls");
    }

    @Test
    public void anthropicInputTokensAddTheCache() {
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        SpringAiAttributes.recordResponse(recorder, response("end_turn", new DefaultUsage(321, 45, 366, null, 128L, 64L)), true);

        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS, 321L + 128L + 64L);
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS, 128L);
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS, 64L);
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS, "end_turn");
    }

    @Test
    public void responseWithoutUsage() {
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        SpringAiAttributes.recordResponse(recorder, response("STOP", new EmptyUsage()), false);

        verify(recorder, never()).recordAttribute(eq(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS), anyLong());
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS, "stop");
    }

    @Test
    public void request() {
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);
        final ChatOptions options = ChatOptions.builder().model("gpt-4o-mini").temperature(0.2).maxTokens(256).build();

        SpringAiAttributes.recordRequest(recorder, new Prompt("Hello", options));

        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_REQUEST_MODEL, "gpt-4o-mini");
        verify(recorder).recordAttribute(AnnotationKey.GEN_AI_REQUEST_PARAMS, "stream=false, temperature=0.2, max_tokens=256");
    }

    @Test
    public void destinationOfTheSdkClient() {
        final URI uri = SpringAiAttributes.baseUri(new FakeChatModel("https://my-resource.openai.azure.com:8443/openai/v1"), "openAiClient");
        final SpanEventRecorder recorder = mock(SpanEventRecorder.class);

        SpringAiAttributes.recordDestination(recorder, uri);

        verify(recorder).recordEndPoint("my-resource.openai.azure.com:8443");
        verify(recorder).recordDestinationId("my-resource.openai.azure.com");
        // another layout, or no host: no destination and no exception
        assertNull(SpringAiAttributes.baseUri(new FakeChatModel("https://api.openai.com/v1"), "anthropicClient"));
        assertNull(SpringAiAttributes.baseUri(new FakeChatModel("not a url"), "openAiClient"));
        assertEquals("api.anthropic.com", SpringAiAttributes.baseUri(new FakeChatModel("https://api.anthropic.com"), "openAiClient").getHost());
    }

    /**
     * A model that sends with an {@code *Api} class of Spring AI: the base URL that the Api's constructor took.
     */
    @Test
    public void destinationOfASpringAiApi() {
        final URI uri = SpringAiAttributes.baseUri(new FakeApiChatModel("http://ollama.local:11434"), "chatApi");

        assertEquals("ollama.local", uri.getHost());
        assertEquals(11434, uri.getPort());
        // an Api built from clients: its constructor's first argument is a path, without a host
        assertNull(SpringAiAttributes.baseUri(new FakeApiChatModel("/chat/completions"), "chatApi"));
        assertNull(SpringAiAttributes.baseUri(new FakeApiChatModel(null), "chatApi"));
    }

    private static ChatResponse response(String finishReason, Usage usage) {
        final Generation generation = new Generation(new AssistantMessage("Let me check."),
                ChatGenerationMetadata.builder().finishReason(finishReason).build());
        final ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .id("chatcmpl-1")
                .model("gpt-4o-mini-2024-07-18")
                .usage(usage)
                .build();
        return new ChatResponse(List.of(generation), metadata);
    }

    /**
     * The layout of a Spring AI 2.x chat model and its SDK client: {@code model.<clientField>.clientOptions.baseUrl()}.
     */
    static final class FakeChatModel {
        private final Object openAiClient;

        FakeChatModel(String baseUrl) {
            this.openAiClient = new FakeClient(new FakeClientOptions(baseUrl));
        }
    }

    static final class FakeClient {
        private final FakeClientOptions clientOptions;

        FakeClient(FakeClientOptions clientOptions) {
            this.clientOptions = clientOptions;
        }
    }

    static final class FakeApiChatModel {
        private final FakeApi chatApi = new FakeApi();

        FakeApiChatModel(String baseUrl) {
            chatApi._$PINPOINT$_setSpringAiBaseUrl(baseUrl);
        }
    }

    /**
     * An {@code *Api} class with the field that the plugin adds.
     */
    static final class FakeApi implements SpringAiBaseUrlAccessor {
        private String baseUrl;

        @Override
        public void _$PINPOINT$_setSpringAiBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        @Override
        public String _$PINPOINT$_getSpringAiBaseUrl() {
            return baseUrl;
        }
    }

    public static final class FakeClientOptions {
        private final String baseUrl;

        FakeClientOptions(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String baseUrl() {
            return baseUrl;
        }
    }
}
