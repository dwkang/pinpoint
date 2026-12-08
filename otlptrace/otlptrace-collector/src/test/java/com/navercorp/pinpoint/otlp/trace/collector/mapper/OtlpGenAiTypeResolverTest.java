/*
 * Copyright 2026 NAVER Corp.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.navercorp.pinpoint.otlp.trace.collector.mapper;

import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeFactory;
import com.navercorp.pinpoint.common.trace.attribute.AttributeValue;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OtlpGenAiTypeResolverTest {

    private static final Map<String, ServiceType> PLUGIN_TYPES = Map.of(
            "OPENAI", ServiceTypeFactory.of(3100, "OPENAI", "OPENAI"),
            "ANTHROPIC", ServiceTypeFactory.of(3200, "ANTHROPIC", "ANTHROPIC"));

    private static ServiceTypeRegistryService registry(Map<String, ServiceType> byName) {
        return new ServiceTypeRegistryService() {
            @Override
            public ServiceType findServiceType(int code) {
                return ServiceType.UNDEFINED;
            }

            @Override
            public ServiceType findServiceTypeByName(String typeName) {
                return byName.getOrDefault(typeName, ServiceType.UNDEFINED);
            }

            @Override
            public List<ServiceType> findDesc(String desc) {
                return List.of();
            }
        };
    }

    private final OtlpGenAiTypeResolver resolver = new OtlpGenAiTypeResolver(registry(PLUGIN_TYPES));

    @Test
    void resolveServiceType_providerTable() {
        Map<String, Integer> table = new LinkedHashMap<>();
        table.put("openai", 3100);
        table.put("azure.ai.openai", 3100);
        table.put("anthropic", 3200);
        table.put("OpenAI", 3100);
        table.put("aws.bedrock", 3000);
        table.put("gcp.vertex_ai", 3000);
        table.put("gcp.gemini", 3000);
        table.put("mistral_ai", 3000);
        table.put("x_ai", 3000);
        table.put("xai", 3000);
        table.put("my-own-llm", 3000);

        table.forEach((provider, code) ->
                assertThat(resolver.resolveServiceType(provider)).as(provider).isEqualTo(code));
    }

    @Test
    void resolveServiceType_pluginNotDeployed_genericLlm() {
        OtlpGenAiTypeResolver withoutPlugins = new OtlpGenAiTypeResolver(registry(Map.of()));

        assertThat(withoutPlugins.resolveServiceType("openai")).isEqualTo(ServiceType.LLM.getCode());
        assertThat(withoutPlugins.resolveServiceType("anthropic")).isEqualTo(ServiceType.LLM.getCode());
    }

    @Test
    void getLlmCallProvider_byOperation() {
        Map<String, Boolean> table = new LinkedHashMap<>();
        table.put("chat", true);
        table.put("text_completion", true);
        table.put("generate_content", true);
        table.put("embeddings", true);
        table.put("invoke_agent", false);
        table.put("create_agent", false);
        table.put("execute_tool", false);
        table.put("invoke_workflow", false);
        table.put("retrieval", false);

        table.forEach((operation, llmCall) -> {
            Map<String, AttributeValue> attributes = Map.of(
                    OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_PROVIDER_NAME, AttributeValue.of("openai"),
                    OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_OPERATION_NAME, AttributeValue.of(operation),
                    OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("gpt-4o"));
            assertThat(resolver.getLlmCallProvider(attributes)).as(operation).isEqualTo(llmCall ? "openai" : null);
        });
    }

    @Test
    void getLlmCallProvider_noOperation_providerAndModel() {
        // Claude Code llm_request
        assertThat(resolver.getLlmCallProvider(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_SYSTEM, AttributeValue.of("anthropic"),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("claude-sonnet-4-5"))))
                .isEqualTo("anthropic");
        assertThat(resolver.getLlmCallProvider(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_PROVIDER_NAME, AttributeValue.of("openai"),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_MODEL, AttributeValue.of("gpt-4o"))))
                .isEqualTo("openai");
    }

    @Test
    void getLlmCallProvider_noOperation_providerOnly_notLlmCall() {
        // the claude_code.query fixture: gen_ai.system only
        assertThat(resolver.getLlmCallProvider(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_SYSTEM, AttributeValue.of("anthropic"))))
                .isNull();
    }

    @Test
    void getLlmCallProvider_noProvider_notLlmCall() {
        // without a provider no reader could find the completion of the call
        assertThat(resolver.getLlmCallProvider(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_OPERATION_NAME, AttributeValue.of("chat"),
                OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL, AttributeValue.of("gpt-4o"))))
                .isNull();
    }

    @Test
    void getDestinationId_serverAddressWithoutPort() {
        assertThat(OtlpGenAiTypeResolver.getDestinationId(Map.of(
                OtlpTraceConstants.ATTRIBUTE_KEY_SERVER_ADDRESS, AttributeValue.of("api.openai.com"),
                OtlpTraceConstants.ATTRIBUTE_KEY_SERVER_PORT, AttributeValue.of(443L),
                OtlpTraceConstants.ATTRIBUTE_KEY_URL_FULL, AttributeValue.of("https://other.example.com/v1")), "openai"))
                .isEqualTo("api.openai.com");
    }

    @Test
    void getDestinationId_urlHostWithoutPort() {
        Map<String, String> table = Map.of(
                "https://api.anthropic.com/v1/messages", "api.anthropic.com",
                "http://localhost:11434/api/chat", "localhost",
                "http://[::1]:8080/v1/chat/completions", "[::1]");

        table.forEach((url, destination) ->
                assertThat(OtlpGenAiTypeResolver.getDestinationId(Map.of(
                        OtlpTraceConstants.ATTRIBUTE_KEY_URL_FULL, AttributeValue.of(url)), "openai"))
                        .as(url).isEqualTo(destination));
    }

    @Test
    void getDestinationId_providerFallback() {
        assertThat(OtlpGenAiTypeResolver.getDestinationId(Map.of(), "anthropic")).isEqualTo("anthropic");
    }
}
