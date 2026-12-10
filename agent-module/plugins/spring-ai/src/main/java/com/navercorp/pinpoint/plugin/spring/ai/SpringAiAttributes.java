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
import com.navercorp.pinpoint.bootstrap.logging.PluginLogManager;
import com.navercorp.pinpoint.bootstrap.logging.PluginLogger;
import com.navercorp.pinpoint.common.trace.AnnotationKey;
import com.navercorp.pinpoint.common.trace.ServiceType;
import com.navercorp.pinpoint.common.trace.ServiceTypeProvider;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;

import java.lang.reflect.Field;
import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * Records a Spring AI chat call with the gen_ai.* keys of commons {@link AnnotationKey}, read from the types that every
 * Spring AI chat model shares ({@link Prompt}, {@link ChatResponse}).
 * <p>
 * Every extraction is guarded: a broken value must never break the application's call. Prompt and completion content
 * is not captured.
 */
public final class SpringAiAttributes {
    private static final PluginLogger logger = PluginLogManager.getLogger(SpringAiAttributes.class);

    static final String OPERATION_CHAT = "chat";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_ERROR = "error";

    private SpringAiAttributes() {
    }

    /**
     * @return the service type of the provider's SDK plugin, or the generic {@link ServiceType#LLM} when that plugin is
     * not deployed
     */
    public static ServiceType serviceType(String name) {
        try {
            return ServiceTypeProvider.getByName(name);
        } catch (RuntimeException e) {
            return ServiceType.LLM;
        }
    }

    /**
     * The base URL that the chat model's client sends to. For an SDK client it is {@code clientOptions.baseUrl()}, into
     * which the SDK setup of Spring AI resolved the environment variables, Azure and GitHub Models; the client and its
     * options are read reflectively, as a class takes one transformer and the SDK classes belong to the SDK plugins. For
     * an {@code *Api} class of Spring AI it is the base URL that its constructor took ({@link SpringAiBaseUrlAccessor}).
     *
     * @param clientField the chat model's field of the client
     * @return null when unknown or without a host
     */
    public static URI baseUri(Object chatModel, String clientField) {
        try {
            final Object client = field(chatModel, clientField);
            final Object baseUrl = client instanceof SpringAiBaseUrlAccessor
                    ? ((SpringAiBaseUrlAccessor) client)._$PINPOINT$_getSpringAiBaseUrl()
                    : sdkBaseUrl(client);
            if (!(baseUrl instanceof String)) {
                return null;
            }
            final URI uri = URI.create((String) baseUrl);
            return uri.getHost() == null ? null : uri;
        } catch (Throwable th) {
            debug("baseUrl", th);
            return null;
        }
    }

    private static Object sdkBaseUrl(Object client) throws ReflectiveOperationException {
        final Object options = client == null ? null : field(client, "clientOptions");
        return options == null ? null : options.getClass().getMethod("baseUrl").invoke(options);
    }

    // ponytail: the reflective reads cost microseconds per call, next to a model request; cache the Fields per class if a profile shows them
    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        final Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    /**
     * Records the end point ({@code host} or {@code host:port}) and the destination ({@code host}) of the base URL.
     *
     * @param baseUri null when unknown
     */
    public static void recordDestination(SpanEventRecorder recorder, URI baseUri) {
        if (baseUri == null) {
            return;
        }
        final int port = baseUri.getPort();
        recorder.recordEndPoint(port > 0 ? baseUri.getHost() + ":" + port : baseUri.getHost());
        recorder.recordDestinationId(baseUri.getHost());
    }

    /**
     * The request model and a summary of the generation parameters, from the prompt's options: the model's default
     * options merged with the caller's.
     */
    public static void recordRequest(SpanEventRecorder recorder, Object promptObject) {
        if (!(promptObject instanceof Prompt)) {
            return;
        }
        try {
            final ChatOptions options = ((Prompt) promptObject).getOptions();
            if (options == null) {
                return;
            }
            recordIfPresent(recorder, AnnotationKey.GEN_AI_REQUEST_MODEL, options.getModel());
            recorder.recordAttribute(AnnotationKey.GEN_AI_REQUEST_PARAMS, requestParams(options));
        } catch (Throwable th) {
            debug("request", th);
        }
    }

    static String requestParams(ChatOptions options) {
        final StringBuilder sb = new StringBuilder(64);
        sb.append("stream=false");
        append(sb, "temperature", options.getTemperature());
        append(sb, "top_p", options.getTopP());
        append(sb, "max_tokens", options.getMaxTokens());
        return sb.toString();
    }

