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

/**
 * The Spring AI 2.x chat models that this plugin records, and what differs between them.
 */
public enum SpringAiChatModel {
    OPENAI("org.springframework.ai.openai.OpenAiChatModel", "openAiClient", "openai", "OPENAI", false),
    // Anthropic's input_tokens, which Spring AI reports as the prompt tokens, leaves out the prompt cache reads and writes
    ANTHROPIC("org.springframework.ai.anthropic.AnthropicChatModel", "anthropicClient", "anthropic", "ANTHROPIC", true);

    private final String className;
    private final String clientField;
    private final String provider;
    private final String serviceTypeName;
    private final boolean promptTokensWithoutCache;

    SpringAiChatModel(String className, String clientField, String provider, String serviceTypeName, boolean promptTokensWithoutCache) {
        this.className = className;
        this.clientField = clientField;
        this.provider = provider;
        this.serviceTypeName = serviceTypeName;
        this.promptTokensWithoutCache = promptTokensWithoutCache;
    }

    public String className() {
        return className;
    }

    /**
     * The field of the SDK client that sends the model's requests. Spring AI 1.x has none: its models call their own
     * {@code *Api} class.
     */
    public String clientField() {
        return clientField;
    }

    /**
     * gen_ai.provider.name, as the SDK plugin of the provider records it.
     */
    public String provider() {
        return provider;
    }

    /**
     * The service type of the provider's SDK plugin, so that the call is the same server map node as a call made with
     * the SDK itself.
     */
    public String serviceTypeName() {
        return serviceTypeName;
    }

    /**
     * Whether the prompt tokens leave out the cache reads and writes, which gen_ai.usage.input_tokens counts.
     */
    public boolean promptTokensWithoutCache() {
        return promptTokensWithoutCache;
    }
}
