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
import com.navercorp.pinpoint.common.trace.attribute.AttributeValue;
import com.navercorp.pinpoint.loader.service.ServiceTypeRegistryService;
import com.navercorp.pinpoint.otlp.trace.collector.util.AttributeUtils;
import io.opentelemetry.proto.trace.v1.Span;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Finds the span of an LLM call from its GenAI semconv attributes and maps the call's provider to
 * the LLM ServiceType the LLM SDK plugins record, so an OTel LLM call becomes an LLM node of the
 * server map instead of an UNKNOWN one. Independent of the span kind: Claude Code exports its
 * {@code claude_code.llm_request} span as INTERNAL.
 *
 * <p>A span is an LLM call when it has a provider ({@code gen_ai.provider.name}, else the deprecated
 * {@code gen_ai.system}) and</p>
 * <ul>
 *   <li>its {@code gen_ai.operation.name} is a model inference: {@code chat}, {@code text_completion},
 *       {@code generate_content} or {@code embeddings}. The agent, tool and workflow operations
 *       ({@code invoke_agent}, {@code create_agent}, {@code execute_tool}, {@code invoke_workflow},
 *       {@code retrieval}) are not a call to a model and keep their type; or</li>
 *   <li>it has no operation but a model ({@code gen_ai.request.model} or {@code gen_ai.response.model}).
 *       The semconv requires the operation, so its absence marks an SDK from before it or a
 *       nonstandard one: Claude Code's {@code llm_request}, the only Claude Code span with
 *       GenAI attributes, carries {@code gen_ai.system} and {@code gen_ai.request.model} but no
 *       operation. Tokens are not required, so a call that failed before its response counts too.</li>
 * </ul>
 * <p>Without a provider the call could not be read ({@link OtlpGenAiRecorder} records the provider
 * as gen_ai.provider.name, the mark of the event that completes the call), so such a span keeps its type.</p>
 *
 * <p>Types are resolved from {@link ServiceTypeRegistryService} by name, like
 * {@link OtlpDbSystemTypeResolver}; a provider without a plugin type, or whose plugin is not
 * deployed, maps to the generic {@link ServiceType#LLM}.</p>
 */
public class OtlpGenAiTypeResolver {

    // provider value (semconv gen_ai.provider.name spelling, which the deprecated gen_ai.system
    // shares for these) → name of the plugin ServiceType. azure.ai.openai is the OpenAI API served
    // by Azure, which the openai-java plugin records as OPENAI too.
    private static final Map<String, String> NAME_MAP = Map.of(
            "openai", "OPENAI",
            "azure.ai.openai", "OPENAI",
            "anthropic", "ANTHROPIC");

    private static final Set<String> INFERENCE_OPERATIONS = Set.of(
            "chat", "text_completion", "generate_content", "embeddings");

    private static final int DEFAULT_LLM = ServiceType.LLM.getCode();

    // provider → resolved code, eagerly populated at construction.
    private final Map<String, Integer> codeMap;

    public OtlpGenAiTypeResolver(ServiceTypeRegistryService registry) {
        Objects.requireNonNull(registry, "registry");
        Map<String, Integer> resolved = new HashMap<>();
        NAME_MAP.forEach((provider, typeName) -> {
            ServiceType type = registry.findServiceTypeByName(typeName);
            int code = (type == null || type == ServiceType.UNDEFINED) ? DEFAULT_LLM : type.getCode();
            resolved.put(provider, code);
        });
        this.codeMap = Map.copyOf(resolved);
    }

    /**
     * Whether a root span is itself an LLM call, with no span of its application around it: a call
     * made outside any request (a batch job, a script) or Claude Code's standalone
     * {@code llm_request} (no interaction open). The span stays the transaction and
     * {@link OtlpTraceMapper} records the call as its own span event, where a child call span
     * records it. A SERVER or CONSUMER root is an entry point, not a call: the span of a model
     * server or a gateway keeps its type, and the caller's span counts the call.
     */
    static boolean isRootLlmCall(Span span, Map<String, AttributeValue> attributes) {
        final int kind = span.getKind().getNumber();
        if (kind == Span.SpanKind.SPAN_KIND_SERVER_VALUE || kind == Span.SpanKind.SPAN_KIND_CONSUMER_VALUE) {
            return false;
        }
        return getLlmCallProvider(attributes) != null;
    }

    /**
     * The provider of the LLM call the span records, or {@code null} when the span is not an LLM call.
     */
    static @Nullable String getLlmCallProvider(Map<String, AttributeValue> attributes) {
        final String provider = OtlpGenAiRecorder.getProvider(attributes);
        if (provider == null) {
            return null;
        }
        final String operation = getString(attributes, OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_OPERATION_NAME);
        if (operation != null) {
            return INFERENCE_OPERATIONS.contains(operation.toLowerCase(Locale.ROOT)) ? provider : null;
        }
        if (getString(attributes, OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_REQUEST_MODEL) != null
                || getString(attributes, OtlpTraceConstants.ATTRIBUTE_KEY_GEN_AI_RESPONSE_MODEL) != null) {
            return provider;
        }
        return null;
    }

    /**
     * The plugin type of the provider (case-insensitive), else {@link ServiceType#LLM}.
     */
    int resolveServiceType(String provider) {
        final Integer code = codeMap.get(provider.toLowerCase(Locale.ROOT));
        return code != null ? code : DEFAULT_LLM;
    }

    /**
     * The LLM node of the call, as the plugins name it: the host of the endpoint without its port.
     * {@code server.address}, else the host of {@code url.full} / {@code http.url}, else the
     * provider — Claude Code reports no endpoint.
     */
    static String getDestinationId(Map<String, AttributeValue> attributes, String provider) {
        final String serverAddress = getString(attributes, OtlpTraceConstants.ATTRIBUTE_KEY_SERVER_ADDRESS);
        if (serverAddress != null) {
            return serverAddress;
        }
        final String urlHostAndPort = OtlpTraceSpanEventMapper.getUrlToHostAndPort(attributes);
        if (urlHostAndPort != null) {
            return stripPort(urlHostAndPort);
        }
        return provider;
    }

    private static String stripPort(String hostAndPort) {
        // an IPv6 host keeps its brackets, as URI.getHost() of the plugins does
        final int portStart = hostAndPort.lastIndexOf(':');
        if (portStart > hostAndPort.lastIndexOf(']')) {
            return hostAndPort.substring(0, portStart);
        }
        return hostAndPort;
    }

    private static @Nullable String getString(Map<String, AttributeValue> attributes, String key) {
        final String value = AttributeUtils.getAttributeStringValue(attributes, key, null);
        return (value == null || value.isEmpty()) ? null : value;
    }
}