    private static void append(StringBuilder sb, String name, Object value) {
        if (value != null) {
            sb.append(", ").append(name).append('=').append(value);
        }
    }

    /**
     * Records what the call is and how it ended. gen_ai.provider.name is recorded once per call and marks the event
     * that completes it.
     *
     * @param error the exception that failed the call, or null
     */
    public static void recordCall(SpanEventRecorder recorder, String provider, String status, Throwable error) {
        recorder.recordAttribute(AnnotationKey.GEN_AI_PROVIDER_NAME, provider);
        recorder.recordAttribute(AnnotationKey.GEN_AI_OPERATION_NAME, OPERATION_CHAT);
        recorder.recordAttribute(AnnotationKey.GEN_AI_STATUS, status);
        if (error != null) {
            recorder.recordAttribute(AnnotationKey.ERROR_TYPE, error.getClass().getName());
        }
    }

    /**
     * @param promptTokensWithoutCache whether the prompt tokens leave out the cache reads and writes
     */
    public static void recordResponse(SpanEventRecorder recorder, Object resultObject, boolean promptTokensWithoutCache) {
        if (!(resultObject instanceof ChatResponse)) {
            return;
        }
        final ChatResponse response = (ChatResponse) resultObject;
        try {
            final ChatResponseMetadata metadata = response.getMetadata();
            recordIfPresent(recorder, AnnotationKey.GEN_AI_RESPONSE_MODEL, metadata.getModel());
            recordIfPresent(recorder, AnnotationKey.GEN_AI_RESPONSE_ID, metadata.getId());
            recordUsage(recorder, metadata.getUsage(), promptTokensWithoutCache);
        } catch (Throwable th) {
            debug("response.metadata", th);
        }
        try {
            recordIfPresent(recorder, AnnotationKey.GEN_AI_RESPONSE_FINISH_REASONS, finishReasons(response.getResults()));
        } catch (Throwable th) {
            debug("response.finishReasons", th);
        }
    }

    /**
     * gen_ai.usage.input_tokens counts every input token, the cache reads and writes included.
     */
    static void recordUsage(SpanEventRecorder recorder, Usage usage, boolean promptTokensWithoutCache) {
        if (usage == null || usage instanceof EmptyUsage) {
            return;
        }
        final long cacheRead = count(usage.getCacheReadInputTokens());
        final long cacheWrite = count(usage.getCacheWriteInputTokens());
        final long prompt = count(usage.getPromptTokens());
        recorder.recordAttribute(AnnotationKey.GEN_AI_USAGE_INPUT_TOKENS, promptTokensWithoutCache ? prompt + cacheRead + cacheWrite : prompt);
        recorder.recordAttribute(AnnotationKey.GEN_AI_USAGE_OUTPUT_TOKENS, count(usage.getCompletionTokens()));
        if (cacheRead > 0) {
            recorder.recordAttribute(AnnotationKey.GEN_AI_USAGE_CACHE_READ_INPUT_TOKENS, cacheRead);
        }
        if (cacheWrite > 0) {
            recorder.recordAttribute(AnnotationKey.GEN_AI_USAGE_CACHE_WRITE_INPUT_TOKENS, cacheWrite);
        }
    }

    /**
     * @return comma-separated, one per generation that has one, in lower case: OpenAI's arrive as enum names
     * ({@code TOOL_CALLS}), Anthropic's as API values ({@code end_turn})
     */
    static String finishReasons(List<Generation> generations) {
        if (generations == null) {
            return null;
        }
        final StringBuilder sb = new StringBuilder();
        for (Generation generation : generations) {
            final ChatGenerationMetadata metadata = generation.getMetadata();
            final String reason = metadata == null ? null : metadata.getFinishReason();
            if (reason == null || reason.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(reason.toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /**
     * @return the name of the tool, as the model calls it; null when unknown
     */
    public static String toolName(Object toolCallback) {
        if (!(toolCallback instanceof ToolCallback)) {
            return null;
        }
        try {
            final String name = ((ToolCallback) toolCallback).getToolDefinition().name();
            return name == null || name.isEmpty() ? null : name;
        } catch (Throwable th) {
            debug("toolName", th);
            return null;
        }
    }

    private static void recordIfPresent(SpanEventRecorder recorder, AnnotationKey key, String value) {
        if (value != null && !value.isEmpty()) {
            recorder.recordAttribute(key, value);
        }
    }

    private static long count(Number value) {
        return value == null ? 0L : Math.max(0L, value.longValue());
    }

    private static void debug(String what, Throwable th) {
        if (logger.isDebugEnabled()) {
            logger.debug("Failed to extract {}: {}", what, th.toString());
        }
    }
}
