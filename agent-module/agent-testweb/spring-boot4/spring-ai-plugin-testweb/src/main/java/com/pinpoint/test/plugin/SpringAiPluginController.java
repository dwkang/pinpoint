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

import com.pinpoint.test.common.view.ApiLinkPage;
import com.pinpoint.test.common.view.HrefTag;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.mistralai.MistralAiChatModel;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * One request per Spring AI call pattern. An error endpoint lets the exception propagate, so the transaction is marked
 * as failed.
 */
@RestController
public class SpringAiPluginController {
    private static final String PROMPT = "Say hello";
    private static final Duration STREAM_TIMEOUT = Duration.ofSeconds(10);

    private final RequestMappingHandlerMapping handlerMapping;
    private final OpenAiChatModel openAi;
    private final AnthropicChatModel anthropic;
    private final OllamaChatModel ollama;
    private final MistralAiChatModel mistralAi;
    private final DeepSeekChatModel deepSeek;

    public SpringAiPluginController(RequestMappingHandlerMapping handlerMapping, OpenAiChatModel openAi,
                                    AnthropicChatModel anthropic, OllamaChatModel ollama, MistralAiChatModel mistralAi,
                                    DeepSeekChatModel deepSeek) {
        this.handlerMapping = handlerMapping;
        this.openAi = openAi;
        this.anthropic = anthropic;
        this.ollama = ollama;
        this.mistralAi = mistralAi;
        this.deepSeek = deepSeek;
    }

    @GetMapping("/")
    String welcome() {
        final Map<RequestMappingInfo, HandlerMethod> handlerMethods = this.handlerMapping.getHandlerMethods();
        final List<HrefTag> list = new ArrayList<>();
        for (RequestMappingInfo info : handlerMethods.keySet()) {
            for (String path : info.getDirectPaths()) {
                list.add(HrefTag.of(path));
            }
        }
        list.sort(Comparator.comparing(HrefTag::getPath));
        return new ApiLinkPage("spring-ai-plugin-testweb")
                .addHrefTag(list)
                .build();
    }

    @GetMapping("/openai/call")
    public String openAiCall() {
        return call(openAi);
    }

    /** HTTP 429 from the mock: the call is recorded as an error, and the endpoint answers 500. */
    @GetMapping("/openai/call-error")
    public String openAiCallError() {
        final OpenAiChatOptions options = OpenAiChatOptions.builder().model(MockLlmServer.MODEL_RATE_LIMITED).build();
        return openAi.call(new Prompt(PROMPT, options)).getResult().getOutput().getText();
    }

    @GetMapping("/openai/stream")
    public String openAiStream() {
        return stream(openAi);
    }

    /** ChatClient runs the tool loop: a model request that asks for the tool, the tool, and the request that answers. */
    @GetMapping("/openai/tools")
    public String openAiTools() {
        return ChatClient.create(openAi).prompt()
                .user("What is the weather in Seoul?")
                .tools(new WeatherTools())
                .call()
                .content();
    }

    @GetMapping("/anthropic/call")
    public String anthropicCall() {
        return call(anthropic);
    }

    @GetMapping("/anthropic/stream")
    public String anthropicStream() {
        return stream(anthropic);
    }

    @GetMapping("/ollama/call")
    public String ollamaCall() {
        return call(ollama);
    }

    @GetMapping("/mistral-ai/call")
    public String mistralAiCall() {
        return call(mistralAi);
    }

    @GetMapping("/deepseek/call")
    public String deepSeekCall() {
        return call(deepSeek);
    }

    private static String call(ChatModel model) {
        return model.call(new Prompt(PROMPT)).getResult().getOutput().getText();
    }

    private static String stream(ChatModel model) {
        final List<ChatResponse> chunks = model.stream(new Prompt(PROMPT)).collectList().block(STREAM_TIMEOUT);
        final StringBuilder text = new StringBuilder();
        if (chunks != null) {
            for (ChatResponse chunk : chunks) {
                // the usage chunk of OpenAI has no generation
                if (chunk.getResult() != null && chunk.getResult().getOutput().getText() != null) {
                    text.append(chunk.getResult().getOutput().getText());
                }
            }
        }
        return text.toString();
    }
}
